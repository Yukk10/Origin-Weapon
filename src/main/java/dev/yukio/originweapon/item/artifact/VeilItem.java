package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Общий цикл невидимости зеркала, тумана и рога дельфина. Экипировку скрывает только один предмет за раз. */
public abstract class VeilItem extends AbilityItem {
    private final VeilRecovery recovery;
    protected static final Map<EquipmentSlot, ItemStack> EMPTY = Map.of(
            EquipmentSlot.HAND, ItemStack.empty(),
            EquipmentSlot.OFF_HAND, ItemStack.empty(),
            EquipmentSlot.HEAD, ItemStack.empty(),
            EquipmentSlot.CHEST, ItemStack.empty(),
            EquipmentSlot.LEGS, ItemStack.empty(),
            EquipmentSlot.FEET, ItemStack.empty());

    protected final class Veil {
        final Player player;
        final int endTick;
        boolean cosmeticsHidden;
        int lastDodge = -1000;
        Location lastTrail;
        boolean appliedInvisibility;
        boolean appliedBreathing;
        int age;
        BukkitTask task;

        Veil(Player player, int endTick) {
            this.player = player;
            this.endTick = endTick;
        }
    }

    private final Map<UUID, Veil> veils = new HashMap<>();

    private int duration;
    private boolean invisibility;
    private boolean waterBreathing;
    private boolean hideEquipment;
    private boolean hideCosmetics;
    private boolean movingTrail;
    private int trailInterval;
    private List<ParticleEffect> trailParticles = List.of();
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private List<SoundEffect> endSounds = List.of();

    protected VeilItem(OriginWeapon plugin, String id, VeilRecovery recovery) {
        super(plugin, id);
        this.recovery = recovery;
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
        waterBreathing = section.getBoolean("veil.water-breathing", false);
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
        if (!recovery.begin(player)) {
            return false;
        }
        Veil veil = new Veil(player, Bukkit.getCurrentTick() + duration);
        if (!beginForm(player)) {
            recovery.end(player);
            return false;
        }
        veils.put(player.getUniqueId(), veil);
        applyEffects(veil);
        if (hideCosmetics) {
            veil.cosmeticsHidden = recovery.hide(player);
        }
        ParticleEffect.playAll(startParticles, player.getLocation().add(0, 1, 0));
        SoundEffect.playAll(startSounds, player.getLocation());
        veil.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(veil), 0L, 1L);
        return true;
    }

    protected boolean beginForm(Player player) {
        return true;
    }

    protected boolean tickForm(Player player) {
        return true;
    }

    protected void endForm(Player player) {
    }

    private void applyEffects(Veil veil) {
        if (invisibility && !veil.appliedInvisibility) {
            veil.appliedInvisibility = applyIfAbsent(veil, PotionEffectType.INVISIBILITY);
        }
        if (waterBreathing && !veil.appliedBreathing) {
            veil.appliedBreathing = applyIfAbsent(veil, PotionEffectType.WATER_BREATHING);
        }
    }

    // Дожидаемся окончания чужого эффекта, если он короче превращения.
    private boolean applyIfAbsent(Veil veil, PotionEffectType type) {
        if (veil.player.hasPotionEffect(type)) {
            return false;
        }
        int remaining = veil.endTick - Bukkit.getCurrentTick();
        return veil.player.addPotionEffect(new PotionEffect(type, remaining + 5, 0, false, false, true));
    }

    private void removeOwnEffect(Veil veil, PotionEffectType type) {
        PotionEffect current = veil.player.getPotionEffect(type);
        if (current != null && !current.isInfinite() && current.getAmplifier() == 0
                && current.getDuration() <= veil.endTick - Bukkit.getCurrentTick() + 6) {
            veil.player.removePotionEffect(type);
        }
    }

    private void tick(Veil veil) {
        Player player = veil.player;
        if (!player.isOnline() || player.isDead() || Bukkit.getCurrentTick() >= veil.endTick || !isEnabled() || !tickForm(player)) {
            stop(veil, true);
            return;
        }
        applyEffects(veil);
        int age = veil.age++;
        if (hideCosmetics && !veil.cosmeticsHidden && age % 5 == 0) {
            veil.cosmeticsHidden = recovery.hide(player);
        }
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

    protected final void stop(Veil veil, boolean effects) {
        if (veil.task != null) {
            veil.task.cancel();
        }
        veils.remove(veil.player.getUniqueId(), veil);
        Player player = veil.player;
        if (veil.appliedInvisibility) {
            removeOwnEffect(veil, PotionEffectType.INVISIBILITY);
        }
        if (veil.appliedBreathing) {
            removeOwnEffect(veil, PotionEffectType.WATER_BREATHING);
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
        endForm(player);
        recovery.end(player);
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

    @Override
    public void shutdown() {
        for (Veil veil : List.copyOf(veils.values())) {
            stop(veil, false);
        }
    }
}
