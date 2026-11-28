package dev.yukio.originweapon.item.arachnid;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Лапки Арахнида (ItemsAdder: spider_weapon).
 * <p>
 * ПКМ — паучья нить по взгляду. Попала в блок — игрока резко притягивает к нему.
 * Попала в существо — притягивает к нему, а по прибытии цель получает эффекты
 * (замедление, иссушение, плетение). Эффекты и урон не накладываются там, где
 * PvP / урон мобам запрещён (WorldGuard и т.п.), притягивание при этом работает.
 */
public final class SpiderWeapon extends AbilityItem {

    public static final String ID = "spider_weapon";

    /** Активное притягивание игрока. */
    private final class Pull {
        final Player player;
        final @Nullable LivingEntity target;
        final Location anchor;
        int ticks;
        BukkitTask task;

        Pull(Player player, @Nullable LivingEntity target, Location anchor) {
            this.player = player;
            this.target = target;
            this.anchor = anchor;
        }

        Location anchorNow() {
            if (target != null) {
                return target.getLocation().add(0, target.getHeight() / 2, 0);
            }
            return anchor;
        }
    }

    private final Map<UUID, Pull> pulls = new HashMap<>();

    // --- настройки ---
    private double range;
    private double raySize;
    private boolean hitEntities;
    private boolean cooldownOnMiss;
    private double ropeSpacing;
    private List<ParticleEffect> ropeParticles = List.of();
    private int ropeInterval;
    private List<SoundEffect> shootSounds = List.of();

    private double pullSpeed;
    private double stopDistanceBlock;
    private double stopDistanceEntity;
    private int maxPullTicks;
    private double arriveVelocityMultiplier;
    private boolean resetFallDistance;
    private boolean cancelOnSneak;

    private boolean respectProtection;
    private double hitDamage;
    private List<PotionSpec> hitEffects = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> hitSounds = List.of();
    private List<ParticleEffect> arriveParticles = List.of();

    public SpiderWeapon(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        var log = plugin.getLogger();
        range = Math.max(1, section.getDouble("web.range", 24));
        raySize = Math.max(0, section.getDouble("web.ray-size", 0.3));
        hitEntities = section.getBoolean("web.hit-entities", true);
        cooldownOnMiss = section.getBoolean("web.cooldown-on-miss", false);
        ropeSpacing = Math.max(0.1, section.getDouble("web.particle-spacing", 0.4));
        ropeInterval = Math.max(1, section.getInt("web.particle-interval-ticks", 2));
        ropeParticles = particles(section, "web.particles");
        shootSounds = sounds(section, "web.sounds");

        pullSpeed = Math.max(0.1, section.getDouble("pull.speed", 1.2));
        stopDistanceBlock = Math.max(0.5, section.getDouble("pull.stop-distance-block", 1.5));
        stopDistanceEntity = Math.max(0.5, section.getDouble("pull.stop-distance-entity", 2.0));
        maxPullTicks = Math.max(1, section.getInt("pull.max-ticks", 40));
        arriveVelocityMultiplier = section.getDouble("pull.arrive-velocity-multiplier", 0.3);
        resetFallDistance = section.getBoolean("pull.reset-fall-distance", true);
        cancelOnSneak = section.getBoolean("pull.cancel-on-sneak", true);
        arriveParticles = particles(section, "pull.arrive-particles");

        respectProtection = section.getBoolean("hit.respect-protection", true);
        hitDamage = Math.max(0, section.getDouble("hit.damage", 0));
        ConfigurationSection hit = section.getConfigurationSection("hit");
        hitEffects = hit == null ? List.of() : PotionSpec.parseList(hit, "effects", log);
        hitParticles = particles(section, "hit.particles");
        hitSounds = sounds(section, "hit.sounds");
    }

    private List<ParticleEffect> particles(ConfigurationSection section, String path) {
        int dot = path.lastIndexOf('.');
        ConfigurationSection parent = section.getConfigurationSection(path.substring(0, dot));
        return parent == null ? List.of() : ParticleEffect.parseList(parent, path.substring(dot + 1), plugin.getLogger());
    }

    private List<SoundEffect> sounds(ConfigurationSection section, String path) {
        int dot = path.lastIndexOf('.');
        ConfigurationSection parent = section.getConfigurationSection(path.substring(0, dot));
        return parent == null ? List.of() : SoundEffect.parseList(parent, path.substring(dot + 1), plugin.getLogger());
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (pulls.containsKey(player.getUniqueId())) {
            return false; // уже летит
        }
        World world = player.getWorld();
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult hit = hitEntities
                ? world.rayTrace(eye, dir, range, FluidCollisionMode.NEVER, true, raySize,
                        e -> Targets.isValid(player, e))
                : world.rayTraceBlocks(eye, dir, range, FluidCollisionMode.NEVER, true);

        playSounds(shootSounds, player.getLocation());
        Location hand3d = handPoint(player);
        if (hit == null) {
            Location end = eye.clone().add(dir.clone().multiply(range));
            drawRope(hand3d, end);
            return cooldownOnMiss;
        }

        LivingEntity target = hit.getHitEntity() instanceof LivingEntity living ? living : null;
        Location anchor;
        if (target != null) {
            anchor = target.getLocation().add(0, target.getHeight() / 2, 0);
        } else {
            Vector point = hit.getHitPosition();
            BlockFace face = hit.getHitBlockFace();
            if (face != null) {
                point.add(face.getDirection().multiply(0.6));
            }
            anchor = point.toLocation(world);
        }
        drawRope(hand3d, anchor);

        Pull pull = new Pull(player, target, anchor);
        pulls.put(player.getUniqueId(), pull);
        pull.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(pull), 1L, 1L);
        return true;
    }

    private void tick(Pull pull) {
        Player player = pull.player;
        if (!player.isOnline() || player.isDead() || !isEnabled()) {
            stop(pull, false);
            return;
        }
        if (cancelOnSneak && player.isSneaking() && pull.ticks > 2) {
            stop(pull, false);
            return;
        }
        if (pull.target != null && (!pull.target.isValid() || pull.target.isDead()
                || !pull.target.getWorld().equals(player.getWorld()))) {
            stop(pull, false);
            return;
        }
        Location anchor = pull.anchorNow();
        Location center = player.getLocation().add(0, player.getHeight() / 2, 0);
        Vector diff = anchor.toVector().subtract(center.toVector());
        double distance = diff.length();
        double stopDistance = pull.target != null ? stopDistanceEntity : stopDistanceBlock;

        if (distance <= stopDistance) {
            arrive(pull, diff);
            return;
        }
        if (++pull.ticks > maxPullTicks) {
            stop(pull, false);
            return;
        }
        Vector velocity = diff.normalize().multiply(Math.min(pullSpeed, distance));
        player.setVelocity(velocity);
        if (resetFallDistance) {
            player.setFallDistance(0);
        }
        if (pull.ticks % ropeInterval == 0) {
            drawRope(handPoint(player), anchor);
        }
    }

    private void arrive(Pull pull, Vector diff) {
        Player player = pull.player;
        Vector last = diff.lengthSquared() > 1.0E-6 ? diff.normalize().multiply(pullSpeed * arriveVelocityMultiplier) : new Vector();
        player.setVelocity(last);
        if (resetFallDistance) {
            player.setFallDistance(0);
        }
        ParticleEffect.playAll(arriveParticles, player.getLocation());

        LivingEntity target = pull.target;
        if (target != null && Targets.isValid(player, target)
                && (!respectProtection || Targets.canHarm(player, target))) {
            PotionSpec.applyAll(hitEffects, target);
            Targets.damage(player, target, hitDamage);
            Location at = target.getLocation().add(0, target.getHeight() / 2, 0);
            ParticleEffect.playAll(hitParticles, at);
            playSounds(hitSounds, at);
        }
        stop(pull, true);
    }

    private void stop(Pull pull, boolean arrived) {
        if (pull.task != null) {
            pull.task.cancel();
        }
        pulls.remove(pull.player.getUniqueId(), pull);
        plugin.debug(ID + ": " + pull.player.getName() + (arrived ? " долетел" : " — притягивание прервано"));
    }

    private void stop(UUID uuid) {
        Pull pull = pulls.get(uuid);
        if (pull != null) {
            stop(pull, false);
        }
    }

    private void drawRope(Location from, Location to) {
        for (ParticleEffect effect : ropeParticles) {
            effect.line(from, to, ropeSpacing);
        }
    }

    private static Location handPoint(Player player) {
        Location eye = player.getEyeLocation();
        return eye.subtract(0, 0.35, 0).add(eye.getDirection().multiply(0.4));
    }

    private static void playSounds(List<SoundEffect> sounds, Location at) {
        for (SoundEffect sound : sounds) {
            sound.play(at);
        }
    }

    @Override
    public void shutdown() {
        for (Pull pull : List.copyOf(pulls.values())) {
            stop(pull, false);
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        stop(event.getPlayer().getUniqueId());
    }
}
