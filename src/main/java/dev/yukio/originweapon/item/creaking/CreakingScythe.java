package dev.yukio.originweapon.item.creaking;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Creaking;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Коса Скрипуна (ItemsAdder: creaking_scythe).
 * <p>
 * ПКМ: несколько ударных волн косы с интервалом в сторону взгляда (конусом);
 * рядом появляются скрипуны и бьют случайные цели вокруг владельца; всех в радиусе
 * опутывают корни — держат на месте до конца таймера. Всё — от имени владельца и
 * только там, где PvP / урон мобам разрешён.
 * <p>
 * Ванильный скрипун замирает, когда на него смотрят, поэтому призванными скрипунами
 * управляет плагин: двигает их к цели по земле и наносит удар сам.
 */
public final class CreakingScythe extends AbilityItem {

    public static final String ID = "creaking_scythe";

    private final class Cast {
        final Player owner;
        final List<Creaking> creakings = new ArrayList<>();
        final Map<UUID, UUID> creakingTargets = new HashMap<>();
        final Map<UUID, Integer> creakingLastHit = new HashMap<>();
        int age;
        int wavesDone;
        BukkitTask task;

        Cast(Player owner) {
            this.owner = owner;
        }
    }

    private record Root(LivingEntity entity, Location anchor, int endTick) {
    }

    private final NamespacedKey creakingKey;
    private final Map<UUID, Cast> casts = new HashMap<>();
    private final Map<UUID, Root> roots = new HashMap<>();
    private @Nullable BukkitTask rootTask;

    // --- волны ---
    private int waveCount;
    private int waveInterval;
    private double waveRange;
    private double waveCos;
    private double waveDamage;
    private boolean respectProtection;
    private double waveSpacing;
    private List<ParticleEffect> waveParticles = List.of();
    private List<ParticleEffect> waveHitParticles = List.of();
    private List<SoundEffect> waveSounds = List.of();

    // --- скрипуны ---
    private boolean creakingsEnabled;
    private int creakingCount;
    private int creakingLifetime;
    private double creakingSearchRadius;
    private double creakingSpeed;
    private double creakingDamage;
    private double creakingHitDistance;
    private int creakingHitCooldown;
    private List<ParticleEffect> creakingSpawnParticles = List.of();
    private List<ParticleEffect> creakingVanishParticles = List.of();
    private List<SoundEffect> creakingSpawnSounds = List.of();
    private List<SoundEffect> creakingHitSounds = List.of();

    // --- корни ---
    private boolean rootsEnabled;
    private double rootsRadius;
    private int rootsDuration;
    private double rootsHoldDistance;
    private List<PotionSpec> rootsEffects = List.of();
    private int rootsParticleInterval;
    private List<ParticleEffect> rootsParticles = List.of();
    private List<SoundEffect> rootsSounds = List.of();

    public CreakingScythe(OriginWeapon plugin) {
        super(plugin, ID);
        this.creakingKey = new NamespacedKey(plugin, "scythe_creaking");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        waveCount = Math.max(1, section.getInt("waves.count", 4));
        waveInterval = Math.max(1, section.getInt("waves.interval-ticks", 10));
        waveRange = Math.max(1, section.getDouble("waves.range", 7));
        waveCos = Math.cos(Math.toRadians(Math.clamp(section.getDouble("waves.angle-degrees", 40), 1, 180) / 2));
        waveDamage = Math.max(0, section.getDouble("waves.damage", 3.0));
        respectProtection = section.getBoolean("waves.respect-protection", true);
        waveSpacing = Math.max(0.2, section.getDouble("waves.particle-spacing", 0.7));
        waveParticles = readParticles(section, "waves.particles");
        waveHitParticles = readParticles(section, "waves.hit-particles");
        waveSounds = readSounds(section, "waves.sounds");

        creakingsEnabled = section.getBoolean("creakings.enabled", true);
        creakingCount = Math.max(0, section.getInt("creakings.count", 2));
        creakingLifetime = Math.max(20, section.getInt("creakings.lifetime-ticks", 200));
        creakingSearchRadius = Math.max(1, section.getDouble("creakings.search-radius", 10));
        creakingSpeed = Math.max(0.05, section.getDouble("creakings.speed", 0.3));
        creakingDamage = Math.max(0, section.getDouble("creakings.damage", 4.0));
        creakingHitDistance = Math.max(1, section.getDouble("creakings.hit-distance", 2.0));
        creakingHitCooldown = Math.max(1, section.getInt("creakings.hit-cooldown-ticks", 20));
        creakingSpawnParticles = readParticles(section, "creakings.spawn-particles");
        creakingVanishParticles = readParticles(section, "creakings.vanish-particles");
        creakingSpawnSounds = readSounds(section, "creakings.spawn-sounds");
        creakingHitSounds = readSounds(section, "creakings.hit-sounds");

        rootsEnabled = section.getBoolean("roots.enabled", true);
        rootsRadius = Math.max(0.5, section.getDouble("roots.radius", 5));
        rootsDuration = Math.max(1, section.getInt("roots.duration-ticks", 60));
        rootsHoldDistance = Math.max(0.05, section.getDouble("roots.hold-distance", 0.3));
        rootsEffects = readEffects(section, "roots.effects");
        rootsParticleInterval = Math.max(1, section.getInt("roots.particle-interval-ticks", 4));
        rootsParticles = readParticles(section, "roots.particles");
        rootsSounds = readSounds(section, "roots.sounds");
    }

    // ── активация ────────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (casts.containsKey(player.getUniqueId())) {
            return false;
        }
        Cast cast = new Cast(player);
        casts.put(player.getUniqueId(), cast);
        if (rootsEnabled) {
            entangle(player);
        }
        if (creakingsEnabled) {
            for (int i = 0; i < creakingCount; i++) {
                spawnCreaking(cast, i);
            }
        }
        cast.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(cast), 0L, 1L);
        return true;
    }

    private void tick(Cast cast) {
        Player owner = cast.owner;
        if (!owner.isOnline() || owner.isDead() || !isEnabled()) {
            stop(cast);
            return;
        }
        int age = cast.age++;
        if (cast.wavesDone < waveCount && age % waveInterval == 0) {
            wave(owner);
            cast.wavesDone++;
        }
        tickCreakings(cast);
        if (cast.wavesDone >= waveCount && cast.creakings.isEmpty()) {
            stop(cast);
        }
    }

    // ── волны косы ───────────────────────────────────────────────────

    private void wave(Player owner) {
        Location eye = owner.getEyeLocation();
        Vector dir = eye.getDirection().setY(0);
        if (dir.lengthSquared() < 1.0E-4) {
            dir = new Vector(0, 0, 1);
        }
        dir.normalize();
        Location origin = owner.getLocation().add(0, 1.0, 0);
        SoundEffect.playAll(waveSounds, origin);
        drawArc(origin, dir);
        for (LivingEntity entity : origin.getNearbyLivingEntities(waveRange, 2.5, waveRange)) {
            if (!Targets.isValid(owner, entity) || entity.getPersistentDataContainer().has(creakingKey)) {
                continue;
            }
            Vector to = entity.getLocation().toVector().subtract(owner.getLocation().toVector()).setY(0);
            double distance = to.length();
            if (distance > waveRange || distance < 1.0E-3 || to.multiply(1 / distance).dot(dir) < waveCos) {
                continue;
            }
            if (respectProtection && !Targets.canHarm(owner, entity)) {
                continue;
            }
            Targets.damage(owner, entity, waveDamage);
            ParticleEffect.playAll(waveHitParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
        }
    }

    /** Дуга частиц веером по конусу удара. */
    private void drawArc(Location origin, Vector dir) {
        double halfAngle = Math.acos(waveCos);
        double baseAngle = Math.atan2(dir.getZ(), dir.getX());
        for (double r = 1.0; r <= waveRange; r += waveSpacing) {
            int points = Math.max(3, (int) (r * halfAngle * 2 / waveSpacing));
            for (int i = 0; i <= points; i++) {
                double a = baseAngle - halfAngle + 2 * halfAngle * i / points;
                ParticleEffect.playAll(waveParticles, origin.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
            }
        }
    }

    // ── корни ────────────────────────────────────────────────────────

    private void entangle(Player owner) {
        int until = Bukkit.getCurrentTick() + rootsDuration;
        boolean any = false;
        for (LivingEntity entity : owner.getLocation().getNearbyLivingEntities(rootsRadius)) {
            if (!Targets.isValid(owner, entity) || entity.getPersistentDataContainer().has(creakingKey)
                    || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            roots.put(entity.getUniqueId(), new Root(entity, entity.getLocation(), until));
            PotionSpec.applyAll(rootsEffects, entity);
            SoundEffect.playAll(rootsSounds, entity.getLocation());
            any = true;
        }
        if (any && rootTask == null) {
            rootTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickRoots, 1L, 1L);
        }
    }

    private void tickRoots() {
        int now = Bukkit.getCurrentTick();
        var it = roots.values().iterator();
        while (it.hasNext()) {
            Root root = it.next();
            LivingEntity entity = root.entity();
            if (!entity.isValid() || entity.isDead() || now >= root.endTick()
                    || !entity.getWorld().equals(root.anchor().getWorld())) {
                it.remove();
                continue;
            }
            Location loc = entity.getLocation();
            if (loc.distanceSquared(root.anchor()) > rootsHoldDistance * rootsHoldDistance) {
                Location back = root.anchor().clone();
                back.setYaw(loc.getYaw());
                back.setPitch(loc.getPitch());
                entity.teleport(back);
            }
            entity.setVelocity(new Vector());
            if ((root.endTick() - now) % rootsParticleInterval == 0) {
                ParticleEffect.playAll(rootsParticles, root.anchor().clone().add(0, 0.2, 0));
            }
        }
        if (roots.isEmpty() && rootTask != null) {
            rootTask.cancel();
            rootTask = null;
        }
    }

    // ── скрипуны ─────────────────────────────────────────────────────

    private void spawnCreaking(Cast cast, int index) {
        Player owner = cast.owner;
        Location loc = owner.getLocation();
        double yaw = Math.toRadians(loc.getYaw());
        double side = index % 2 == 0 ? 1 : -1;
        Location at = loc.clone().add(-Math.cos(yaw) * 1.5 * side, 0, -Math.sin(yaw) * 1.5 * side);
        at.setY(groundY(at.getWorld(), at.getX(), at.getY(), at.getZ()));
        Creaking creaking = at.getWorld().spawn(at, Creaking.class, c -> {
            c.setPersistent(false);
            c.setAI(false);
            c.setCanPickupItems(false);
            c.getPersistentDataContainer().set(creakingKey, PersistentDataType.STRING, owner.getUniqueId().toString());
        });
        cast.creakings.add(creaking);
        ParticleEffect.playAll(creakingSpawnParticles, at.clone().add(0, 1.2, 0));
        SoundEffect.playAll(creakingSpawnSounds, at);
        pickTarget(cast, creaking);
    }

    private void pickTarget(Cast cast, Creaking creaking) {
        Player owner = cast.owner;
        List<LivingEntity> candidates = new ArrayList<>();
        for (LivingEntity entity : owner.getLocation().getNearbyLivingEntities(creakingSearchRadius)) {
            if (Targets.isValid(owner, entity) && !entity.getPersistentDataContainer().has(creakingKey)
                    && (!respectProtection || Targets.canHarm(owner, entity))) {
                candidates.add(entity);
            }
        }
        if (candidates.isEmpty()) {
            cast.creakingTargets.remove(creaking.getUniqueId());
            return;
        }
        LivingEntity target = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        cast.creakingTargets.put(creaking.getUniqueId(), target.getUniqueId());
    }

    private void tickCreakings(Cast cast) {
        int now = Bukkit.getCurrentTick();
        var it = cast.creakings.iterator();
        while (it.hasNext()) {
            Creaking creaking = it.next();
            if (!creaking.isValid() || creaking.getTicksLived() > creakingLifetime
                    || !creaking.getWorld().equals(cast.owner.getWorld())) {
                vanish(cast, creaking);
                it.remove();
                continue;
            }
            UUID targetId = cast.creakingTargets.get(creaking.getUniqueId());
            Entity target = targetId == null ? null : Bukkit.getEntity(targetId);
            if (!(target instanceof LivingEntity living) || living.isDead()
                    || !living.getWorld().equals(creaking.getWorld())) {
                if (creaking.getTicksLived() % 10 == 0) {
                    pickTarget(cast, creaking);
                }
                continue;
            }
            Location from = creaking.getLocation();
            Vector diff = living.getLocation().toVector().subtract(from.toVector()).setY(0);
            double distance = diff.length();
            if (distance <= creakingHitDistance) {
                Integer last = cast.creakingLastHit.get(creaking.getUniqueId());
                if (last == null || now - last >= creakingHitCooldown) {
                    cast.creakingLastHit.put(creaking.getUniqueId(), now);
                    creaking.swingMainHand();
                    if (Targets.isValid(cast.owner, living)
                            && (!respectProtection || Targets.canHarm(cast.owner, living))) {
                        Targets.damage(cast.owner, living, creakingDamage);
                        SoundEffect.playAll(creakingHitSounds, living.getLocation());
                    }
                    pickTarget(cast, creaking); // следующая случайная цель
                }
                continue;
            }
            // шаг к цели по земле
            Vector step = diff.multiply(Math.min(creakingSpeed, distance - creakingHitDistance * 0.8) / distance);
            Location next = from.clone().add(step);
            next.setY(groundY(next.getWorld(), next.getX(), from.getY(), next.getZ()));
            next.setYaw((float) Math.toDegrees(Math.atan2(-diff.getX(), diff.getZ())));
            next.setPitch(0);
            creaking.teleport(next);
        }
    }

    /** Высота поверхности под точкой (поиск ±2 блока от y), чтобы скрипун шёл по земле. */
    private static double groundY(World world, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int by = (int) Math.floor(y);
        for (int dy = 2; dy >= -3; dy--) {
            Block block = world.getBlockAt(bx, by + dy - 1, bz);
            Block above = block.getRelative(0, 1, 0);
            if (!block.isPassable() && above.isPassable() && above.getRelative(0, 1, 0).isPassable()) {
                return by + dy;
            }
        }
        return y;
    }

    private void vanish(Cast cast, Creaking creaking) {
        cast.creakingTargets.remove(creaking.getUniqueId());
        cast.creakingLastHit.remove(creaking.getUniqueId());
        if (creaking.isValid()) {
            ParticleEffect.playAll(creakingVanishParticles, creaking.getLocation().add(0, 1.2, 0));
            creaking.remove();
        }
    }

    private void stop(Cast cast) {
        if (cast.task != null) {
            cast.task.cancel();
        }
        casts.remove(cast.owner.getUniqueId(), cast);
        for (Creaking creaking : cast.creakings) {
            vanish(cast, creaking);
        }
        cast.creakings.clear();
    }

    private void stop(UUID owner) {
        Cast cast = casts.get(owner);
        if (cast != null) {
            stop(cast);
        }
    }

    // ── события ──────────────────────────────────────────────────────

    private boolean isOurs(Entity entity) {
        return entity.getPersistentDataContainer().has(creakingKey);
    }

    /** Призванные скрипуны неуязвимы и сами не наносят урон (урон — от плагина). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (isOurs(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity && isOurs(byEntity.getDamager())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (isOurs(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
        roots.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        stop(event.getPlayer().getUniqueId());
        roots.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stop(event.getPlayer().getUniqueId());
        roots.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (Cast cast : List.copyOf(casts.values())) {
            stop(cast);
        }
        roots.clear();
        if (rootTask != null) {
            rootTask.cancel();
            rootTask = null;
        }
    }
}
