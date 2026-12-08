package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.hook.CosmeticsHook;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Волшебное зеркало (ItemsAdder: invisibilty_mirror).
 * <p>
 * ПКМ — на время действия: невидимость; другие игроки не видят брони и вещей в руках
 * (фейковая пустая экипировка), косметика HMCCosmetics снимается; за игроком тянется
 * золотой след. Удары не наносят урона — игрок уклоняется и отскакивает рядом.
 */
public final class MagicMirror extends AbilityItem {

    public static final String ID = "invisibilty_mirror";

    private static final Map<EquipmentSlot, ItemStack> EMPTY = Map.of(
            EquipmentSlot.HAND, ItemStack.empty(),
            EquipmentSlot.OFF_HAND, ItemStack.empty(),
            EquipmentSlot.HEAD, ItemStack.empty(),
            EquipmentSlot.CHEST, ItemStack.empty(),
            EquipmentSlot.LEGS, ItemStack.empty(),
            EquipmentSlot.FEET, ItemStack.empty());

    private final class Veil {
        final Player player;
        final int endTick;
        String strippedCosmetics = "";
        int lastDodge = -1000;
        int age;
        BukkitTask task;

        Veil(Player player, int endTick) {
            this.player = player;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey cosmeticsKey;
    private final Map<UUID, Veil> veils = new HashMap<>();

    private int duration;
    private boolean invisibility;
    private boolean hideEquipment;
    private boolean hideCosmetics;
    private int trailInterval;
    private List<ParticleEffect> trailParticles = List.of();
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private List<SoundEffect> endSounds = List.of();

    private boolean dodgeEnabled;
    private double dodgeChance;
    private int dodgeCooldown;
    private double dodgeDistance;
    private List<ParticleEffect> dodgeParticles = List.of();
    private List<SoundEffect> dodgeSounds = List.of();

    public MagicMirror(OriginWeapon plugin) {
        super(plugin, ID);
        this.cosmeticsKey = new NamespacedKey(plugin, "mirror_cosmetics");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        duration = Math.max(1, section.getInt("veil.duration-ticks", 300));
        invisibility = section.getBoolean("veil.invisibility", true);
        hideEquipment = section.getBoolean("veil.hide-equipment", true);
        hideCosmetics = section.getBoolean("veil.hide-cosmetics", true);
        trailInterval = Math.max(1, section.getInt("veil.trail-interval-ticks", 3));
        trailParticles = readParticles(section, "veil.trail-particles");
        startParticles = readParticles(section, "veil.start-particles");
        startSounds = readSounds(section, "veil.start-sounds");
        endSounds = readSounds(section, "veil.end-sounds");

        dodgeEnabled = section.getBoolean("dodge.enabled", true);
        dodgeChance = Math.clamp(section.getDouble("dodge.chance", 1.0), 0.0, 1.0);
        dodgeCooldown = Math.max(0, section.getInt("dodge.cooldown-ticks", 10));
        dodgeDistance = Math.max(0, section.getDouble("dodge.distance", 2.5));
        dodgeParticles = readParticles(section, "dodge.particles");
        dodgeSounds = readSounds(section, "dodge.sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (veils.containsKey(player.getUniqueId())) {
            return false;
        }
        Veil veil = new Veil(player, Bukkit.getCurrentTick() + duration);
        veils.put(player.getUniqueId(), veil);
        if (invisibility) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, duration + 5, 0, false, false, true));
        }
        if (hideCosmetics) {
            veil.strippedCosmetics = CosmeticsHook.strip(player);
            if (!veil.strippedCosmetics.isEmpty()) {
                player.getPersistentDataContainer().set(cosmeticsKey, PersistentDataType.STRING, veil.strippedCosmetics);
            }
        }
        ParticleEffect.playAll(startParticles, player.getLocation().add(0, 1, 0));
        SoundEffect.playAll(startSounds, player.getLocation());
        veil.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(veil), 0L, 1L);
        return true;
    }

    private void tick(Veil veil) {
        Player player = veil.player;
        if (!player.isOnline() || player.isDead() || Bukkit.getCurrentTick() >= veil.endTick || !isEnabled()) {
            stop(veil, true);
            return;
        }
        int age = veil.age++;
        if (hideEquipment && age % 2 == 0) {
            for (Player viewer : player.getTrackedBy()) {
                viewer.sendEquipmentChange(player, EMPTY);
            }
        }
        if (age % trailInterval == 0) {
            ParticleEffect.playAll(trailParticles, player.getLocation().add(0, 0.2, 0));
        }
    }

    private void stop(Veil veil, boolean effects) {
        if (veil.task != null) {
            veil.task.cancel();
        }
        veils.remove(veil.player.getUniqueId(), veil);
        Player player = veil.player;
        if (invisibility) {
            PotionEffect current = player.getPotionEffect(PotionEffectType.INVISIBILITY);
            if (current != null && !current.isInfinite() && current.getDuration() <= duration + 5) {
                player.removePotionEffect(PotionEffectType.INVISIBILITY);
            }
        }
        if (hideEquipment && player.isOnline()) {
            Map<EquipmentSlot, ItemStack> real = new EnumMap<>(EquipmentSlot.class);
            PlayerInventory inv = player.getInventory();
            for (EquipmentSlot slot : EMPTY.keySet()) {
                real.put(slot, inv.getItem(slot));
            }
            for (Player viewer : player.getTrackedBy()) {
                viewer.sendEquipmentChange(player, real);
            }
        }
        if (hideCosmetics) {
            CosmeticsHook.restore(player, veil.strippedCosmetics);
            player.getPersistentDataContainer().remove(cosmeticsKey);
        }
        if (effects && player.isOnline()) {
            SoundEffect.playAll(endSounds, player.getLocation());
        }
    }

    private void stop(UUID uuid) {
        Veil veil = veils.get(uuid);
        if (veil != null) {
            stop(veil, false);
        }
    }

    // ── уклонение ────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!dodgeEnabled || Targets.isProbing() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Veil veil = veils.get(player.getUniqueId());
        if (veil == null) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        if (now - veil.lastDodge < dodgeCooldown || ThreadLocalRandom.current().nextDouble() >= dodgeChance) {
            return;
        }
        veil.lastDodge = now;
        event.setCancelled(true);
        Location from = player.getLocation();
        ParticleEffect.playAll(dodgeParticles, from.clone().add(0, 1, 0));
        SoundEffect.playAll(dodgeSounds, from);
        Location to = safeSpot(from);
        if (to != null) {
            player.teleport(to);
            ParticleEffect.playAll(dodgeParticles, to.clone().add(0, 1, 0));
        }
    }

    /** Безопасная точка в dodge-distance от игрока (вбок/назад), или null. */
    private Location safeSpot(Location from) {
        if (dodgeDistance <= 0) {
            return null;
        }
        double yaw = Math.toRadians(from.getYaw());
        double start = ThreadLocalRandom.current().nextBoolean() ? Math.PI / 2 : -Math.PI / 2;
        double[] offsets = {start, -start, Math.PI, start / 2 + Math.PI, -start / 2 + Math.PI};
        for (double offset : offsets) {
            double a = yaw + offset;
            Location candidate = from.clone().add(-Math.sin(a) * dodgeDistance, 0, Math.cos(a) * dodgeDistance);
            for (int dy = 1; dy >= -2; dy--) {
                Location spot = candidate.clone().add(0, dy, 0);
                Block feet = spot.getBlock();
                if (feet.isPassable() && feet.getRelative(0, 1, 0).isPassable()
                        && !feet.getRelative(0, -1, 0).isPassable()) {
                    spot.setY(feet.getY());
                    return spot;
                }
            }
        }
        return null;
    }

    // ── события ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.LOWEST)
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

    /** Косметика, снятая перед крашем, — вернуть при входе (HMC загружает игрока не сразу). */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String cosmetics = player.getPersistentDataContainer().get(cosmeticsKey, PersistentDataType.STRING);
        if (cosmetics != null) {
            restoreLater(player, cosmetics, 10);
        }
    }

    private void restoreLater(Player player, String cosmetics, int attempts) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || veils.containsKey(player.getUniqueId())) {
                return;
            }
            if (!CosmeticsHook.isAvailable()) {
                player.getPersistentDataContainer().remove(cosmeticsKey);
                return;
            }
            if (!CosmeticsHook.isUserLoaded(player)) {
                if (attempts > 1) {
                    restoreLater(player, cosmetics, attempts - 1);
                }
                return;
            }
            CosmeticsHook.restore(player, cosmetics);
            player.getPersistentDataContainer().remove(cosmeticsKey);
        }, 20L);
    }

    @Override
    public void shutdown() {
        for (Veil veil : List.copyOf(veils.values())) {
            stop(veil, false);
        }
    }
}
