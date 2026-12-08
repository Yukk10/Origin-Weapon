package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.hook.ItemsAdderHook;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Displays;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Арбузная пушка (ItemsAdder: melon_gun).
 * <p>
 * ПКМ — выстрел по взгляду. Заряды, как стрелы в ванилле: берётся первый найденный
 * (вторая рука → основная → хотбар слева направо → остальной инвентарь):
 * <ul>
 *   <li>ломтик арбуза — снаряд-ломтик, урон по цели;</li>
 *   <li>блок арбуза — летит арбуз и взрывается по области (урон всем вокруг).</li>
 * </ul>
 * Без заряда — дым и звук поломки, КД не тратится. Снаряд летит по дуге и пропадает,
 * если улетел слишком далеко. Урон — с учётом защиты регионов; блоки не ломаются.
 */
public final class MelonGun extends AbilityItem {

    public static final String ID = "melon_gun";

    /** Тип заряда. */
    private record Ammo(String key, Material item, int perShot, Material projectileItem, float displayScale,
                        double speed, int maxFlightTicks, double damage, double explosionRadius,
                        double explosionDamage, List<ParticleEffect> trail, List<SoundEffect> shootSounds,
                        List<ParticleEffect> hitParticles, List<SoundEffect> hitSounds) {
    }

    private record Flight(BukkitTask task, @Nullable ItemDisplay display) {
    }

    private final NamespacedKey shotKey;
    private final NamespacedKey displayKey;
    private final Map<UUID, Flight> flights = new HashMap<>();

    private List<Ammo> ammoTypes = List.of();
    private boolean respectProtection;
    private List<ParticleEffect> noAmmoParticles = List.of();
    private List<SoundEffect> noAmmoSounds = List.of();

    public MelonGun(OriginWeapon plugin) {
        super(plugin, ID);
        this.shotKey = new NamespacedKey(plugin, "melon_shot");
        this.displayKey = new NamespacedKey(plugin, "melon_shot_display");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        List<Ammo> types = new ArrayList<>();
        // ломтик — исходные секции ammo / shot
        types.add(new Ammo("slice",
                material(section.getString("ammo.item"), Material.MELON_SLICE),
                Math.max(0, section.getInt("ammo.per-shot", 1)),
                material(section.getString("shot.item"), Material.MELON_SLICE),
                0f,
                Math.max(0.1, section.getDouble("shot.speed", 2.0)),
                Math.max(5, section.getInt("shot.max-flight-ticks", 40)),
                Math.max(0, section.getDouble("shot.damage", 4.0)),
                0, 0,
                readParticles(section, "shot.trail-particles"),
                readSounds(section, "shot.sounds"),
                readParticles(section, "shot.hit-particles"),
                readSounds(section, "shot.hit-sounds")));
        // блок арбуза — взрыв по области
        if (section.getBoolean("melon-ammo.enabled", true)) {
            types.add(new Ammo("melon",
                    material(section.getString("melon-ammo.item"), Material.MELON),
                    Math.max(0, section.getInt("melon-ammo.per-shot", 1)),
                    material(section.getString("melon-ammo.projectile-item"), Material.MELON),
                    (float) Math.max(0, section.getDouble("melon-ammo.display-scale", 0.9)),
                    Math.max(0.1, section.getDouble("melon-ammo.speed", 1.4)),
                    Math.max(5, section.getInt("melon-ammo.max-flight-ticks", 50)),
                    Math.max(0, section.getDouble("melon-ammo.direct-damage", 0.0)),
                    Math.max(0, section.getDouble("melon-ammo.explosion.radius", 3.0)),
                    Math.max(0, section.getDouble("melon-ammo.explosion.damage", 6.0)),
                    readParticles(section, "melon-ammo.trail-particles"),
                    readSounds(section, "melon-ammo.sounds"),
                    readParticles(section, "melon-ammo.explosion.particles"),
                    readSounds(section, "melon-ammo.explosion.sounds")));
        }
        ammoTypes = List.copyOf(types);
        respectProtection = section.getBoolean("shot.respect-protection", true);
        noAmmoParticles = readParticles(section, "ammo.empty-particles");
        noAmmoSounds = readSounds(section, "ammo.empty-sounds");
    }

    private static Material material(@Nullable String name, Material fallback) {
        Material material = name == null ? null : Material.matchMaterial(name);
        return material != null && material.isItem() ? material : fallback;
    }

    // ── выстрел ──────────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Ammo ammo = takeAmmo(player);
        if (ammo == null) {
            Location muzzle = player.getEyeLocation().add(player.getEyeLocation().getDirection().multiply(0.6));
            ParticleEffect.playAll(noAmmoParticles, muzzle);
            SoundEffect.playAll(noAmmoSounds, player.getLocation());
            return false; // без заряда КД не тратится
        }
        Snowball shot = player.launchProjectile(Snowball.class,
                player.getEyeLocation().getDirection().multiply(ammo.speed()), s -> {
                    s.setItem(ItemStack.of(ammo.projectileItem()));
                    s.setPersistent(false);
                    s.getPersistentDataContainer().set(shotKey, PersistentDataType.STRING, ammo.key());
                });
        ItemDisplay display = null;
        if (ammo.displayScale() > 0) {
            // крупная модель поверх снаряда (едет на нём пассажиром — летит плавно)
            display = Displays.spawnItem(shot.getLocation(), ItemStack.of(ammo.projectileItem()),
                    ammo.displayScale(), displayKey);
            shot.addPassenger(display);
        }
        SoundEffect.playAll(ammo.shootSounds(), player.getLocation());
        final int[] age = {0};
        final ItemDisplay finalDisplay = display;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!shot.isValid() || age[0]++ > ammo.maxFlightTicks()) {
                endFlight(shot.getUniqueId());
                if (shot.isValid()) {
                    shot.remove(); // улетел слишком далеко
                }
                return;
            }
            ParticleEffect.playAll(ammo.trail(), shot.getLocation());
        }, 1L, 1L);
        flights.put(shot.getUniqueId(), new Flight(task, finalDisplay));
        return true;
    }

    /**
     * Найти и списать заряд в порядке, как у стрел в ванилле:
     * вторая рука → основная рука → хотбар (0–8) → остальной инвентарь.
     */
    private @Nullable Ammo takeAmmo(Player player) {
        PlayerInventory inv = player.getInventory();
        List<Integer> order = new ArrayList<>();
        order.add(40); // вторая рука
        order.add(inv.getHeldItemSlot());
        for (int slot = 0; slot < 36; slot++) {
            if (slot != inv.getHeldItemSlot()) {
                order.add(slot);
            }
        }
        for (int slot : order) {
            ItemStack item = inv.getItem(slot);
            if (item == null || item.isEmpty()) {
                continue;
            }
            if (ItemsAdderHook.namespacedId(item) != null) {
                continue; // предмет ItemsAdder на основе арбуза — не заряд
            }
            for (Ammo ammo : ammoTypes) {
                if (item.getType() != ammo.item()) {
                    continue;
                }
                if (ammo.perShot() == 0) {
                    return ammo;
                }
                if (!inv.containsAtLeast(ItemStack.of(ammo.item()), ammo.perShot())) {
                    continue;
                }
                inv.removeItem(ItemStack.of(ammo.item(), ammo.perShot()));
                return ammo;
            }
        }
        // бесплатный тип (per-shot: 0) — если зарядов нет вовсе
        for (Ammo ammo : ammoTypes) {
            if (ammo.perShot() == 0) {
                return ammo;
            }
        }
        return null;
    }

    private @Nullable Ammo ammoByKey(@Nullable String key) {
        for (Ammo ammo : ammoTypes) {
            if (ammo.key().equals(key)) {
                return ammo;
            }
        }
        return null;
    }

    private void endFlight(UUID shot) {
        Flight flight = flights.remove(shot);
        if (flight != null) {
            flight.task().cancel();
            if (flight.display() != null) {
                flight.display().remove();
            }
        }
    }

    // ── попадание ────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball shot)) {
            return;
        }
        String key = shot.getPersistentDataContainer().get(shotKey, PersistentDataType.STRING);
        if (key == null) {
            return;
        }
        endFlight(shot.getUniqueId());
        Ammo ammo = ammoByKey(key);
        Location at = shot.getLocation();
        shot.remove();
        if (ammo == null) {
            return;
        }
        ParticleEffect.playAll(ammo.hitParticles(), at);
        SoundEffect.playAll(ammo.hitSounds(), at);
        if (!(shot.getShooter() instanceof Player shooter) || !isEnabled() || !shooter.isOnline()) {
            return;
        }
        if (event.getHitEntity() instanceof LivingEntity target && ammo.damage() > 0
                && Targets.isValid(shooter, target) && (!respectProtection || Targets.canHarm(shooter, target))) {
            Targets.damage(shooter, target, ammo.damage());
        }
        if (ammo.explosionRadius() > 0) {
            for (LivingEntity entity : at.getNearbyLivingEntities(ammo.explosionRadius())) {
                if (!Targets.isValid(shooter, entity) || (respectProtection && !Targets.canHarm(shooter, entity))) {
                    continue;
                }
                Targets.damage(shooter, entity, ammo.explosionDamage());
            }
        }
    }

    @Override
    public void shutdown() {
        for (UUID shot : List.copyOf(flights.keySet())) {
            endFlight(shot);
        }
    }
}
