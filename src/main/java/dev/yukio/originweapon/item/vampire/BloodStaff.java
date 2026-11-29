package dev.yukio.originweapon.item.vampire;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Посох Крови (ItemsAdder: vampire_weapon).
 * <p>
 * ПКМ — в точке взгляда кровавый вихрь: стягивает к центру существ (даже в воздухе)
 * и периодически ранит. В конце — кровавый взрыв (доп. урон) и метка крови на задетых
 * (слабость); появляются волки и бегут бить случайные помеченные цели. Всё — от имени
 * владельца и только там, где PvP / урон мобам разрешён.
 */
public final class BloodStaff extends AbilityItem {

    public static final String ID = "vampire_weapon";

    private final class Vortex {
        final Player owner;
        final Location center;
        final int endTick;
        final List<LivingEntity> touched = new ArrayList<>();
        int age;
        double angle;
        BukkitTask task;

        Vortex(Player owner, Location center, int endTick) {
            this.owner = owner;
            this.center = center;
            this.endTick = endTick;
        }
    }

    /** Метки крови и волки одного применения. */
    private final class Hunt {
        final Player owner;
        final int endTick;
        final List<LivingEntity> marked;
        final List<Wolf> wolves = new ArrayList<>();
        int age;
        BukkitTask task;

        Hunt(Player owner, int endTick, List<LivingEntity> marked) {
            this.owner = owner;
            this.endTick = endTick;
            this.marked = marked;
        }
    }

    private final NamespacedKey wolfKey;
    private final List<Vortex> vortices = new ArrayList<>();
    private final List<Hunt> hunts = new ArrayList<>();
    /** Волк → цель. */
    private final Map<UUID, UUID> wolfTargets = new HashMap<>();

    // --- вихрь ---
    private double range;
    private double radius;
    private double vortexHeight;
    private int duration;
    private double pullStrength;
    private double maxPullSpeed;
    private double vortexDamage;
    private int damageInterval;
    private boolean respectProtection;
    private int spiralArms;
    private int spiralPoints;
    private double spiralTwist;
    private double spiralSpeed;
    private List<ParticleEffect> spiralParticles = List.of();
    private List<ParticleEffect> centerParticles = List.of();
    private List<ParticleEffect> victimParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private int loopSoundInterval;
    private List<SoundEffect> loopSounds = List.of();

    // --- взрыв и метка ---
    private double explosionRadius;
    private double explosionDamage;
    private List<ParticleEffect> explosionParticles = List.of();
    private List<SoundEffect> explosionSounds = List.of();
    private int markTicks;
    private List<PotionSpec> markEffects = List.of();
    private int markParticleInterval;
    private List<ParticleEffect> markParticles = List.of();

    // --- волки ---
    private boolean wolvesEnabled;
    private int wolfCount;
    private int wolfLifetime;
    private double wolfDamage;
    private double wolfHitDistance;
    private double wolfPathSpeed;
    private int wolfHitCooldown;
    private List<ParticleEffect> wolfSpawnParticles = List.of();
    private List<ParticleEffect> wolfVanishParticles = List.of();
    private List<SoundEffect> wolfSpawnSounds = List.of();
    private List<SoundEffect> wolfHitSounds = List.of();

    public BloodStaff(OriginWeapon plugin) {
        super(plugin, ID);
        this.wolfKey = new NamespacedKey(plugin, "blood_wolf");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        range = Math.max(1, section.getDouble("vortex.range", 20));
        radius = Math.max(0.5, section.getDouble("vortex.radius", 6));
        vortexHeight = Math.max(0.5, section.getDouble("vortex.height", 4));
        duration = Math.max(1, section.getInt("vortex.duration-ticks", 100));
        pullStrength = Math.max(0, section.getDouble("vortex.pull-strength", 0.12));
        maxPullSpeed = Math.max(0.05, section.getDouble("vortex.max-pull-speed", 0.6));
        vortexDamage = Math.max(0, section.getDouble("vortex.damage", 1.5));
        damageInterval = Math.max(1, section.getInt("vortex.damage-interval-ticks", 20));
        respectProtection = section.getBoolean("vortex.respect-protection", true);
        spiralArms = Math.max(1, section.getInt("vortex.spiral.arms", 3));
        spiralPoints = Math.max(2, section.getInt("vortex.spiral.points", 14));
        spiralTwist = section.getDouble("vortex.spiral.twist", 0.6);
        spiralSpeed = section.getDouble("vortex.spiral.speed", 0.25);
        spiralParticles = readParticles(section, "vortex.spiral.particles");
        centerParticles = readParticles(section, "vortex.center-particles");
        victimParticles = readParticles(section, "vortex.victim-particles");
        startSounds = readSounds(section, "vortex.start-sounds");
        loopSoundInterval = Math.max(1, section.getInt("vortex.loop-sound-interval-ticks", 20));
        loopSounds = readSounds(section, "vortex.loop-sounds");

        explosionRadius = Math.max(0, section.getDouble("explosion.radius", 6));
        explosionDamage = Math.max(0, section.getDouble("explosion.damage", 6));
        explosionParticles = readParticles(section, "explosion.particles");
        explosionSounds = readSounds(section, "explosion.sounds");
        markTicks = Math.max(1, section.getInt("mark.duration-ticks", 200));
        markEffects = readEffects(section, "mark.effects");
        markParticleInterval = Math.max(1, section.getInt("mark.particle-interval-ticks", 10));
        markParticles = readParticles(section, "mark.particles");

        wolvesEnabled = section.getBoolean("wolves.enabled", true);
        wolfCount = Math.max(0, section.getInt("wolves.count", 2));
        wolfLifetime = Math.max(20, section.getInt("wolves.lifetime-ticks", 200));
        wolfDamage = Math.max(0, section.getDouble("wolves.damage", 4.0));
        wolfHitDistance = Math.max(1, section.getDouble("wolves.hit-distance", 1.8));
        wolfPathSpeed = Math.max(0.1, section.getDouble("wolves.path-speed", 1.5));
        wolfHitCooldown = Math.max(1, section.getInt("wolves.hit-cooldown-ticks", 20));
        wolfSpawnParticles = readParticles(section, "wolves.spawn-particles");
        wolfVanishParticles = readParticles(section, "wolves.vanish-particles");
        wolfSpawnSounds = readSounds(section, "wolves.spawn-sounds");
        wolfHitSounds = readSounds(section, "wolves.hit-sounds");
    }

    // ── вихрь ────────────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult hit = player.getWorld().rayTraceBlocks(eye, dir, range, FluidCollisionMode.NEVER, true);
        Location center = hit != null
                ? hit.getHitPosition().toLocation(player.getWorld()).add(0, 0.2, 0)
                : eye.clone().add(dir.multiply(range));
        Vortex vortex = new Vortex(player, center, Bukkit.getCurrentTick() + duration);
        vortices.add(vortex);
        SoundEffect.playAll(startSounds, center);
        vortex.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickVortex(vortex), 0L, 1L);
        return true;
    }

    private void tickVortex(Vortex v) {
        Player owner = v.owner;
        if (!owner.isOnline() || !isEnabled() || !v.center.isWorldLoaded()
                || !owner.getWorld().equals(v.center.getWorld())) {
            stopVortex(v);
            return;
        }
        if (Bukkit.getCurrentTick() >= v.endTick) {
            explode(v);
            stopVortex(v);
            return;
        }
        int age = v.age++;
        drawSpiral(v);
        if (age % 2 == 0) {
            ParticleEffect.playAll(centerParticles, v.center);
        }
        if (age > 0 && age % loopSoundInterval == 0) {
            SoundEffect.playAll(loopSounds, v.center);
        }
        boolean damageTick = age > 0 && age % damageInterval == 0;
        for (LivingEntity entity : v.center.getNearbyLivingEntities(radius, vortexHeight, radius)) {
            if (!Targets.isValid(owner, entity) || entity.getPersistentDataContainer().has(wolfKey)
                    || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            if (!v.touched.contains(entity)) {
                v.touched.add(entity);
            }
            pull(v.center, entity);
            if (damageTick) {
                Targets.damage(owner, entity, vortexDamage);
                ParticleEffect.playAll(victimParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            }
        }
    }

    private void pull(Location center, LivingEntity entity) {
        Location body = entity.getLocation().add(0, entity.getHeight() / 2, 0);
        Vector diff = center.toVector().add(new Vector(0, 0.5, 0)).subtract(body.toVector());
        double distance = diff.length();
        if (distance < 0.6) {
            return;
        }
        Vector pullVec = diff.multiply(1 / distance).multiply(Math.min(maxPullSpeed, pullStrength * distance));
        Vector current = entity.getVelocity();
        Vector velocity = current.multiply(0.6).add(pullVec);
        if (velocity.length() > maxPullSpeed * 1.5) {
            velocity.normalize().multiply(maxPullSpeed * 1.5);
        }
        entity.setVelocity(velocity);
        entity.setFallDistance(0);
    }

    private void drawSpiral(Vortex v) {
        v.angle += spiralSpeed;
        for (int arm = 0; arm < spiralArms; arm++) {
            double armOffset = 2 * Math.PI * arm / spiralArms;
            for (int k = 1; k <= spiralPoints; k++) {
                double t = (double) k / spiralPoints;
                double r = radius * t;
                double a = v.angle + armOffset + k * spiralTwist;
                double y = (1 - t) * Math.min(vortexHeight, 2.5);
                Location point = v.center.clone().add(Math.cos(a) * r, y, Math.sin(a) * r);
                ParticleEffect.playAll(spiralParticles, point);
            }
        }
    }

    private void stopVortex(Vortex v) {
        if (v.task != null) {
            v.task.cancel();
        }
        vortices.remove(v);
    }

    // ── взрыв, метка, волки ──────────────────────────────────────────

    private void explode(Vortex v) {
        Player owner = v.owner;
        ParticleEffect.playAll(explosionParticles, v.center);
        SoundEffect.playAll(explosionSounds, v.center);
        List<LivingEntity> marked = new ArrayList<>();
        List<LivingEntity> candidates = new ArrayList<>(v.center.getNearbyLivingEntities(explosionRadius));
        for (LivingEntity touched : v.touched) {
            if (!candidates.contains(touched)) {
                candidates.add(touched);
            }
        }
        for (LivingEntity entity : candidates) {
            if (!entity.isValid() || !Targets.isValid(owner, entity) || entity.getPersistentDataContainer().has(wolfKey)
                    || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            Targets.damage(owner, entity, explosionDamage);
            if (entity.isDead()) {
                continue;
            }
            PotionSpec.applyAll(markEffects, entity);
            marked.add(entity);
        }
        if (marked.isEmpty()) {
            return;
        }
        Hunt hunt = new Hunt(owner, Bukkit.getCurrentTick() + markTicks, marked);
        hunts.add(hunt);
        if (wolvesEnabled) {
            for (int i = 0; i < wolfCount; i++) {
                spawnWolf(hunt, v.center);
            }
        }
        hunt.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickHunt(hunt), 1L, 1L);
    }

    private void spawnWolf(Hunt hunt, Location center) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Location at = center.clone().add(random.nextDouble(-1.5, 1.5), 0.2, random.nextDouble(-1.5, 1.5));
        Wolf wolf = at.getWorld().spawn(at, Wolf.class, w -> {
            w.setPersistent(false);
            w.setAngry(true);
            w.getPersistentDataContainer().set(wolfKey, PersistentDataType.STRING, hunt.owner.getUniqueId().toString());
            AttributeInstance speed = w.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null) {
                speed.setBaseValue(Math.max(speed.getBaseValue(), 0.4));
            }
        });
        hunt.wolves.add(wolf);
        ParticleEffect.playAll(wolfSpawnParticles, at.clone().add(0, 0.5, 0));
        SoundEffect.playAll(wolfSpawnSounds, at);
        retarget(hunt, wolf);
    }

    private @Nullable LivingEntity aliveMarked(Hunt hunt) {
        hunt.marked.removeIf(e -> !e.isValid() || e.isDead());
        if (hunt.marked.isEmpty()) {
            return null;
        }
        return hunt.marked.get(ThreadLocalRandom.current().nextInt(hunt.marked.size()));
    }

    private void retarget(Hunt hunt, Wolf wolf) {
        LivingEntity target = aliveMarked(hunt);
        if (target == null) {
            wolfTargets.remove(wolf.getUniqueId());
            return;
        }
        wolfTargets.put(wolf.getUniqueId(), target.getUniqueId());
        wolf.setTarget(target);
        wolf.getPathfinder().moveTo(target, wolfPathSpeed);
    }

    private void tickHunt(Hunt hunt) {
        int now = Bukkit.getCurrentTick();
        int age = hunt.age++;
        hunt.marked.removeIf(e -> !e.isValid() || e.isDead());
        if (now >= hunt.endTick || !hunt.owner.isOnline() || !isEnabled() || hunt.marked.isEmpty()) {
            stopHunt(hunt);
            return;
        }
        if (age % markParticleInterval == 0) {
            for (LivingEntity entity : hunt.marked) {
                ParticleEffect.playAll(markParticles, entity.getLocation().add(0, entity.getHeight() * 0.7, 0));
            }
        }
        var it = hunt.wolves.iterator();
        while (it.hasNext()) {
            Wolf wolf = it.next();
            if (!wolf.isValid() || wolf.getTicksLived() > wolfLifetime) {
                vanish(wolf);
                it.remove();
                continue;
            }
            UUID targetId = wolfTargets.get(wolf.getUniqueId());
            Entity target = targetId == null ? null : Bukkit.getEntity(targetId);
            if (!(target instanceof LivingEntity living) || living.isDead() || !hunt.marked.contains(living)) {
                retarget(hunt, wolf);
                continue;
            }
            if (wolf.getLocation().distanceSquared(living.getLocation()) <= wolfHitDistance * wolfHitDistance) {
                if (wolf.getTicksLived() % wolfHitCooldown == 0
                        && Targets.isValid(hunt.owner, living)
                        && (!respectProtection || Targets.canHarm(hunt.owner, living))) {
                    Targets.damage(hunt.owner, living, wolfDamage);
                    SoundEffect.playAll(wolfHitSounds, living.getLocation());
                    retarget(hunt, wolf); // следующая случайная метка
                }
            } else if (wolf.getTicksLived() % 5 == 0) {
                wolf.setTarget(living);
                wolf.getPathfinder().moveTo(living, wolfPathSpeed);
            }
        }
    }

    private void vanish(Wolf wolf) {
        wolfTargets.remove(wolf.getUniqueId());
        if (wolf.isValid()) {
            ParticleEffect.playAll(wolfVanishParticles, wolf.getLocation().add(0, 0.5, 0));
            wolf.remove();
        }
    }

    private void stopHunt(Hunt hunt) {
        if (hunt.task != null) {
            hunt.task.cancel();
        }
        hunt.wolves.forEach(this::vanish);
        hunt.wolves.clear();
        hunts.remove(hunt);
    }

    // ── поведение волков ─────────────────────────────────────────────

    private boolean isOurs(Entity entity) {
        return entity.getPersistentDataContainer().has(wolfKey);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWolfTarget(EntityTargetEvent event) {
        UUID target = wolfTargets.get(event.getEntity().getUniqueId());
        if (target == null) {
            if (isOurs(event.getEntity())) {
                event.setCancelled(true);
            }
            return;
        }
        Entity newTarget = event.getTarget();
        if (newTarget == null || !newTarget.getUniqueId().equals(target)) {
            event.setCancelled(true);
        }
    }

    /** Волки неуязвимы, их собственный укус отменён — урон наносит плагин от имени владельца. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWolfDamage(EntityDamageEvent event) {
        if (isOurs(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity && isOurs(byEntity.getDamager())) {
            event.setCancelled(true);
        }
    }

    @Override
    public void shutdown() {
        for (Vortex v : List.copyOf(vortices)) {
            stopVortex(v);
        }
        for (Hunt hunt : List.copyOf(hunts)) {
            stopHunt(hunt);
        }
    }
}
