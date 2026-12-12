package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.hook.CosmeticsHook;
import dev.yukio.originweapon.item.AbilityItem;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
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
import java.util.Set;
import java.util.UUID;

/** Общий цикл невидимости зеркала и тумана. Экипировку скрывает только один предмет за раз. */
public abstract class VeilItem extends AbilityItem {
    private final Set<UUID> active;
    private static final Map<EquipmentSlot, ItemStack> EMPTY = Map.of(
            EquipmentSlot.HAND, ItemStack.empty(),
            EquipmentSlot.OFF_HAND, ItemStack.empty(),
            EquipmentSlot.HEAD, ItemStack.empty(),
            EquipmentSlot.CHEST, ItemStack.empty(),
            EquipmentSlot.LEGS, ItemStack.empty(),
            EquipmentSlot.FEET, ItemStack.empty());

    protected final class Veil {
        final Player player;
        final int endTick;
        String strippedCosmetics = "";
        int lastDodge = -1000;
        Location lastTrail;
        boolean appliedInvisibility;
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
    private boolean movingTrail;
    private int trailInterval;
    private List<ParticleEffect> trailParticles = List.of();
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private List<SoundEffect> endSounds = List.of();

    protected VeilItem(OriginWeapon plugin, String id, Set<UUID> active, String recoveryKey) {
        super(plugin, id);
        this.active = active;
        cosmeticsKey = new NamespacedKey(plugin, recoveryKey);
    }

    protected final Veil veil(Player player) {
        return veils.get(player.getUniqueId());
    }

    protected abstract void loadVeilSettings(ConfigurationSection section);

    @Override
    protected void loadAbility(ConfigurationSection section) {
        shutdown();
        duration = Math.max(1, section.getInt("veil.duration-ticks", 300));
        invisibility = section.getBoolean("veil.invisibility", true);
        hideEquipment = section.getBoolean("veil.hide-equipment", true);
        hideCosmetics = section.getBoolean("veil.hide-cosmetics", true);
        movingTrail = section.getBoolean("veil.trail-only-moving", false);
        trailInterval = Math.max(1, section.getInt("veil.trail-interval-ticks", 3));
        trailParticles = readParticles(section, "veil.trail-particles");
        startParticles = readParticles(section, "veil.start-particles");
        startSounds = readSounds(section, "veil.start-sounds");
        endSounds = readSounds(section, "veil.end-sounds");

        loadVeilSettings(section);
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (!active.add(player.getUniqueId())) {
            return false;
        }
        Veil veil = new Veil(player, Bukkit.getCurrentTick() + duration);
        veils.put(player.getUniqueId(), veil);
        applyInvisibility(veil);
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

    // Сохраняем чужую невидимость. Если она короче, дополняем её после окончания.
    private void applyInvisibility(Veil veil) {
        if (invisibility && !veil.appliedInvisibility && !veil.player.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            int remaining = veil.endTick - Bukkit.getCurrentTick();
            veil.appliedInvisibility = veil.player.addPotionEffect(
                    new PotionEffect(PotionEffectType.INVISIBILITY, remaining + 5, 0, false, false, true));
        }
    }

    private void tick(Veil veil) {
        Player player = veil.player;
        if (!player.isOnline() || player.isDead() || Bukkit.getCurrentTick() >= veil.endTick || !isEnabled()) {
            stop(veil, true);
            return;
        }
        applyInvisibility(veil);
        int age = veil.age++;
        if (hideEquipment && age % 2 == 0) {
            for (Player viewer : player.getTrackedBy()) {
                viewer.sendEquipmentChange(player, EMPTY);
            }
        }
        if (age % trailInterval == 0) {
            Location here = player.getLocation();
            if (!movingTrail || (veil.lastTrail != null
                    && here.getWorld() == veil.lastTrail.getWorld() && here.distanceSquared(veil.lastTrail) > 0)) {
                ParticleEffect.playAll(trailParticles, here.clone().add(0, 0.2, 0));
            }
            veil.lastTrail = here;
        }
    }

    private void stop(Veil veil, boolean effects) {
        if (veil.task != null) {
            veil.task.cancel();
        }
        active.remove(veil.player.getUniqueId());
        veils.remove(veil.player.getUniqueId(), veil);
        Player player = veil.player;
        if (veil.appliedInvisibility) {
            PotionEffect current = player.getPotionEffect(PotionEffectType.INVISIBILITY);
            if (current != null && !current.isInfinite() && current.getAmplifier() == 0
                    && current.getDuration() <= veil.endTick - Bukkit.getCurrentTick() + 6) {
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
