package dev.yukio.originweapon.item.elf;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Лук Эльфа (ItemsAdder: sabrewing_bow) — колчан, работает, пока лежит в инвентаре.
 * <p>
 * При выстреле из лука/арбалета с шансом стрела становится особой (огненная, ледяная
 * или ветряная — у каждой свой шанс), после чего колчан уходит в КД.
 * Эффекты при попадании накладываются только если урон по цели разрешён (PvP/регионы):
 * они срабатывают из события урона стрелы, которое плагины защиты отменяют.
 */
public final class ElfQuiver extends AbstractOriginItem implements Listener {

    public static final String ID = "sabrewing_bow";

    private enum Type { FIRE, ICE, WIND }

    private record ArrowType(Type type, String key, double chance, double extraDamage, int fireTicks,
                             int freezeTicks, int freezeLevel, double knockH, double knockV, double radius,
                             List<PotionSpec> effects, List<ParticleEffect> trail, List<SoundEffect> shootSounds,
                             List<ParticleEffect> hitParticles, List<SoundEffect> hitSounds) {
    }

    private final NamespacedKey arrowKey;
    private final Map<UUID, BukkitTask> trails = new HashMap<>();

    private int cooldownTicks;
    private boolean cooldownOnItem;
    private String cooldownMessage = "";
    private int trailInterval;
    private List<ArrowType> types = List.of();

    public ElfQuiver(OriginWeapon plugin) {
        super(plugin, ID);
        this.arrowKey = new NamespacedKey(plugin, "elf_arrow");
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        cooldownTicks = Math.max(0, section.getInt("cooldown-ticks", 200));
        cooldownOnItem = section.getBoolean("cooldown-on-item", true);
        cooldownMessage = section.getString("cooldown-message", "");
        trailInterval = Math.max(1, section.getInt("trail-interval-ticks", 1));
        List<ArrowType> list = new ArrayList<>();
        for (Type type : Type.values()) {
            String key = type.name().toLowerCase(Locale.ROOT);
            String p = "arrows." + key + ".";
            if (!section.getBoolean(p + "enabled", true)) {
                continue;
            }
            list.add(new ArrowType(type, key,
                    Math.clamp(section.getDouble(p + "chance", 0.1), 0.0, 1.0),
                    Math.max(0, section.getDouble(p + "extra-damage", 0)),
                    Math.max(0, section.getInt(p + "fire-ticks", 0)),
                    Math.max(0, section.getInt(p + "freeze-ticks", 0)),
                    Math.max(1, section.getInt(p + "freeze-level", 139)),
                    section.getDouble(p + "knockback.horizontal", 0),
                    section.getDouble(p + "knockback.vertical", 0),
                    Math.max(0, section.getDouble(p + "radius", 0)),
                    readEffects(section, p + "effects"),
                    readParticles(section, p + "trail-particles"),
                    readSounds(section, p + "shoot-sounds"),
                    readParticles(section, p + "hit-particles"),
                    readSounds(section, p + "hit-sounds")));
        }
        types = List.copyOf(list);
    }

    /** Живой стак колчана в инвентаре игрока (или null). */
    private @Nullable ItemStack findQuiver(Player player) {
        PlayerInventory inv = player.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack stack = inv.getItem(slot);
            if (stack != null && matches(stack)) {
                return stack;
            }
        }
        return null;
    }

    private @Nullable ArrowType roll() {
        double r = ThreadLocalRandom.current().nextDouble();
        double sum = 0;
        for (ArrowType type : types) {
            sum += type.chance();
            if (r < sum) {
                return type;
            }
        }
        return null;
    }

    private @Nullable ArrowType typeOf(AbstractArrow arrow) {
        String key = arrow.getPersistentDataContainer().get(arrowKey, PersistentDataType.STRING);
        if (key == null) {
            return null;
        }
        for (ArrowType type : types) {
            if (type.key().equals(key)) {
                return type;
            }
        }
        return null;
    }

    // ── выстрел ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (!isEnabled() || types.isEmpty() || !(event.getEntity() instanceof Player player)
                || !(event.getProjectile() instanceof AbstractArrow arrow) || !hasPermission(player)) {
            return;
        }
        ItemStack quiver = findQuiver(player);
        if (quiver == null) {
            return;
        }
        int left = plugin.cooldowns().remaining(player, ID);
        if (left > 0) {
            return; // колчан перезаряжается — обычная стрела
        }
        ArrowType type = roll();
        if (type == null) {
            return;
        }
        if (!cooldownMessage.isEmpty() && cooldownTicks > 0) {
            player.sendActionBar(MiniMessage.miniMessage().deserialize(cooldownMessage,
                    Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", cooldownTicks / 20.0))));
        }
        plugin.cooldowns().start(player, ID, cooldownTicks, cooldownOnItem, quiver);
        arrow.getPersistentDataContainer().set(arrowKey, PersistentDataType.STRING, type.key());
        if (type.type() == Type.FIRE) {
            arrow.setFireTicks(Math.max(arrow.getFireTicks(), 2000)); // огненная на вид
        }
        SoundEffect.playAll(type.shootSounds(), player.getLocation());
        startTrail(arrow, type);
    }

    private void startTrail(AbstractArrow arrow, ArrowType type) {
        if (type.trail().isEmpty()) {
            return;
        }
        final int[] age = {0};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!arrow.isValid() || arrow.isInBlock() || age[0]++ > 200) {
                stopTrail(arrow.getUniqueId());
                return;
            }
            ParticleEffect.playAll(type.trail(), arrow.getLocation());
        }, 1L, trailInterval);
        trails.put(arrow.getUniqueId(), task);
    }

    private void stopTrail(UUID arrow) {
        BukkitTask task = trails.remove(arrow);
        if (task != null) {
            task.cancel();
        }
    }

    // ── попадание ────────────────────────────────────────────────────

    /** Попадание в блок: только эффекты частиц (и ветер вокруг, если задан радиус). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onArrowHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof AbstractArrow arrow)) {
            return;
        }
        ArrowType type = typeOf(arrow);
        if (type == null) {
            return;
        }
        stopTrail(arrow.getUniqueId());
        if (event.getHitEntity() != null) {
            return; // по существу — в onArrowDamage
        }
        Location at = arrow.getLocation();
        ParticleEffect.playAll(type.hitParticles(), at);
        SoundEffect.playAll(type.hitSounds(), at);
        arrow.getPersistentDataContainer().remove(arrowKey);
        if (type.radius() > 0 && arrow.getShooter() instanceof Player shooter) {
            splash(shooter, type, at, null);
        }
    }

    /** Попадание в существо: доп. урон и эффекты — только если урон разрешён (событие не отменено). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArrowDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof AbstractArrow arrow) || !(event.getEntity() instanceof LivingEntity target)) {
            return;
        }
        ArrowType type = typeOf(arrow);
        if (type == null || !isEnabled() || !(arrow.getShooter() instanceof Player shooter)) {
            return;
        }
        arrow.getPersistentDataContainer().remove(arrowKey);
        event.setDamage(event.getDamage() + type.extraDamage());
        Bukkit.getScheduler().runTask(plugin, () -> applyEffects(shooter, type, target, arrow.getLocation()));
        if (type.radius() > 0) {
            Location at = target.getLocation();
            Bukkit.getScheduler().runTask(plugin, () -> splash(shooter, type, at, target));
        }
    }

    private void splash(Player shooter, ArrowType type, Location at, @Nullable LivingEntity except) {
        if (!shooter.isOnline()) {
            return;
        }
        for (LivingEntity entity : at.getNearbyLivingEntities(type.radius())) {
            if (entity == except || !Targets.isValid(shooter, entity) || !Targets.canHarm(shooter, entity)) {
                continue;
            }
            applyEffects(shooter, type, entity, at);
        }
    }

    private void applyEffects(Player shooter, ArrowType type, LivingEntity target, Location from) {
        if (!target.isValid() || target.isDead()) {
            return;
        }
        switch (type.type()) {
            case FIRE -> target.setFireTicks(Math.max(target.getFireTicks(), type.fireTicks()));
            case ICE -> plugin.freeze().freeze(target, type.freezeTicks(), type.freezeLevel());
            case WIND -> {
                Vector dir = target.getLocation().toVector().subtract(from.toVector()).setY(0);
                if (dir.lengthSquared() < 1.0E-4) {
                    dir = target.getLocation().toVector().subtract(shooter.getLocation().toVector()).setY(0);
                }
                Vector velocity = dir.lengthSquared() > 1.0E-4 ? dir.normalize().multiply(type.knockH()) : new Vector();
                target.setVelocity(velocity.setY(type.knockV()));
            }
        }
        PotionSpec.applyAll(type.effects(), target);
        Location at = target.getLocation().add(0, target.getHeight() / 2, 0);
        ParticleEffect.playAll(type.hitParticles(), at);
        SoundEffect.playAll(type.hitSounds(), at);
    }

    @Override
    public void shutdown() {
        trails.values().forEach(BukkitTask::cancel);
        trails.clear();
    }
}
