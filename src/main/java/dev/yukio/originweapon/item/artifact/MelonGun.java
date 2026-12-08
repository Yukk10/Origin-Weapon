package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Арбузная пушка (ItemsAdder: melon_gun).
 * <p>
 * ПКМ — выстрел арбузным ломтиком по взгляду (нужен заряд — ломтик арбуза в инвентаре,
 * тратится). Без заряда — дым и звук поломки, КД не тратится. Снаряд летит по дуге,
 * как стрела, и пропадает, если улетел слишком далеко. Попадание — урон и частицы
 * (с учётом защиты регионов), в блок — ломтик разбивается.
 */
public final class MelonGun extends AbilityItem {

    public static final String ID = "melon_gun";

    private final NamespacedKey shotKey;
    private final Map<UUID, BukkitTask> flights = new HashMap<>();

    private Material ammo = Material.MELON_SLICE;
    private int ammoPerShot;
    private Material projectileItem = Material.MELON_SLICE;
    private double speed;
    private int maxFlightTicks;
    private double damage;
    private boolean respectProtection;
    private List<ParticleEffect> trailParticles = List.of();
    private List<SoundEffect> shootSounds = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> hitSounds = List.of();
    private List<ParticleEffect> noAmmoParticles = List.of();
    private List<SoundEffect> noAmmoSounds = List.of();

    public MelonGun(OriginWeapon plugin) {
        super(plugin, ID);
        this.shotKey = new NamespacedKey(plugin, "melon_shot");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        Material ammoMaterial = Material.matchMaterial(section.getString("ammo.item", "MELON_SLICE"));
        ammo = ammoMaterial != null && ammoMaterial.isItem() ? ammoMaterial : Material.MELON_SLICE;
        ammoPerShot = Math.max(0, section.getInt("ammo.per-shot", 1));
        Material item = Material.matchMaterial(section.getString("shot.item", "MELON_SLICE"));
        projectileItem = item != null && item.isItem() ? item : Material.MELON_SLICE;
        speed = Math.max(0.1, section.getDouble("shot.speed", 2.0));
        maxFlightTicks = Math.max(5, section.getInt("shot.max-flight-ticks", 40));
        damage = Math.max(0, section.getDouble("shot.damage", 4.0));
        respectProtection = section.getBoolean("shot.respect-protection", true);
        trailParticles = readParticles(section, "shot.trail-particles");
        shootSounds = readSounds(section, "shot.sounds");
        hitParticles = readParticles(section, "shot.hit-particles");
        hitSounds = readSounds(section, "shot.hit-sounds");
        noAmmoParticles = readParticles(section, "ammo.empty-particles");
        noAmmoSounds = readSounds(section, "ammo.empty-sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (ammoPerShot > 0 && !takeAmmo(player)) {
            Location muzzle = player.getEyeLocation().add(player.getEyeLocation().getDirection().multiply(0.6));
            ParticleEffect.playAll(noAmmoParticles, muzzle);
            SoundEffect.playAll(noAmmoSounds, player.getLocation());
            return false; // без заряда КД не тратится
        }
        Snowball shot = player.launchProjectile(Snowball.class,
                player.getEyeLocation().getDirection().multiply(speed), s -> {
                    s.setItem(ItemStack.of(projectileItem));
                    s.setPersistent(false);
                    s.getPersistentDataContainer().set(shotKey, PersistentDataType.BYTE, (byte) 1);
                });
        SoundEffect.playAll(shootSounds, player.getLocation());
        final int[] age = {0};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!shot.isValid() || age[0]++ > maxFlightTicks) {
                BukkitTask t = flights.remove(shot.getUniqueId());
                if (t != null) {
                    t.cancel();
                }
                if (shot.isValid()) {
                    shot.remove(); // улетел слишком далеко
                }
                return;
            }
            ParticleEffect.playAll(trailParticles, shot.getLocation());
        }, 1L, 1L);
        flights.put(shot.getUniqueId(), task);
        return true;
    }

    /** Списать заряд (ломтики) из инвентаря; false — не хватает. */
    private boolean takeAmmo(Player player) {
        PlayerInventory inv = player.getInventory();
        if (!inv.containsAtLeast(ItemStack.of(ammo), ammoPerShot)) {
            return false;
        }
        inv.removeItem(ItemStack.of(ammo, ammoPerShot));
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball shot) || !shot.getPersistentDataContainer().has(shotKey)) {
            return;
        }
        BukkitTask task = flights.remove(shot.getUniqueId());
        if (task != null) {
            task.cancel();
        }
        Location at = shot.getLocation();
        shot.remove();
        ParticleEffect.playAll(hitParticles, at);
        SoundEffect.playAll(hitSounds, at);
        if (!(shot.getShooter() instanceof Player shooter) || !(event.getHitEntity() instanceof LivingEntity target)
                || !isEnabled()) {
            return;
        }
        if (Targets.isValid(shooter, target) && (!respectProtection || Targets.canHarm(shooter, target))) {
            Targets.damage(shooter, target, damage);
        }
    }

    @Override
    public void shutdown() {
        flights.values().forEach(BukkitTask::cancel);
        flights.clear();
    }
}
