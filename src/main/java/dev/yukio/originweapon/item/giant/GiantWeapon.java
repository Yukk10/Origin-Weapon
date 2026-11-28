package dev.yukio.originweapon.item.giant;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Реликвия гиганта (ItemsAdder: gigant_weapon), способность «Землетрясение».
 * <p>
 * ПКМ — удар ногой о землю: гигант получает сопротивление, все существа в радиусе
 * (в том числе в воздухе) отбрасываются от него, получают урон и замедление;
 * близко к центру — дополнительный урон. По земле расходится волна трещин.
 * Урон, отбрасывание и эффекты не действуют там, где PvP / урон мобам запрещён.
 */
public final class GiantWeapon extends AbilityItem {

    public static final String ID = "gigant_weapon";

    private boolean requireOnGround;
    private double radius;
    private double height;
    private boolean affectAirborne;
    private boolean respectProtection;
    private double damage;
    private double centerRadius;
    private double centerBonusDamage;
    private double knockbackHorizontal;
    private double knockbackVertical;
    private boolean knockbackFalloff;
    private List<PotionSpec> targetEffects = List.of();
    private List<PotionSpec> selfEffects = List.of();

    private boolean waveEnabled;
    private double waveSpeed;
    private List<ParticleEffect> waveParticles = List.of();
    private List<ParticleEffect> centerParticles = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> sounds = List.of();

    private final List<BukkitTask> waves = new ArrayList<>();

    public GiantWeapon(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        var log = plugin.getLogger();
        requireOnGround = section.getBoolean("quake.require-on-ground", false);
        radius = Math.max(0.5, section.getDouble("quake.radius", 6));
        height = Math.max(0.5, section.getDouble("quake.height", 4));
        affectAirborne = section.getBoolean("quake.affect-airborne", true);
        respectProtection = section.getBoolean("quake.respect-protection", true);
        damage = Math.max(0, section.getDouble("quake.damage", 6));
        centerRadius = Math.max(0, section.getDouble("quake.center-radius", 2.5));
        centerBonusDamage = Math.max(0, section.getDouble("quake.center-bonus-damage", 4));
        knockbackHorizontal = section.getDouble("quake.knockback.horizontal", 1.2);
        knockbackVertical = section.getDouble("quake.knockback.vertical", 0.5);
        knockbackFalloff = section.getBoolean("quake.knockback.falloff", true);
        ConfigurationSection quake = section.getConfigurationSection("quake");
        targetEffects = quake == null ? List.of() : PotionSpec.parseList(quake, "target-effects", log);
        selfEffects = quake == null ? List.of() : PotionSpec.parseList(quake, "self-effects", log);

        waveEnabled = section.getBoolean("wave.enabled", true);
        waveSpeed = Math.max(0.1, section.getDouble("wave.speed", 0.75));
        ConfigurationSection wave = section.getConfigurationSection("wave");
        waveParticles = wave == null ? List.of() : ParticleEffect.parseList(wave, "particles", log);
        ConfigurationSection fx = section.getConfigurationSection("effects");
        centerParticles = fx == null ? List.of() : ParticleEffect.parseList(fx, "center-particles", log);
        hitParticles = fx == null ? List.of() : ParticleEffect.parseList(fx, "hit-particles", log);
        sounds = fx == null ? List.of() : SoundEffect.parseList(fx, "sounds", log);
    }

    @Override
    @SuppressWarnings("deprecation") // onGround от клиента — достаточно для проверки «стоит на земле»
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (requireOnGround && !player.isOnGround()) {
            return false;
        }
        Location center = player.getLocation();
        PotionSpec.applyAll(selfEffects, player);
        ParticleEffect.playAll(centerParticles, center);
        SoundEffect.playAll(sounds, center);
        if (waveEnabled && !waveParticles.isEmpty()) {
            startWave(center.clone().add(0, 0.1, 0));
        }

        int hits = 0;
        for (LivingEntity entity : center.getNearbyLivingEntities(radius, height)) {
            if (!Targets.isValid(player, entity)) {
                continue;
            }
            double distance = horizontalDistance(center, entity.getLocation());
            if (distance > radius) {
                continue;
            }
            if (!affectAirborne && !entity.isOnGround()) {
                continue;
            }
            if (respectProtection && !Targets.canHarm(player, entity)) {
                continue;
            }
            double amount = damage + (distance <= centerRadius ? centerBonusDamage : 0);
            Targets.damage(player, entity, amount);
            if (entity.isDead()) {
                continue;
            }
            entity.setVelocity(knockback(center, entity.getLocation(), distance));
            PotionSpec.applyAll(targetEffects, entity);
            ParticleEffect.playAll(hitParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            hits++;
        }
        plugin.debug(ID + ": " + player.getName() + " — землетрясение, задето " + hits);
        return true;
    }

    private Vector knockback(Location center, Location target, double distance) {
        Vector dir = new Vector(target.getX() - center.getX(), 0, target.getZ() - center.getZ());
        if (dir.lengthSquared() < 1.0E-4) {
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            dir = new Vector(Math.cos(angle), 0, Math.sin(angle));
        }
        double scale = knockbackFalloff ? 1.0 - 0.5 * Math.min(1.0, distance / radius) : 1.0;
        return dir.normalize().multiply(knockbackHorizontal * scale).setY(knockbackVertical * scale);
    }

    private void startWave(Location center) {
        final double[] current = {0.5};
        final BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (current[0] > radius || !center.isWorldLoaded()) {
                holder[0].cancel();
                waves.remove(holder[0]);
                return;
            }
            for (ParticleEffect effect : waveParticles) {
                effect.ring(center, current[0]);
            }
            current[0] += waveSpeed;
        }, 0L, 1L);
        waves.add(holder[0]);
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    @Override
    public void shutdown() {
        waves.forEach(BukkitTask::cancel);
        waves.clear();
    }
}
