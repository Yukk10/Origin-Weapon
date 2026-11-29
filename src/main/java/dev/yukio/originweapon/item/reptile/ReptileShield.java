package dev.yukio.originweapon.item.reptile;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import dev.yukio.originweapon.util.MeleeHits;
import dev.yukio.originweapon.util.Targets;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Щит Ящера (ItemsAdder: reptile_shield).
 * <p>
 * Пока игрок блокирует этим щитом (зажат ПКМ): вокруг него зыбучие пески — кто в них,
 * получает периодический урон и замедление; сам игрок не отталкивается ничем (удары,
 * заряды ветра). Удар щитом (ЛКМ, с КД) — рывок к цели и второй, усиленный удар
 * с отталкиванием. Урон/эффекты — только при разрешённом PvP / уроне мобам.
 */
public final class ReptileShield extends AbstractOriginItem implements Listener {

    public static final String ID = "reptile_shield";
    private static final long POLL_PERIOD = 2L;

    private final NamespacedKey knockbackModifierKey;
    private final Set<UUID> blocking = new HashSet<>();
    private final Map<UUID, Dash> dashes = new HashMap<>();
    private @Nullable BukkitTask pollTask;
    private int pollAge;

    private final class Dash {
        final Player player;
        final LivingEntity target;
        int ticks;
        BukkitTask task;

        Dash(Player player, LivingEntity target) {
            this.player = player;
            this.target = target;
        }
    }

    // --- пески ---
    private boolean sandEnabled;
    private boolean knockbackImmunity;
    private double sandRadius;
    private double sandHeight;
    private int sandInterval;
    private double sandDamage;
    private boolean respectProtection;
    private List<PotionSpec> sandEffects = List.of();
    private int zoneParticleInterval;
    private List<ParticleEffect> zoneParticles = List.of();
    private int zoneSoundInterval;
    private List<SoundEffect> zoneSounds = List.of();
    private List<ParticleEffect> victimParticles = List.of();

    // --- рывок ---
    private boolean bashEnabled;
    private int bashCooldown;
    private boolean bashCooldownOnItem;
    private String bashCooldownMessage = "";
    private float bashMinCharge;
    private double dashSpeed;
    private int dashMaxTicks;
    private double hitDistance;
    private double bashDamage;
    private double bashKnockH;
    private double bashKnockV;
    private List<ParticleEffect> dashParticles = List.of();
    private List<SoundEffect> dashSounds = List.of();
    private List<ParticleEffect> bashParticles = List.of();
    private List<SoundEffect> bashSounds = List.of();

    public ReptileShield(OriginWeapon plugin) {
        super(plugin, ID);
        this.knockbackModifierKey = new NamespacedKey(plugin, "reptile_shield_knockback");
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        sandEnabled = section.getBoolean("quicksand.enabled", true);
        knockbackImmunity = section.getBoolean("quicksand.knockback-immunity", true);
        sandRadius = Math.max(0.5, section.getDouble("quicksand.radius", 3.5));
        sandHeight = Math.max(0.5, section.getDouble("quicksand.height", 2.0));
        sandInterval = Math.max(2, section.getInt("quicksand.damage-interval-ticks", 20));
        sandDamage = Math.max(0, section.getDouble("quicksand.damage", 1.0));
        respectProtection = section.getBoolean("quicksand.respect-protection", true);
        sandEffects = readEffects(section, "quicksand.effects");
        zoneParticleInterval = Math.max(2, section.getInt("quicksand.particle-interval-ticks", 4));
        zoneParticles = readParticles(section, "quicksand.zone-particles");
        zoneSoundInterval = Math.max(2, section.getInt("quicksand.sound-interval-ticks", 20));
        zoneSounds = readSounds(section, "quicksand.zone-sounds");
        victimParticles = readParticles(section, "quicksand.victim-particles");

        bashEnabled = section.getBoolean("bash.enabled", true);
        bashCooldown = Math.max(0, section.getInt("bash.cooldown-ticks", 160));
        bashCooldownOnItem = section.getBoolean("bash.cooldown-on-item", true);
        bashCooldownMessage = section.getString("bash.cooldown-message", "");
        bashMinCharge = (float) Math.clamp(section.getDouble("bash.min-attack-charge", 0.0), 0.0, 1.0);
        dashSpeed = Math.max(0.1, section.getDouble("bash.dash-speed", 1.2));
        dashMaxTicks = Math.max(1, section.getInt("bash.dash-max-ticks", 10));
        hitDistance = Math.max(0.5, section.getDouble("bash.hit-distance", 2.0));
        bashDamage = Math.max(0, section.getDouble("bash.damage", 4.0));
        bashKnockH = section.getDouble("bash.knockback.horizontal", 1.5);
        bashKnockV = section.getDouble("bash.knockback.vertical", 0.4);
        dashParticles = readParticles(section, "bash.dash-particles");
        dashSounds = readSounds(section, "bash.dash-sounds");
        bashParticles = readParticles(section, "bash.hit-particles");
        bashSounds = readSounds(section, "bash.hit-sounds");

        if (pollTask == null) {
            pollTask = Bukkit.getScheduler().runTaskTimer(plugin, this::poll, POLL_PERIOD, POLL_PERIOD);
        }
    }

    // ── блок щитом: зыбучие пески ────────────────────────────────────

    private boolean isShieldBlocking(Player player) {
        return isEnabled() && player.isBlocking() && hasPermission(player) && matches(player.getActiveItem());
    }

    private void poll() {
        pollAge += (int) POLL_PERIOD;
        for (UUID uuid : List.copyOf(blocking)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !isShieldBlocking(player)) {
                stopBlocking(uuid, player);
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.isBlocking()) {
                continue;
            }
            if (!blocking.contains(player.getUniqueId()) && isShieldBlocking(player)) {
                startBlocking(player);
            }
            if (blocking.contains(player.getUniqueId()) && sandEnabled) {
                tickSand(player);
            }
        }
    }

    private void startBlocking(Player player) {
        blocking.add(player.getUniqueId());
        if (knockbackImmunity) {
            addModifier(player, Attribute.KNOCKBACK_RESISTANCE);
            addModifier(player, Attribute.EXPLOSION_KNOCKBACK_RESISTANCE);
        }
    }

    private void stopBlocking(UUID uuid, @Nullable Player player) {
        blocking.remove(uuid);
        if (player != null) {
            removeModifier(player, Attribute.KNOCKBACK_RESISTANCE);
            removeModifier(player, Attribute.EXPLOSION_KNOCKBACK_RESISTANCE);
        }
    }

    private void addModifier(Player player, Attribute attribute) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null && instance.getModifier(knockbackModifierKey) == null) {
            instance.addTransientModifier(new AttributeModifier(knockbackModifierKey, 1.0,
                    AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
    }

    private void removeModifier(Player player, Attribute attribute) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null) {
            instance.removeModifier(knockbackModifierKey);
        }
    }

    private void tickSand(Player owner) {
        Location center = owner.getLocation();
        if (pollAge % zoneParticleInterval < POLL_PERIOD) {
            ParticleEffect.playAll(zoneParticles, center.clone().add(0, 0.1, 0));
        }
        if (pollAge % zoneSoundInterval < POLL_PERIOD) {
            SoundEffect.playAll(zoneSounds, center);
        }
        if (pollAge % sandInterval >= POLL_PERIOD) {
            return;
        }
        for (LivingEntity entity : center.getNearbyLivingEntities(sandRadius, sandHeight, sandRadius)) {
            if (!Targets.isValid(owner, entity) || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            Targets.damage(owner, entity, sandDamage);
            if (!entity.isDead()) {
                PotionSpec.applyAll(sandEffects, entity);
                ParticleEffect.playAll(victimParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            }
        }
    }

    /** Блокирующего щитом нельзя оттолкнуть. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (knockbackImmunity && blocking.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // ── удар щитом: рывок ────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBash(EntityDamageByEntityEvent event) {
        if (!isEnabled() || !bashEnabled) {
            return;
        }
        Player player = MeleeHits.meleeAttacker(event);
        if (player == null || !(event.getEntity() instanceof LivingEntity target)
                || !matches(player.getInventory().getItemInMainHand()) || !hasPermission(player)
                || !Targets.isValid(player, target) || dashes.containsKey(player.getUniqueId())) {
            return;
        }
        if (plugin.melee().charge(player) < bashMinCharge) {
            return;
        }
        int left = plugin.cooldowns().remaining(player, ID);
        if (left > 0) {
            if (!bashCooldownMessage.isEmpty()) {
                player.sendActionBar(MiniMessage.miniMessage().deserialize(bashCooldownMessage,
                        Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", left / 20.0))));
            }
            return;
        }
        plugin.cooldowns().start(player, ID, bashCooldown, bashCooldownOnItem,
                player.getInventory().getItem(EquipmentSlot.HAND));
        Dash dash = new Dash(player, target);
        dashes.put(player.getUniqueId(), dash);
        SoundEffect.playAll(dashSounds, player.getLocation());
        // рывок начинается со следующего тика — после ванильного отбрасывания цели
        dash.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickDash(dash), 1L, 1L);
    }

    private void tickDash(Dash dash) {
        Player player = dash.player;
        LivingEntity target = dash.target;
        if (!player.isOnline() || player.isDead() || !target.isValid() || target.isDead()
                || !target.getWorld().equals(player.getWorld())) {
            stopDash(dash);
            return;
        }
        Vector diff = target.getLocation().toVector().subtract(player.getLocation().toVector());
        double distance = diff.length();
        if (distance <= hitDistance) {
            secondHit(player, target, diff);
            stopDash(dash);
            return;
        }
        if (++dash.ticks > dashMaxTicks) {
            stopDash(dash);
            return;
        }
        player.setVelocity(diff.normalize().multiply(Math.min(dashSpeed, distance)).setY(0.1));
        player.setFallDistance(0);
        ParticleEffect.playAll(dashParticles, player.getLocation().add(0, 1, 0));
    }

    private void secondHit(Player player, LivingEntity target, Vector diff) {
        if (!Targets.isValid(player, target) || (respectProtection && !Targets.canHarm(player, target))) {
            return;
        }
        player.swingMainHand();
        player.setVelocity(new Vector());
        Targets.damage(player, target, bashDamage);
        Location at = target.getLocation().add(0, target.getHeight() / 2, 0);
        ParticleEffect.playAll(bashParticles, at);
        SoundEffect.playAll(bashSounds, at);
        if (!target.isDead()) {
            Vector dir = diff.clone().setY(0);
            if (dir.lengthSquared() < 1.0E-4) {
                dir = player.getLocation().getDirection().setY(0);
            }
            if (dir.lengthSquared() > 1.0E-4) {
                target.setVelocity(dir.normalize().multiply(bashKnockH).setY(bashKnockV));
            }
        }
    }

    private void stopDash(Dash dash) {
        if (dash.task != null) {
            dash.task.cancel();
        }
        dashes.remove(dash.player.getUniqueId(), dash);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (blocking.contains(uuid)) {
            stopBlocking(uuid, event.getPlayer());
        }
        Dash dash = dashes.get(uuid);
        if (dash != null) {
            stopDash(dash);
        }
    }

    @Override
    public void shutdown() {
        if (pollTask != null) {
            pollTask.cancel();
            pollTask = null;
        }
        for (UUID uuid : List.copyOf(blocking)) {
            stopBlocking(uuid, Bukkit.getPlayer(uuid));
        }
        for (Dash dash : List.copyOf(dashes.values())) {
            stopDash(dash);
        }
    }
}
