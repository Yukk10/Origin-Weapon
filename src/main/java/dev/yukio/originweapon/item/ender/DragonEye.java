package dev.yukio.originweapon.item.ender;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Око Дракона (ItemsAdder: ender_weapon).
 * <p>
 * ПКМ — на время действия, пока предмет в руке, владелец окружён аурой Края.
 * Все, кто на него смотрит (а также мобы, атакующие его), периодически получают урон.
 * Рядом с владельцем парой появляются эндермены, бегут к случайной цели из смотрящих,
 * бьют её и исчезают — и так по кругу. Урон наносится от имени владельца, поэтому
 * защита регионов (PvP / урон мобам) работает как обычно.
 */
public final class DragonEye extends AbilityItem {

    public static final String ID = "ender_weapon";

    private final class Active {
        final Player owner;
        final int endTick;
        final List<Enderman> endermen = new ArrayList<>();
        int age;
        int nextPairTick;
        BukkitTask task;

        Active(Player owner, int endTick) {
            this.owner = owner;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey endermanKey;
    private final Map<UUID, Active> actives = new HashMap<>();
    /** Эндермен → цель. */
    private final Map<UUID, UUID> endermanTargets = new HashMap<>();

    // --- настройки ---
    private int durationTicks;
    private boolean requireHolding;
    private List<PotionSpec> selfEffects = List.of();
    private int auraInterval;
    private List<ParticleEffect> auraParticles = List.of();
    private List<ParticleEffect> activateParticles = List.of();
    private List<SoundEffect> activateSounds = List.of();
    private int ambientInterval;
    private List<SoundEffect> ambientSounds = List.of();
    private String actionbar = "";

    private double gazeRange;
    private double gazeCos;
    private boolean lineOfSight;
    private boolean includeMobs;
    private int damageInterval;
    private double gazeDamage;
    private boolean respectProtection;
    private List<ParticleEffect> gazeParticles = List.of();
    private List<SoundEffect> gazeSounds = List.of();

    private boolean endermenEnabled;
    private int pairInterval;
    private double sideOffset;
    private double pathSpeed;
    private double movementSpeed;
    private double endermanDamage;
    private double hitDistance;
    private int endermanLifetime;
    private List<ParticleEffect> endermanSpawnParticles = List.of();
    private List<ParticleEffect> endermanVanishParticles = List.of();
    private List<SoundEffect> endermanSpawnSounds = List.of();
    private List<SoundEffect> endermanHitSounds = List.of();

    public DragonEye(OriginWeapon plugin) {
        super(plugin, ID);
        this.endermanKey = new NamespacedKey(plugin, "dragon_eye_enderman");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        durationTicks = Math.max(1, section.getInt("active.duration-ticks", 200));
        requireHolding = section.getBoolean("active.require-holding", true);
        selfEffects = readEffects(section, "active.self-effects");
        auraInterval = Math.max(1, section.getInt("active.aura-interval-ticks", 4));
        auraParticles = readParticles(section, "active.aura-particles");
        activateParticles = readParticles(section, "active.activate-particles");
        activateSounds = readSounds(section, "active.activate-sounds");
        ambientInterval = Math.max(1, section.getInt("active.ambient-interval-ticks", 40));
        ambientSounds = readSounds(section, "active.ambient-sounds");
        actionbar = section.getString("active.actionbar", "");

        gazeRange = Math.max(1, section.getDouble("gaze.range", 24));
        gazeCos = Math.cos(Math.toRadians(Math.clamp(section.getDouble("gaze.angle-degrees", 10), 1, 90)));
        lineOfSight = section.getBoolean("gaze.line-of-sight", true);
        includeMobs = section.getBoolean("gaze.include-attacking-mobs", true);
        damageInterval = Math.max(1, section.getInt("gaze.damage-interval-ticks", 20));
        gazeDamage = Math.max(0, section.getDouble("gaze.damage", 2.0));
        respectProtection = section.getBoolean("gaze.respect-protection", true);
        gazeParticles = readParticles(section, "gaze.hit-particles");
        gazeSounds = readSounds(section, "gaze.hit-sounds");

        endermenEnabled = section.getBoolean("endermen.enabled", true);
        pairInterval = Math.max(1, section.getInt("endermen.pair-interval-ticks", 40));
        sideOffset = Math.max(0.5, section.getDouble("endermen.side-offset", 1.5));
        pathSpeed = Math.max(0.1, section.getDouble("endermen.path-speed", 1.6));
        movementSpeed = Math.max(0.05, section.getDouble("endermen.movement-speed", 0.45));
        endermanDamage = Math.max(0, section.getDouble("endermen.damage", 4.0));
        hitDistance = Math.max(1, section.getDouble("endermen.hit-distance", 2.0));
        endermanLifetime = Math.max(10, section.getInt("endermen.lifetime-ticks", 60));
        endermanSpawnParticles = readParticles(section, "endermen.spawn-particles");
        endermanVanishParticles = readParticles(section, "endermen.vanish-particles");
        endermanSpawnSounds = readSounds(section, "endermen.spawn-sounds");
        endermanHitSounds = readSounds(section, "endermen.hit-sounds");
    }

    // ── активация ────────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (actives.containsKey(player.getUniqueId())) {
            return false;
        }
        Active active = new Active(player, Bukkit.getCurrentTick() + durationTicks);
        actives.put(player.getUniqueId(), active);
        PotionSpec.applyAll(selfEffects, player);
        ParticleEffect.playAll(activateParticles, player.getLocation().add(0, 1, 0));
        SoundEffect.playAll(activateSounds, player.getLocation());
        active.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(active), 1L, 1L);
        return true;
    }

    private boolean isHolding(Player player) {
        PlayerInventory inv = player.getInventory();
        return matches(inv.getItemInMainHand()) || matches(inv.getItemInOffHand());
    }

    private void tick(Active a) {
        Player owner = a.owner;
        int now = Bukkit.getCurrentTick();
        if (!owner.isOnline() || owner.isDead() || now >= a.endTick || !isEnabled()) {
            stop(a);
            return;
        }
        int age = a.age++;
        tickEndermen(a);
        if (requireHolding && !isHolding(owner)) {
            return; // предмет убран из рук — действие на паузе
        }
        Location loc = owner.getLocation();
        if (age % auraInterval == 0) {
            ParticleEffect.playAll(auraParticles, loc.clone().add(0, 1, 0));
        }
        if (age % ambientInterval == 0) {
            SoundEffect.playAll(ambientSounds, loc);
        }
        if (!actionbar.isEmpty() && age % 10 == 0) {
            owner.sendActionBar(MiniMessage.miniMessage().deserialize(actionbar,
                    Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", (a.endTick - now) / 20.0))));
        }
        boolean damageTick = age % damageInterval == 0;
        boolean pairTick = endermenEnabled && a.endermen.isEmpty() && now >= a.nextPairTick;
        if (!damageTick && !pairTick) {
            return;
        }
        List<LivingEntity> watchers = findWatchers(owner);
        if (damageTick) {
            for (LivingEntity watcher : watchers) {
                Targets.damage(owner, watcher, gazeDamage);
                Location at = watcher.getLocation().add(0, watcher.getHeight() / 2, 0);
                ParticleEffect.playAll(gazeParticles, at);
                SoundEffect.playAll(gazeSounds, at);
            }
        }
        if (pairTick && !watchers.isEmpty()) {
            spawnPair(a, watchers);
            a.nextPairTick = now + pairInterval;
        }
    }

    /** Кто смотрит на владельца (и мобы, которые его атакуют). */
    private List<LivingEntity> findWatchers(Player owner) {
        List<LivingEntity> result = new ArrayList<>();
        Location ownerEye = owner.getEyeLocation();
        Location ownerBody = owner.getLocation().add(0, owner.getHeight() / 2, 0);
        for (LivingEntity entity : owner.getLocation().getNearbyLivingEntities(gazeRange)) {
            if (!Targets.isValid(owner, entity) || entity.getPersistentDataContainer().has(endermanKey)) {
                continue;
            }
            boolean watching;
            if (entity instanceof Player viewer) {
                watching = isLookingAt(viewer.getEyeLocation(), ownerEye) || isLookingAt(viewer.getEyeLocation(), ownerBody);
            } else {
                watching = includeMobs && entity instanceof Mob mob && mob.getTarget() == owner;
            }
            if (!watching || (lineOfSight && !entity.hasLineOfSight(owner))) {
                continue;
            }
            if (respectProtection && !Targets.canHarm(owner, entity)) {
                continue;
            }
            result.add(entity);
        }
        return result;
    }

    private boolean isLookingAt(Location eye, Location point) {
        Vector to = point.toVector().subtract(eye.toVector());
        double length = to.length();
        if (length < 1.0E-3) {
            return true;
        }
        return eye.getDirection().dot(to.multiply(1 / length)) >= gazeCos;
    }

    // ── эндермены ────────────────────────────────────────────────────

    private void spawnPair(Active a, List<LivingEntity> watchers) {
        Player owner = a.owner;
        Location loc = owner.getLocation();
        double yaw = Math.toRadians(loc.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw)).multiply(sideOffset);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int side = -1; side <= 1; side += 2) {
            Location at = loc.clone().add(right.clone().multiply(side));
            LivingEntity target = watchers.get(random.nextInt(watchers.size()));
            Enderman enderman = at.getWorld().spawn(at, Enderman.class, e -> {
                e.setPersistent(false);
                e.setCanPickupItems(false);
                e.setCarriedBlock(null);
                e.getPersistentDataContainer().set(endermanKey, PersistentDataType.STRING, owner.getUniqueId().toString());
                AttributeInstance speed = e.getAttribute(Attribute.MOVEMENT_SPEED);
                if (speed != null) {
                    speed.setBaseValue(movementSpeed);
                }
            });
            endermanTargets.put(enderman.getUniqueId(), target.getUniqueId());
            enderman.setTarget(target);
            enderman.getPathfinder().moveTo(target, pathSpeed);
            a.endermen.add(enderman);
            ParticleEffect.playAll(endermanSpawnParticles, at.clone().add(0, 1.4, 0));
            SoundEffect.playAll(endermanSpawnSounds, at);
        }
    }

    private void tickEndermen(Active a) {
        var it = a.endermen.iterator();
        while (it.hasNext()) {
            Enderman enderman = it.next();
            UUID targetId = endermanTargets.get(enderman.getUniqueId());
            Entity target = targetId == null ? null : Bukkit.getEntity(targetId);
            boolean expired = enderman.getTicksLived() > endermanLifetime;
            if (!enderman.isValid() || expired || !(target instanceof LivingEntity living) || living.isDead()
                    || !living.getWorld().equals(enderman.getWorld())) {
                vanish(enderman);
                it.remove();
                continue;
            }
            if (enderman.getLocation().distanceSquared(living.getLocation()) <= hitDistance * hitDistance) {
                enderman.swingMainHand();
                if (Targets.isValid(a.owner, living)
                        && (!respectProtection || Targets.canHarm(a.owner, living))) {
                    Targets.damage(a.owner, living, endermanDamage);
                    SoundEffect.playAll(endermanHitSounds, living.getLocation());
                }
                vanish(enderman);
                it.remove();
                continue;
            }
            if (enderman.getTicksLived() % 5 == 0) {
                enderman.setTarget(living);
                enderman.getPathfinder().moveTo(living, pathSpeed);
            }
        }
    }

    private void vanish(Enderman enderman) {
        endermanTargets.remove(enderman.getUniqueId());
        if (enderman.isValid()) {
            ParticleEffect.playAll(endermanVanishParticles, enderman.getLocation().add(0, 1.4, 0));
            enderman.remove();
        }
    }

    private void stop(Active a) {
        if (a.task != null) {
            a.task.cancel();
        }
        actives.remove(a.owner.getUniqueId(), a);
        for (Enderman enderman : a.endermen) {
            vanish(enderman);
        }
        a.endermen.clear();
    }

    private void stop(UUID owner) {
        Active a = actives.get(owner);
        if (a != null) {
            stop(a);
        }
    }

    @Override
    public void shutdown() {
        for (Active a : List.copyOf(actives.values())) {
            stop(a);
        }
    }

    // ── поведение эндерменов ─────────────────────────────────────────

    private boolean isOurs(Entity entity) {
        return entity.getPersistentDataContainer().has(endermanKey);
    }

    /** Эндермен бежит только к своей цели. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        UUID target = endermanTargets.get(event.getEntity().getUniqueId());
        if (target == null) {
            return;
        }
        Entity newTarget = event.getTarget();
        if (newTarget == null || !newTarget.getUniqueId().equals(target)) {
            event.setCancelled(true);
        }
    }

    /** Свой удар эндермена отменяем — урон наносит плагин от имени владельца; сами эндермены неуязвимы. */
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
    public void onTeleport(EntityTeleportEvent event) {
        if (isOurs(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent event) {
        if (isOurs(event.getEntity())) {
            event.setCancelled(true);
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
}
