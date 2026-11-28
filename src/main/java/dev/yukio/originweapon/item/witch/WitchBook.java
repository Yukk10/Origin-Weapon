package dev.yukio.originweapon.item.witch;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.hook.CosmeticsHook;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Bat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Книга Ведьмы (ItemsAdder: witch_book).
 * <p>
 * ПКМ — игрок на время превращается в летучую мышь: сам игрок скрывается от
 * остальных, на его месте летает мышь, игроку выдаётся полёт. На месте
 * превращения остаётся ядовитый дым: кто в него зайдёт, получает тьму и тошноту.
 * <p>
 * Превращение гарантированно снимается: по таймеру, при выходе с сервера, смерти,
 * смене мира или режима игры, выключении плагина. Состояние полёта до превращения
 * хранится в PDC игрока — даже после краша сервера оно восстановится при входе.
 */
public final class WitchBook extends AbilityItem {

    public static final String ID = "witch_book";

    private final class Transform {
        final Player player;
        final Bat bat;
        final boolean prevGravity;
        final boolean prevInvisible;
        final int endTick;
        final Vector velocity = new Vector();
        boolean antiKick;
        String strippedCosmetics = "";
        BukkitTask task;

        Transform(Player player, Bat bat, boolean prevGravity, boolean prevInvisible, int endTick) {
            this.player = player;
            this.bat = bat;
            this.prevGravity = prevGravity;
            this.prevInvisible = prevInvisible;
            this.endTick = endTick;
        }
    }

    /** Пустая экипировка — её «видит» на себе превращённый игрок. */
    private static final Map<EquipmentSlot, ItemStack> EMPTY_EQUIPMENT = Map.of(
            EquipmentSlot.HAND, ItemStack.empty(),
            EquipmentSlot.OFF_HAND, ItemStack.empty(),
            EquipmentSlot.HEAD, ItemStack.empty(),
            EquipmentSlot.CHEST, ItemStack.empty(),
            EquipmentSlot.LEGS, ItemStack.empty(),
            EquipmentSlot.FEET, ItemStack.empty());
    /** Формат состояния в PDC игрока (для восстановления после краша). */
    private static final String STATE_V2 = "v2";

    private final class ToxicCloud {
        final UUID owner;
        final Location center;
        final int endTick;
        BukkitTask task;

        ToxicCloud(UUID owner, Location center, int endTick) {
            this.owner = owner;
            this.center = center;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey stateKey;
    private final NamespacedKey cosmeticsKey;
    private final NamespacedKey batKey;
    private final Map<UUID, Transform> transforms = new HashMap<>();
    private final Map<UUID, Integer> fallProtectedUntil = new HashMap<>();
    private final List<ToxicCloud> clouds = new ArrayList<>();

    // --- настройки ---
    private int durationTicks;
    private double flySpeed;
    private double sprintMultiplier;
    private double acceleration;
    private boolean pitchFlight;
    private boolean antiKickLevitation;
    private boolean hidePlayer;
    private boolean hideFromSelf;
    private boolean hideCosmetics;
    private boolean showBatToSelf;
    private boolean silentBat;
    private double batYOffset;
    private boolean redirectBatDamage;
    private boolean blockActions;
    private int fallProtectionTicks;
    private String actionbar = "";
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private List<ParticleEffect> trailParticles = List.of();
    private int trailInterval;
    private List<ParticleEffect> endParticles = List.of();
    private List<SoundEffect> endSounds = List.of();

    private boolean cloudEnabled;
    private int cloudDuration;
    private double cloudRadius;
    private double cloudHeight;
    private int cloudInterval;
    private boolean cloudAffectOwner;
    private boolean cloudRespectProtection;
    private List<PotionSpec> cloudEffects = List.of();
    private List<ParticleEffect> cloudParticles = List.of();
    private List<SoundEffect> cloudSounds = List.of();

    public WitchBook(OriginWeapon plugin) {
        super(plugin, ID);
        this.stateKey = new NamespacedKey(plugin, "witch_bat_state");
        this.cosmeticsKey = new NamespacedKey(plugin, "witch_bat_cosmetics");
        this.batKey = new NamespacedKey(plugin, "witch_bat");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        var log = plugin.getLogger();
        ConfigurationSection t = section.getConfigurationSection("transform");
        durationTicks = Math.max(1, section.getInt("transform.duration-ticks", 300));
        flySpeed = Math.clamp(section.getDouble("transform.flight.speed", 0.45), 0.0, 3.0);
        sprintMultiplier = Math.max(0, section.getDouble("transform.flight.sprint-multiplier", 1.6));
        acceleration = Math.clamp(section.getDouble("transform.flight.acceleration", 0.35), 0.01, 1.0);
        pitchFlight = section.getBoolean("transform.flight.follow-look-pitch", true);
        antiKickLevitation = section.getBoolean("transform.flight.anti-kick-levitation", true);
        hidePlayer = section.getBoolean("transform.hide-player", true);
        hideFromSelf = section.getBoolean("transform.hide-from-self", true);
        hideCosmetics = section.getBoolean("transform.hide-cosmetics", true);
        showBatToSelf = section.getBoolean("transform.show-bat-to-self", false);
        silentBat = section.getBoolean("transform.silent-bat", false);
        batYOffset = section.getDouble("transform.bat-y-offset", 0.6);
        redirectBatDamage = section.getBoolean("transform.redirect-bat-damage", true);
        blockActions = section.getBoolean("transform.block-actions", true);
        fallProtectionTicks = Math.max(0, section.getInt("transform.fall-protection-ticks", 200));
        actionbar = section.getString("transform.actionbar", "");
        trailInterval = Math.max(1, section.getInt("transform.trail-interval-ticks", 4));
        if (t != null) {
            startParticles = ParticleEffect.parseList(t, "start-particles", log);
            startSounds = SoundEffect.parseList(t, "start-sounds", log);
            trailParticles = ParticleEffect.parseList(t, "trail-particles", log);
            endParticles = ParticleEffect.parseList(t, "end-particles", log);
            endSounds = SoundEffect.parseList(t, "end-sounds", log);
        }

        ConfigurationSection c = section.getConfigurationSection("toxic-cloud");
        cloudEnabled = section.getBoolean("toxic-cloud.enabled", true);
        cloudDuration = Math.max(1, section.getInt("toxic-cloud.duration-ticks", 100));
        cloudRadius = Math.max(0.5, section.getDouble("toxic-cloud.radius", 2.5));
        cloudHeight = Math.max(0.5, section.getDouble("toxic-cloud.height", 1.5));
        cloudInterval = Math.max(1, section.getInt("toxic-cloud.check-interval-ticks", 10));
        cloudAffectOwner = section.getBoolean("toxic-cloud.affect-owner", false);
        cloudRespectProtection = section.getBoolean("toxic-cloud.respect-protection", true);
        if (c != null) {
            cloudEffects = PotionSpec.parseList(c, "effects", log);
            cloudParticles = ParticleEffect.parseList(c, "particles", log);
            cloudSounds = SoundEffect.parseList(c, "sounds", log);
        }
    }

    // ── способность ──────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (transforms.containsKey(player.getUniqueId()) || player.isInsideVehicle()) {
            return false;
        }
        Location origin = player.getLocation();

        // сохранить состояние до превращения (в т.ч. на случай краша)
        boolean prevGravity = player.hasGravity();
        boolean prevInvisible = player.isInvisible();
        player.getPersistentDataContainer().set(stateKey, PersistentDataType.STRING,
                STATE_V2 + ";" + prevGravity + ";" + prevInvisible);

        Bat bat = origin.getWorld().spawn(origin.clone().add(0, batYOffset, 0), Bat.class, b -> {
            b.setAwake(true);
            b.setAI(false);
            b.setGravity(false);
            b.setSilent(silentBat);
            b.setPersistent(false);
            b.setCollidable(false);
            b.getPersistentDataContainer().set(batKey, PersistentDataType.STRING, player.getUniqueId().toString());
        });

        // свой полёт: без гравитации, скорость задаёт плагин по клавишам игрока.
        // allowFlight/flying не трогаем — так не конфликтуем с плагинами, управляющими полётом
        player.setGravity(false);
        player.setFallDistance(0);
        if (!showBatToSelf) {
            player.hideEntity(plugin, bat);
        }
        if (hidePlayer) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other != player) {
                    other.hideEntity(plugin, player);
                }
            }
        }
        if (hideFromSelf) {
            player.setInvisible(true);
            player.sendEquipmentChange(player, EMPTY_EQUIPMENT);
        }
        String strippedCosmetics = "";
        if (hideCosmetics) {
            strippedCosmetics = CosmeticsHook.strip(player);
            if (!strippedCosmetics.isEmpty()) {
                // на случай краша — вернуть косметику при следующем входе
                player.getPersistentDataContainer().set(cosmeticsKey, PersistentDataType.STRING, strippedCosmetics);
            }
        }

        Transform transform = new Transform(player, bat, prevGravity, prevInvisible,
                Bukkit.getCurrentTick() + durationTicks);
        transform.strippedCosmetics = strippedCosmetics;
        // без allow-flight в server.properties сервер кикает «за полёт»; левитация это отключает
        transform.antiKick = antiKickLevitation && !Bukkit.getAllowFlight();
        transforms.put(player.getUniqueId(), transform);
        transform.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(transform), 1L, 1L);

        ParticleEffect.playAll(startParticles, origin.clone().add(0, 1, 0));
        SoundEffect.playAll(startSounds, origin);
        if (cloudEnabled) {
            spawnCloud(player, origin);
        }
        return true;
    }

    private void tick(Transform t) {
        Player player = t.player;
        int now = Bukkit.getCurrentTick();
        if (!player.isOnline() || player.isDead() || !t.bat.isValid() || now >= t.endTick || !isEnabled()) {
            end(t, true);
            return;
        }
        Location loc = player.getLocation();
        if (!t.bat.getWorld().equals(loc.getWorld())) {
            end(t, true);
            return;
        }
        t.bat.teleport(loc.clone().add(0, batYOffset, 0));
        fly(t, loc);
        player.setFallDistance(0);
        int left = t.endTick - now;
        if (hideFromSelf) {
            if (!player.isInvisible()) {
                player.setInvisible(true); // ванилла сбрасывает флаг при смене эффектов
            }
            player.sendEquipmentChange(player, EMPTY_EQUIPMENT);
        }
        if (t.antiKick && left % 20 == 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 40, 0, true, false, false));
        }
        if (left % trailInterval == 0) {
            ParticleEffect.playAll(trailParticles, t.bat.getLocation());
        }
        if (!actionbar.isEmpty() && left % 10 == 0) {
            player.sendActionBar(MiniMessage.miniMessage().deserialize(actionbar,
                    Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", left / 20.0))));
        }
    }

    /**
     * Полёт как у мыши: W/S — вперёд/назад по взгляду, A/D — вбок, прыжок — вверх,
     * присед — вниз, бег — быстрее. Без нажатых клавиш игрок зависает в воздухе.
     */
    private void fly(Transform t, Location loc) {
        Player player = t.player;
        Input input = player.getCurrentInput();
        double yaw = Math.toRadians(loc.getYaw());
        Vector forward = pitchFlight ? loc.getDirection() : new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector dir = new Vector();
        if (input.isForward()) {
            dir.add(forward);
        }
        if (input.isBackward()) {
            dir.subtract(forward);
        }
        if (input.isRight()) {
            dir.add(right);
        }
        if (input.isLeft()) {
            dir.subtract(right);
        }
        if (input.isJump()) {
            dir.setY(dir.getY() + 1);
        }
        if (input.isSneak()) {
            dir.setY(dir.getY() - 1);
        }
        Vector target = new Vector();
        if (dir.lengthSquared() > 1.0E-6) {
            target = dir.normalize().multiply(flySpeed * (input.isSprint() ? sprintMultiplier : 1.0));
        }
        t.velocity.add(target.subtract(t.velocity).multiply(acceleration));
        if (t.velocity.lengthSquared() < 1.0E-5) {
            t.velocity.zero();
        }
        player.setVelocity(t.velocity);
    }

    /** Снять превращение. */
    private void end(Transform t, boolean effects) {
        if (t.task != null) {
            t.task.cancel();
        }
        transforms.remove(t.player.getUniqueId(), t);
        Player player = t.player;
        Location at = t.bat.isValid() ? t.bat.getLocation() : player.getLocation();
        if (t.bat.isValid()) {
            t.bat.remove();
        }
        player.setGravity(t.prevGravity);
        player.setInvisible(t.prevInvisible);
        if (t.antiKick) {
            player.removePotionEffect(PotionEffectType.LEVITATION);
        }
        player.setVelocity(new Vector());
        player.getPersistentDataContainer().remove(stateKey);
        for (Player other : Bukkit.getOnlinePlayers()) {
            other.showEntity(plugin, player);
        }
        if (hideFromSelf && player.isOnline()) {
            player.updateInventory(); // вернуть игроку настоящие вещи на экране
        }
        if (hideCosmetics) {
            CosmeticsHook.restore(player, t.strippedCosmetics);
            player.getPersistentDataContainer().remove(cosmeticsKey);
        }
        player.setFallDistance(0);
        if (fallProtectionTicks > 0) {
            fallProtectedUntil.put(player.getUniqueId(), Bukkit.getCurrentTick() + fallProtectionTicks);
        }
        if (effects && player.isOnline()) {
            ParticleEffect.playAll(endParticles, at);
            SoundEffect.playAll(endSounds, at);
        }
    }

    private void end(UUID uuid) {
        Transform t = transforms.get(uuid);
        if (t != null) {
            end(t, false);
        }
    }

    private static void restoreFlight(Player player, boolean allow, boolean flying, float speed) {
        player.setFlySpeed(speed);
        player.setAllowFlight(allow);
        player.setFlying(allow && flying);
    }

    // ── ядовитый дым ─────────────────────────────────────────────────

    private void spawnCloud(Player owner, Location origin) {
        ToxicCloud cloud = new ToxicCloud(owner.getUniqueId(), origin.clone(), Bukkit.getCurrentTick() + cloudDuration);
        clouds.add(cloud);
        SoundEffect.playAll(cloudSounds, origin);
        cloud.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickCloud(cloud), 0L, cloudInterval);
    }

    private void tickCloud(ToxicCloud cloud) {
        Player owner = Bukkit.getPlayer(cloud.owner);
        if (owner == null || Bukkit.getCurrentTick() >= cloud.endTick || !isEnabled()
                || !cloud.center.isWorldLoaded()) {
            stopCloud(cloud);
            return;
        }
        ParticleEffect.playAll(cloudParticles, cloud.center.clone().add(0, 0.3, 0));
        for (LivingEntity entity : cloud.center.getNearbyLivingEntities(cloudRadius, cloudHeight, cloudRadius)) {
            if (entity == owner) {
                if (cloudAffectOwner) {
                    PotionSpec.applyAll(cloudEffects, entity);
                }
                continue;
            }
            if (!Targets.isValid(owner, entity)) {
                continue;
            }
            if (cloudRespectProtection && !Targets.canHarm(owner, entity)) {
                continue;
            }
            PotionSpec.applyAll(cloudEffects, entity);
        }
    }

    private void stopCloud(ToxicCloud cloud) {
        if (cloud.task != null) {
            cloud.task.cancel();
        }
        clouds.remove(cloud);
    }

    @Override
    public void shutdown() {
        for (Transform t : List.copyOf(transforms.values())) {
            end(t, false);
        }
        for (ToxicCloud cloud : List.copyOf(clouds)) {
            stopCloud(cloud);
        }
        fallProtectedUntil.clear();
    }

    // ── события ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        end(event.getPlayer().getUniqueId());
        fallProtectedUntil.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // восстановление после краша / незавершённого превращения
        String state = player.getPersistentDataContainer().get(stateKey, PersistentDataType.STRING);
        if (state != null && !transforms.containsKey(player.getUniqueId())) {
            String[] parts = state.split(";");
            try {
                if (parts.length == 3 && STATE_V2.equals(parts[0])) {
                    player.setGravity(Boolean.parseBoolean(parts[1]));
                    player.setInvisible(Boolean.parseBoolean(parts[2]));
                } else {
                    // формат 0.3.0: allowFlight;flying;flySpeed
                    restoreFlight(player, Boolean.parseBoolean(parts[0]), Boolean.parseBoolean(parts[1]),
                            Float.parseFloat(parts[2]));
                }
            } catch (RuntimeException e) {
                player.setGravity(true);
                player.setInvisible(false);
            }
            player.getPersistentDataContainer().remove(stateKey);
            plugin.getLogger().info(ID + ": " + player.getName() + " — восстановлен после незавершённого превращения.");
        }
        // вернуть косметику, снятую перед крашем (HMC загружает игрока не сразу — ждём)
        String cosmetics = player.getPersistentDataContainer().get(cosmeticsKey, PersistentDataType.STRING);
        if (cosmetics != null && !transforms.containsKey(player.getUniqueId())) {
            restoreCosmeticsLater(player, cosmetics, 10);
        }
        // скрыть от вошедшего тех, кто сейчас в облике мыши
        if (hidePlayer) {
            for (Transform t : transforms.values()) {
                player.hideEntity(plugin, t.player);
            }
        }
    }

    private void restoreCosmeticsLater(Player player, String cosmetics, int attemptsLeft) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || transforms.containsKey(player.getUniqueId())) {
                return;
            }
            if (!CosmeticsHook.isAvailable()) {
                player.getPersistentDataContainer().remove(cosmeticsKey);
                return;
            }
            if (!CosmeticsHook.isUserLoaded(player)) {
                if (attemptsLeft > 1) {
                    restoreCosmeticsLater(player, cosmetics, attemptsLeft - 1);
                }
                return;
            }
            CosmeticsHook.restore(player, cosmetics);
            player.getPersistentDataContainer().remove(cosmeticsKey);
            plugin.getLogger().info(ID + ": " + player.getName() + " — косметика возвращена после незавершённого превращения.");
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        end(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        end(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Transform t = transforms.get(event.getPlayer().getUniqueId());
        if (t != null) {
            // смена режима сама меняет полёт — снимаем превращение на следующем тике
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (transforms.get(t.player.getUniqueId()) == t) {
                    end(t, true);
                }
            });
        }
    }

    /** В облике мыши полётом управляет плагин — ванильный полёт (двойной прыжок) не включаем. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToggleFlight(PlayerToggleFlightEvent event) {
        if (event.isFlying() && transforms.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player player)) {
            return;
        }
        if (transforms.containsKey(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        Integer until = fallProtectedUntil.remove(player.getUniqueId());
        if (until != null && Bukkit.getCurrentTick() <= until) {
            event.setCancelled(true);
        }
    }

    /** Мышь не умирает; урон по ней (от существ) переходит на игрока. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBatDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Bat bat) || !bat.getPersistentDataContainer().has(batKey)) {
            return;
        }
        event.setCancelled(true);
        if (!redirectBatDamage || !(event instanceof EntityDamageByEntityEvent byEntity)) {
            return;
        }
        String owner = bat.getPersistentDataContainer().get(batKey, PersistentDataType.STRING);
        Transform t = owner == null ? null : transforms.get(UUID.fromString(owner));
        if (t != null && attacker(byEntity.getDamager()) != t.player) {
            t.player.damage(event.getDamage(), event.getDamageSource());
        }
    }

    /** В облике мыши нельзя атаковать и взаимодействовать с миром. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTransformedAttack(EntityDamageByEntityEvent event) {
        if (blockActions && !Targets.isProbing()
                && attacker(event.getDamager()) instanceof Player p && transforms.containsKey(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onTransformedInteract(PlayerInteractEvent event) {
        if (blockActions && transforms.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTransformedInteractEntity(PlayerInteractEntityEvent event) {
        if (blockActions && transforms.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTransformedBreak(BlockBreakEvent event) {
        if (blockActions && transforms.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTransformedPlace(BlockPlaceEvent event) {
        if (blockActions && transforms.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    private static @Nullable Entity attacker(Entity damager) {
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            return shooter;
        }
        return damager;
    }
}
