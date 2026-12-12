package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Волшебное зеркало (ItemsAdder: invisibilty_mirror).
 * <p>
 * ПКМ — на время действия: невидимость; другие игроки не видят брони и вещей в руках
 * (фейковая пустая экипировка), косметика HMCCosmetics снимается; за игроком тянется
 * золотой след. Удары не наносят урона — игрок уклоняется и отскакивает рядом.
 */
public final class MagicMirror extends VeilItem {

    public static final String ID = "invisibilty_mirror";

    private boolean dodgeEnabled;
    private double dodgeChance;
    private int dodgeCooldown;
    private double dodgeDistance;
    private List<ParticleEffect> dodgeParticles = List.of();
    private List<SoundEffect> dodgeSounds = List.of();

    public MagicMirror(OriginWeapon plugin, Set<UUID> active) {
        super(plugin, ID, active, "mirror_cosmetics");
    }

    @Override
    protected void loadVeilSettings(ConfigurationSection section) {
        dodgeEnabled = section.getBoolean("dodge.enabled", true);
        dodgeChance = Math.clamp(section.getDouble("dodge.chance", 1.0), 0.0, 1.0);
        dodgeCooldown = Math.max(0, section.getInt("dodge.cooldown-ticks", 10));
        dodgeDistance = Math.max(0, section.getDouble("dodge.distance", 2.5));
        dodgeParticles = readParticles(section, "dodge.particles");
        dodgeSounds = readSounds(section, "dodge.sounds");
    }

    // ── уклонение ────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!dodgeEnabled || Targets.isProbing() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Veil veil = veil(player);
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
}
