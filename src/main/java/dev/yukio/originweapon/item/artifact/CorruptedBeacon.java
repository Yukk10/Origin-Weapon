package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Нечистый маяк (ItemsAdder: corrupted_beacon).
 * <p>
 * ПКМ — на время действия от игрока по взгляду идёт луч (поворачивается вместе с
 * камерой, упирается в стены). С заданной периодичностью луч ранит всех на своём
 * пути и накладывает иссушение — с учётом защиты регионов.
 */
public final class CorruptedBeacon extends AbilityItem {

    public static final String ID = "corrupted_beacon";

    private final class Beam {
        final Player owner;
        final int endTick;
        int age;
        BukkitTask task;

        Beam(Player owner, int endTick) {
            this.owner = owner;
            this.endTick = endTick;
        }
    }

    private final Map<UUID, Beam> beams = new HashMap<>();

    private int duration;
    private boolean requireHolding;
    private double length;
    private double beamRadius;
    private int damageInterval;
    private double damage;
    private boolean respectProtection;
    private List<PotionSpec> effects = List.of();
    private int particleInterval;
    private double particleSpacing;
    private List<ParticleEffect> beamParticles = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private int loopSoundInterval;
    private List<SoundEffect> loopSounds = List.of();
    private List<SoundEffect> endSounds = List.of();

    public CorruptedBeacon(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        duration = Math.max(1, section.getInt("beam.duration-ticks", 100));
        requireHolding = section.getBoolean("beam.require-holding", true);
        length = Math.max(1, section.getDouble("beam.length", 16));
        beamRadius = Math.max(0.1, section.getDouble("beam.radius", 0.6));
        damageInterval = Math.max(1, section.getInt("beam.damage-interval-ticks", 10));
        damage = Math.max(0, section.getDouble("beam.damage", 2.0));
        respectProtection = section.getBoolean("beam.respect-protection", true);
        effects = readEffects(section, "beam.effects");
        particleInterval = Math.max(1, section.getInt("beam.particle-interval-ticks", 2));
        particleSpacing = Math.max(0.1, section.getDouble("beam.particle-spacing", 0.4));
        beamParticles = readParticles(section, "beam.particles");
        hitParticles = readParticles(section, "beam.hit-particles");
        startSounds = readSounds(section, "beam.start-sounds");
        loopSoundInterval = Math.max(1, section.getInt("beam.loop-sound-interval-ticks", 40));
        loopSounds = readSounds(section, "beam.loop-sounds");
        endSounds = readSounds(section, "beam.end-sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (beams.containsKey(player.getUniqueId())) {
            return false;
        }
        Beam beam = new Beam(player, Bukkit.getCurrentTick() + duration);
        beams.put(player.getUniqueId(), beam);
        SoundEffect.playAll(startSounds, player.getLocation());
        beam.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(beam), 0L, 1L);
        return true;
    }

    private boolean isHolding(Player player) {
        PlayerInventory inv = player.getInventory();
        return matches(inv.getItemInMainHand()) || matches(inv.getItemInOffHand());
    }

    private void tick(Beam beam) {
        Player owner = beam.owner;
        if (!owner.isOnline() || owner.isDead() || Bukkit.getCurrentTick() >= beam.endTick || !isEnabled()) {
            stop(beam, true);
            return;
        }
        int age = beam.age++;
        if (requireHolding && !isHolding(owner)) {
            return;
        }
        Location eye = owner.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult wall = owner.getWorld().rayTraceBlocks(eye, dir, length, FluidCollisionMode.NEVER, true);
        double reach = wall != null ? wall.getHitPosition().distance(eye.toVector()) : length;
        Location start = eye.clone().add(dir.clone().multiply(0.6)).subtract(0, 0.2, 0);
        Location end = eye.clone().add(dir.clone().multiply(reach));
        if (age % particleInterval == 0) {
            for (ParticleEffect effect : beamParticles) {
                effect.line(start, end, particleSpacing);
            }
        }
        if (age > 0 && age % loopSoundInterval == 0) {
            SoundEffect.playAll(loopSounds, owner.getLocation());
        }
        if (age % damageInterval != 0) {
            return;
        }
        // все существа вдоль луча
        Set<LivingEntity> hit = new LinkedHashSet<>();
        for (double d = 0.5; d <= reach; d += beamRadius) {
            Location point = eye.clone().add(dir.clone().multiply(d));
            for (LivingEntity entity : point.getNearbyLivingEntities(beamRadius + 0.4)) {
                if (entity.getBoundingBox().expand(beamRadius).contains(point.toVector())) {
                    hit.add(entity);
                }
            }
        }
        for (LivingEntity entity : hit) {
            if (!Targets.isValid(owner, entity) || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            Targets.damage(owner, entity, damage);
            if (!entity.isDead()) {
                PotionSpec.applyAll(effects, entity);
                ParticleEffect.playAll(hitParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            }
        }
    }

    private void stop(Beam beam, boolean sound) {
        if (beam.task != null) {
            beam.task.cancel();
        }
        beams.remove(beam.owner.getUniqueId(), beam);
        if (sound && beam.owner.isOnline()) {
            SoundEffect.playAll(endSounds, beam.owner.getLocation());
        }
    }

    private void stop(UUID uuid) {
        Beam beam = beams.get(uuid);
        if (beam != null) {
            stop(beam, false);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (Beam beam : List.copyOf(beams.values())) {
            stop(beam, false);
        }
    }
}
