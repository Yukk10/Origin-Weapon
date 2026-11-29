package dev.yukio.originweapon.item.merlin;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.MeleeHits;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Веер Мерлина (ItemsAdder: merlin_weapon).
 * <p>
 * ЛКМ (удар) — волна воды: доп. урон и отбрасывание цели (без КД, но только при
 * полном замахе). ПКМ — вокруг игрока поднимаются водяные столбы: кто в них зайдёт,
 * того подбрасывает вверх и ранит (с КД). Урон и отбрасывание — только там, где
 * PvP / урон мобам разрешён.
 */
public final class MerlinFan extends AbilityItem {

    public static final String ID = "merlin_weapon";

    private final class Torrents {
        final UUID owner;
        final List<Location> bases;
        final int endTick;
        final Map<UUID, Integer> lastHit = new HashMap<>();
        int age;
        BukkitTask task;

        Torrents(UUID owner, List<Location> bases, int endTick) {
            this.owner = owner;
            this.bases = bases;
            this.endTick = endTick;
        }
    }

    private final List<Torrents> active = new ArrayList<>();
    /** Владелец, подброшенный своим столбом, не получает урон от падения до этого тика. */
    private final Map<UUID, Integer> ownerFallProtect = new HashMap<>();

    // --- ЛКМ ---
    private boolean hitEnabled;
    private float minCharge;
    private double hitBonusDamage;
    private double hitKnockH;
    private double hitKnockV;
    private double splashRadius;
    private double waveSpacing;
    private List<ParticleEffect> waveParticles = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> hitSounds = List.of();

    // --- ПКМ: столбы ---
    private int torrentCount;
    private double torrentDistance;
    private double torrentHeight;
    private double torrentRadius;
    private int torrentDuration;
    private double launchPower;
    private double torrentDamage;
    private int torrentHitCooldown;
    private boolean launchOwner;
    private int ownerFallProtectionTicks;
    private boolean torrentRespectProtection;
    private int torrentParticleInterval;
    private double torrentSpacing;
    private List<ParticleEffect> columnParticles = List.of();
    private List<ParticleEffect> baseParticles = List.of();
    private List<SoundEffect> spawnSounds = List.of();
    private List<SoundEffect> launchSounds = List.of();

    public MerlinFan(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        hitEnabled = section.getBoolean("wave.enabled", true);
        minCharge = (float) Math.clamp(section.getDouble("wave.min-attack-charge", 0.9), 0.0, 1.0);
        hitBonusDamage = Math.max(0, section.getDouble("wave.bonus-damage", 3.0));
        hitKnockH = section.getDouble("wave.knockback.horizontal", 1.0);
        hitKnockV = section.getDouble("wave.knockback.vertical", 0.35);
        splashRadius = Math.max(0, section.getDouble("wave.splash-radius", 0.0));
        waveSpacing = Math.max(0.1, section.getDouble("wave.particle-spacing", 0.35));
        waveParticles = readParticles(section, "wave.wave-particles");
        hitParticles = readParticles(section, "wave.hit-particles");
        hitSounds = readSounds(section, "wave.sounds");

        torrentCount = Math.max(1, section.getInt("torrents.count", 3));
        torrentDistance = Math.max(0, section.getDouble("torrents.distance", 3.0));
        torrentHeight = Math.max(0.5, section.getDouble("torrents.height", 4.0));
        torrentRadius = Math.max(0.2, section.getDouble("torrents.radius", 0.7));
        torrentDuration = Math.max(1, section.getInt("torrents.duration-ticks", 100));
        launchPower = section.getDouble("torrents.launch-power", 1.2);
        torrentDamage = Math.max(0, section.getDouble("torrents.damage", 4.0));
        torrentHitCooldown = Math.max(1, section.getInt("torrents.hit-cooldown-ticks", 20));
        launchOwner = section.getBoolean("torrents.launch-owner", true);
        ownerFallProtectionTicks = Math.max(0, section.getInt("torrents.owner-fall-protection-ticks", 100));
        torrentRespectProtection = section.getBoolean("torrents.respect-protection", true);
        torrentParticleInterval = Math.max(1, section.getInt("torrents.particle-interval-ticks", 2));
        torrentSpacing = Math.max(0.1, section.getDouble("torrents.particle-spacing", 0.4));
        columnParticles = readParticles(section, "torrents.column-particles");
        baseParticles = readParticles(section, "torrents.base-particles");
        spawnSounds = readSounds(section, "torrents.spawn-sounds");
        launchSounds = readSounds(section, "torrents.launch-sounds");
    }

    // ── ЛКМ: волна воды ──────────────────────────────────────────────

    // HIGHEST — после плагинов защиты: если удар запрещён (PvP/регион), событие уже отменено
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!isEnabled() || !hitEnabled) {
            return;
        }
        Player player = MeleeHits.meleeAttacker(event);
        if (player == null || !(event.getEntity() instanceof LivingEntity target)
                || !matches(player.getInventory().getItemInMainHand()) || !hasPermission(player)) {
            return;
        }
        if (plugin.melee().charge(player) < minCharge) {
            return; // не полный замах — без волны
        }
        event.setDamage(event.getDamage() + hitBonusDamage);

        Location from = player.getEyeLocation().subtract(0, 0.4, 0);
        Location at = target.getLocation().add(0, target.getHeight() / 2, 0);
        for (ParticleEffect effect : waveParticles) {
            effect.line(from, at, waveSpacing);
        }
        ParticleEffect.playAll(hitParticles, at);
        SoundEffect.playAll(hitSounds, at);

        // отбрасывание — на следующем тике, поверх ванильного
        Bukkit.getScheduler().runTask(plugin, () -> knockback(player, target));

        if (splashRadius > 0) {
            for (LivingEntity other : target.getLocation().getNearbyLivingEntities(splashRadius)) {
                if (other == target || !Targets.isValid(player, other) || !Targets.canHarm(player, other)) {
                    continue;
                }
                Targets.damage(player, other, hitBonusDamage);
                knockback(player, other);
                ParticleEffect.playAll(hitParticles, other.getLocation().add(0, other.getHeight() / 2, 0));
            }
        }
    }

    private void knockback(Player player, LivingEntity target) {
        if (!target.isValid() || target.isDead()) {
            return;
        }
        Vector dir = target.getLocation().toVector().subtract(player.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 1.0E-4) {
            dir = player.getLocation().getDirection().setY(0);
        }
        if (dir.lengthSquared() < 1.0E-4) {
            return;
        }
        target.setVelocity(dir.normalize().multiply(hitKnockH).setY(hitKnockV));
    }

    // ── ПКМ: водяные столбы ──────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Location center = player.getLocation();
        List<Location> bases = new ArrayList<>();
        double start = Math.toRadians(center.getYaw());
        for (int i = 0; i < torrentCount; i++) {
            double angle = start + 2 * Math.PI * i / torrentCount;
            Location base = center.clone().add(-Math.sin(angle) * torrentDistance, 0, Math.cos(angle) * torrentDistance);
            bases.add(base);
            SoundEffect.playAll(spawnSounds, base);
        }
        Torrents torrents = new Torrents(player.getUniqueId(), bases, Bukkit.getCurrentTick() + torrentDuration);
        active.add(torrents);
        torrents.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(torrents), 0L, 1L);
        return true;
    }

    private void tick(Torrents t) {
        Player owner = Bukkit.getPlayer(t.owner);
        int now = Bukkit.getCurrentTick();
        if (owner == null || now >= t.endTick || !isEnabled() || !t.bases.getFirst().isWorldLoaded()
                || !owner.getWorld().equals(t.bases.getFirst().getWorld())) {
            stop(t);
            return;
        }
        boolean drawParticles = t.age++ % torrentParticleInterval == 0;
        for (Location base : t.bases) {
            if (drawParticles) {
                Location top = base.clone().add(0, torrentHeight, 0);
                for (ParticleEffect effect : columnParticles) {
                    effect.line(base, top, torrentSpacing);
                }
                ParticleEffect.playAll(baseParticles, base);
            }
            for (LivingEntity entity : base.clone().add(0, torrentHeight / 2, 0)
                    .getNearbyLivingEntities(torrentRadius, torrentHeight / 2 + 0.1, torrentRadius)) {
                Integer last = t.lastHit.get(entity.getUniqueId());
                if (last != null && now - last < torrentHitCooldown) {
                    continue;
                }
                if (entity == owner) {
                    if (launchOwner) {
                        t.lastHit.put(entity.getUniqueId(), now);
                        launch(entity, base);
                        if (ownerFallProtectionTicks > 0) {
                            ownerFallProtect.put(owner.getUniqueId(), now + ownerFallProtectionTicks);
                        }
                    }
                    continue;
                }
                if (!Targets.isValid(owner, entity)
                        || (torrentRespectProtection && !Targets.canHarm(owner, entity))) {
                    continue;
                }
                t.lastHit.put(entity.getUniqueId(), now);
                Targets.damage(owner, entity, torrentDamage);
                if (!entity.isDead()) {
                    launch(entity, base);
                }
            }
        }
    }

    private void launch(LivingEntity entity, Location base) {
        Vector velocity = entity.getVelocity();
        entity.setVelocity(new Vector(velocity.getX() * 0.3, launchPower, velocity.getZ() * 0.3));
        entity.setFallDistance(0);
        SoundEffect.playAll(launchSounds, base);
    }

    private void stop(Torrents t) {
        if (t.task != null) {
            t.task.cancel();
        }
        active.remove(t);
    }

    @EventHandler(ignoreCancelled = true)
    public void onOwnerFall(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Integer until = ownerFallProtect.remove(player.getUniqueId());
        if (until != null && Bukkit.getCurrentTick() <= until) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ownerFallProtect.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (Torrents t : List.copyOf(active)) {
            stop(t);
        }
        ownerFallProtect.clear();
    }
}
