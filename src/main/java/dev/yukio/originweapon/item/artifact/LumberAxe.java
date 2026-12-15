package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class LumberAxe extends AbstractOriginItem implements Listener {
    private final Map<UUID, Block> pending = new HashMap<>();
    private int cost;
    private List<ParticleEffect> smoke = List.of();

    public LumberAxe(OriginWeapon plugin) {
        super(plugin, "lumber_axe");
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        cost = Math.max(0, section.getInt("experience-points", 100));
        smoke = readParticles(section, "failure-particles");
        pending.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(BlockDamageEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        if (!isEnabled() || event.getInstaBreak() || player.getGameMode() == GameMode.CREATIVE
                || !Tag.LOGS.isTagged(block.getType()) || !matches(event.getItemInHand())
                || !hasPermission(player)) {
            return;
        }
        if (player.calculateTotalExperiencePoints() < cost) {
            ParticleEffect.playAll(smoke, block.getLocation().add(0.5, 0.5, 0.5));
            return;
        }
        // Сервер сам вызовет BlockBreakEvent, применит износ и рассчитает дроп.
        event.setInstaBreak(true);
        UUID id = player.getUniqueId();
        pending.put(id, block);
        Bukkit.getScheduler().runTask(plugin, () -> pending.remove(id, block));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (pending.remove(player.getUniqueId(), event.getBlock()) && !event.isCancelled() && isEnabled()) {
            player.setExperienceLevelAndProgress(Math.max(0, player.calculateTotalExperiencePoints() - cost));
        }
    }
}
