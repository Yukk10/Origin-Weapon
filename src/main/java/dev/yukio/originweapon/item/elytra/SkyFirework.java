package dev.yukio.originweapon.item.elytra;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Physics;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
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
 * Небесный фейерверк (ItemsAdder: elytra_weapon).
 * <p>
 * ПКМ — подготовка к взлёту (дым), затем игрока подбрасывает вверх, за ним тянется
 * след дыма и искр, как за ракетой. На месте старта остаётся горящий след:
 * наступившие получают ожог (урон + поджог, с учётом защиты регионов).
 */
public final class SkyFirework extends AbilityItem {

    public static final String ID = "elytra_weapon";

    private final class Launch {
        final Player player;
        final Location origin;
        int age;
        boolean launched;
        BukkitTask task;

        Launch(Player player, Location origin) {
            this.player = player;
            this.origin = origin;
        }
    }

    private final class Burn {
        final UUID owner;
        final Location center;
        final int endTick;
        int age;
        BukkitTask task;

        Burn(UUID owner, Location center, int endTick) {
            this.owner = owner;
            this.center = center;
            this.endTick = endTick;
        }
    }

    private final Map<UUID, Launch> launches = new HashMap<>();
    private final List<Burn> burns = new ArrayList<>();
    private final Map<UUID, Integer> fallProtected = new HashMap<>();

    private int prepareTicks;
    private int prepareParticleInterval;
    private List<ParticleEffect> prepareParticles = List.of();
    private List<SoundEffect> prepareSounds = List.of();
    private int prepareSoundInterval;
    private List<SoundEffect> prepareLoopSounds = List.of();

    private double height;
    private double launchVelocity;
    private int trailTicks;
    private List<ParticleEffect> trailParticles = List.of();
    private List<SoundEffect> launchSounds = List.of();
    private int fallProtectionTicks;

    private boolean burnEnabled;
    private int burnDuration;
    private double burnRadius;
    private double burnHeight;
    private int burnInterval;
    private int burnFireTicks;
    private double burnDamage;
    private boolean respectProtection;
    private List<ParticleEffect> burnParticles = List.of();
    private int burnSoundInterval;
    private List<SoundEffect> burnSounds = List.of();

    public SkyFirework(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        prepareTicks = Math.max(0, section.getInt("prepare.duration-ticks", 60));
        prepareParticleInterval = Math.max(1, section.getInt("prepare.particle-interval-ticks", 2));
        prepareParticles = readParticles(section, "prepare.particles");
        prepareSounds = readSounds(section, "prepare.start-sounds");
        prepareSoundInterval = Math.max(1, section.getInt("prepare.sound-interval-ticks", 20));
        prepareLoopSounds = readSounds(section, "prepare.loop-sounds");

        height = Math.max(0.5, section.getDouble("launch.height", 20));
        launchVelocity = Physics.velocityForHeight(height);
        trailTicks = Math.max(1, section.getInt("launch.trail-ticks", 30));
        trailParticles = readParticles(section, "launch.trail-particles");
        launchSounds = readSounds(section, "launch.sounds");
        fallProtectionTicks = Math.max(0, section.getInt("launch.fall-protection-ticks", 400));

        burnEnabled = section.getBoolean("burn-trail.enabled", true);
        burnDuration = Math.max(1, section.getInt("burn-trail.duration-ticks", 100));
        burnRadius = Math.max(0.3, section.getDouble("burn-trail.radius", 1.5));
        burnHeight = Math.max(0.3, section.getDouble("burn-trail.height", 1.5));
        burnInterval = Math.max(1, section.getInt("burn-trail.check-interval-ticks", 5));
        burnFireTicks = Math.max(0, section.getInt("burn-trail.fire-ticks", 60));
        burnDamage = Math.max(0, section.getDouble("burn-trail.damage", 1.0));
        respectProtection = section.getBoolean("burn-trail.respect-protection", true);
        burnParticles = readParticles(section, "burn-trail.particles");
        burnSoundInterval = Math.max(1, section.getInt("burn-trail.sound-interval-ticks", 20));
        burnSounds = readSounds(section, "burn-trail.sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (launches.containsKey(player.getUniqueId())) {
            return false;
        }
        Launch launch = new Launch(player, player.getLocation());
        launches.put(player.getUniqueId(), launch);
        SoundEffect.playAll(prepareSounds, player.getLocation());
        launch.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(launch), 0L, 1L);
        return true;
    }

    private void tick(Launch launch) {
        Player player = launch.player;
        if (!player.isOnline() || player.isDead() || !isEnabled()) {
            stop(launch);
            return;
        }
        int age = launch.age++;
        if (!launch.launched) {
            if (age % prepareParticleInterval == 0) {
                ParticleEffect.playAll(prepareParticles, player.getLocation().add(0, 0.1, 0));
            }
            if (age > 0 && age % prepareSoundInterval == 0) {
                SoundEffect.playAll(prepareLoopSounds, player.getLocation());
            }
            if (age >= prepareTicks) {
                takeOff(launch);
            }
            return;
        }
        if (age - prepareTicks > trailTicks) {
            stop(launch);
            return;
        }
        ParticleEffect.playAll(trailParticles, player.getLocation());
    }

    private void takeOff(Launch launch) {
        launch.launched = true;
        Player player = launch.player;
        Location start = player.getLocation();
        Vector velocity = player.getVelocity();
        player.setVelocity(new Vector(velocity.getX() * 0.2, launchVelocity, velocity.getZ() * 0.2));
        player.setFallDistance(0);
        if (fallProtectionTicks > 0) {
            fallProtected.put(player.getUniqueId(), Bukkit.getCurrentTick() + fallProtectionTicks);
        }
        SoundEffect.playAll(launchSounds, start);
        if (burnEnabled) {
            startBurn(player, start);
        }
    }

    private void startBurn(Player owner, Location at) {
        Burn burn = new Burn(owner.getUniqueId(), at.clone(), Bukkit.getCurrentTick() + burnDuration);
        burns.add(burn);
        burn.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Player p = Bukkit.getPlayer(burn.owner);
            if (p == null || Bukkit.getCurrentTick() >= burn.endTick || !isEnabled() || !burn.center.isWorldLoaded()) {
                stopBurn(burn);
                return;
            }
            ParticleEffect.playAll(burnParticles, burn.center);
            if (burn.age % burnSoundInterval < burnInterval) {
                SoundEffect.playAll(burnSounds, burn.center);
            }
            burn.age += burnInterval;
            for (LivingEntity entity : burn.center.getNearbyLivingEntities(burnRadius, burnHeight, burnRadius)) {
                if (!Targets.isValid(p, entity) || (respectProtection && !Targets.canHarm(p, entity))) {
                    continue;
                }
                if (burnFireTicks > 0) {
                    entity.setFireTicks(Math.max(entity.getFireTicks(), burnFireTicks));
                }
                Targets.damage(p, entity, burnDamage);
            }
        }, 0L, burnInterval);
    }

    private void stopBurn(Burn burn) {
        if (burn.task != null) {
            burn.task.cancel();
        }
        burns.remove(burn);
    }

    private void stop(Launch launch) {
        if (launch.task != null) {
            launch.task.cancel();
        }
        launches.remove(launch.player.getUniqueId(), launch);
    }

    private void stop(UUID uuid) {
        Launch launch = launches.get(uuid);
        if (launch != null) {
            stop(launch);
        }
    }

    /** После взлёта — без урона от падения (один раз, в пределах fall-protection-ticks). */
    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Integer until = fallProtected.remove(player.getUniqueId());
        if (until != null && Bukkit.getCurrentTick() <= until) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
        fallProtected.remove(event.getPlayer().getUniqueId());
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
        for (Launch launch : List.copyOf(launches.values())) {
            stop(launch);
        }
        for (Burn burn : List.copyOf(burns)) {
            stopBurn(burn);
        }
        fallProtected.clear();
    }
}
