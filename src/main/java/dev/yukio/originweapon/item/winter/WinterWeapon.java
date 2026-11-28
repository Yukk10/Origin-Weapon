package dev.yukio.originweapon.item.winter;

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
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Посох зимы (ItemsAdder: winter_weapon).
 * <p>
 * ПКМ — над игроком собирается ледяное облако; после подготовки (каст) из него
 * летят ледяные осколки во всех существ в радиусе: замораживают экран (как рыхлый
 * снег) и накладывают замедление. Каст прерывается смертью, выходом, сменой мира.
 */
public final class WinterWeapon extends AbilityItem {

    public static final String ID = "winter_weapon";

    private static final class Shard {
        final LivingEntity target;
        final Vector position;
        int age;

        Shard(LivingEntity target, Vector position) {
            this.target = target;
            this.position = position;
        }
    }

    private final class Cast {
        final Player player;
        final List<Shard> shards = new ArrayList<>();
        int ticks;
        boolean thrown;
        BukkitTask task;

        Cast(Player player) {
            this.player = player;
        }
    }

    private final Map<UUID, Cast> casts = new HashMap<>();

    // --- настройки ---
    private int castTicks;
    private double cloudHeight;
    private int cloudInterval;
    private List<ParticleEffect> cloudParticles = List.of();
    private List<SoundEffect> castSounds = List.of();
    private List<PotionSpec> casterEffects = List.of();

    private double radius;
    private int maxTargets;
    private boolean lineOfSight;
    private boolean respectProtection;
    private double shardSpeed;
    private int shardMaxTicks;
    private List<ParticleEffect> shardParticles = List.of();
    private List<ParticleEffect> burstParticles = List.of();
    private List<SoundEffect> throwSounds = List.of();

    private double damage;
    private int freezeTicks;
    private int freezeLevel;
    private List<PotionSpec> hitEffects = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> hitSounds = List.of();

    public WinterWeapon(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        var log = plugin.getLogger();
        castTicks = Math.max(0, section.getInt("cast.duration-ticks", 40));
        cloudHeight = section.getDouble("cast.cloud-height", 3.0);
        cloudInterval = Math.max(1, section.getInt("cast.particle-interval-ticks", 2));
        ConfigurationSection cast = section.getConfigurationSection("cast");
        if (cast != null) {
            cloudParticles = ParticleEffect.parseList(cast, "cloud-particles", log);
            castSounds = SoundEffect.parseList(cast, "sounds", log);
            casterEffects = PotionSpec.parseList(cast, "caster-effects", log);
        }

        radius = Math.max(0.5, section.getDouble("throw.radius", 8));
        maxTargets = Math.max(0, section.getInt("throw.max-targets", 0));
        lineOfSight = section.getBoolean("throw.line-of-sight", true);
        respectProtection = section.getBoolean("throw.respect-protection", true);
        shardSpeed = Math.max(0.1, section.getDouble("throw.shard-speed", 1.0));
        shardMaxTicks = Math.max(1, section.getInt("throw.shard-max-ticks", 40));
        ConfigurationSection thr = section.getConfigurationSection("throw");
        if (thr != null) {
            shardParticles = ParticleEffect.parseList(thr, "shard-particles", log);
            burstParticles = ParticleEffect.parseList(thr, "burst-particles", log);
            throwSounds = SoundEffect.parseList(thr, "sounds", log);
        }

        damage = Math.max(0, section.getDouble("hit.damage", 0));
        freezeTicks = Math.max(0, section.getInt("hit.freeze-ticks", 80));
        freezeLevel = Math.max(1, section.getInt("hit.freeze-level", 139));
        ConfigurationSection hit = section.getConfigurationSection("hit");
        if (hit != null) {
            hitEffects = PotionSpec.parseList(hit, "effects", log);
            hitParticles = ParticleEffect.parseList(hit, "particles", log);
            hitSounds = SoundEffect.parseList(hit, "sounds", log);
        }
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (casts.containsKey(player.getUniqueId())) {
            return false;
        }
        Cast cast = new Cast(player);
        casts.put(player.getUniqueId(), cast);
        PotionSpec.applyAll(casterEffects, player);
        SoundEffect.playAll(castSounds, player.getLocation());
        cast.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(cast), 0L, 1L);
        return true;
    }

    private Location cloudCenter(Player player) {
        return player.getLocation().add(0, player.getHeight() + cloudHeight - 1.0, 0);
    }

    private void tick(Cast cast) {
        Player player = cast.player;
        if (!player.isOnline() || player.isDead() || !isEnabled()) {
            stop(cast);
            return;
        }
        if (!cast.thrown) {
            if (cast.ticks % cloudInterval == 0) {
                ParticleEffect.playAll(cloudParticles, cloudCenter(player));
            }
            if (cast.ticks >= castTicks) {
                throwShards(cast);
            }
            cast.ticks++;
            return;
        }
        moveShards(cast);
        if (cast.shards.isEmpty()) {
            stop(cast);
        }
    }

    private void throwShards(Cast cast) {
        cast.thrown = true;
        Player player = cast.player;
        Location from = cloudCenter(player);
        ParticleEffect.playAll(burstParticles, from);
        SoundEffect.playAll(throwSounds, from);

        List<LivingEntity> targets = new ArrayList<>();
        for (LivingEntity entity : player.getLocation().getNearbyLivingEntities(radius)) {
            if (!Targets.isValid(player, entity)) {
                continue;
            }
            if (lineOfSight && !player.hasLineOfSight(entity)) {
                continue;
            }
            targets.add(entity);
        }
        Location origin = player.getLocation();
        targets.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(origin)));
        if (maxTargets > 0 && targets.size() > maxTargets) {
            targets = targets.subList(0, maxTargets);
        }
        for (LivingEntity target : targets) {
            cast.shards.add(new Shard(target, from.toVector()));
        }
    }

    private void moveShards(Cast cast) {
        Player player = cast.player;
        var world = player.getWorld();
        var it = cast.shards.iterator();
        while (it.hasNext()) {
            Shard shard = it.next();
            LivingEntity target = shard.target;
            if (!target.isValid() || target.isDead() || !target.getWorld().equals(world) || ++shard.age > shardMaxTicks) {
                it.remove();
                continue;
            }
            Vector aim = target.getLocation().add(0, target.getHeight() * 0.6, 0).toVector();
            Vector step = aim.clone().subtract(shard.position);
            double distance = step.length();
            if (distance <= shardSpeed) {
                hit(player, target);
                it.remove();
                continue;
            }
            shard.position.add(step.multiply(shardSpeed / distance));
            ParticleEffect.playAll(shardParticles, shard.position.toLocation(world));
        }
    }

    private void hit(Player player, LivingEntity target) {
        if (!Targets.isValid(player, target)) {
            return;
        }
        if (respectProtection && !Targets.canHarm(player, target)) {
            return;
        }
        Targets.damage(player, target, damage);
        if (target.isDead()) {
            return;
        }
        plugin.freeze().freeze(target, freezeTicks, freezeLevel);
        PotionSpec.applyAll(hitEffects, target);
        Location at = target.getLocation().add(0, target.getHeight() / 2, 0);
        ParticleEffect.playAll(hitParticles, at);
        SoundEffect.playAll(hitSounds, at);
    }

    private void stop(Cast cast) {
        if (cast.task != null) {
            cast.task.cancel();
        }
        casts.remove(cast.player.getUniqueId(), cast);
    }

    private void stop(UUID uuid) {
        Cast cast = casts.get(uuid);
        if (cast != null) {
            stop(cast);
        }
    }

    @Override
    public void shutdown() {
        for (Cast cast : List.copyOf(casts.values())) {
            stop(cast);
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
