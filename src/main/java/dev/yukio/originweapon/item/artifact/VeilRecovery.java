package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.hook.CosmeticsHook;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Общая запись для зеркала и тумана. Пока действует любой из них, показ косметики запрещён. */
public final class VeilRecovery implements Listener {
    private final OriginWeapon plugin;
    private final Set<UUID> active = new HashSet<>();
    private final NamespacedKey saved;
    private final NamespacedKey legacyFog;

    public VeilRecovery(OriginWeapon plugin) {
        this.plugin = plugin;
        saved = new NamespacedKey(plugin, "mirror_cosmetics");
        legacyFog = new NamespacedKey(plugin, "fog_cosmetics");
    }

    boolean begin(Player player) {
        return active.add(player.getUniqueId());
    }

    boolean hide(Player player) {
        if (!CosmeticsHook.isAvailable()) {
            return true;
        }
        if (!CosmeticsHook.isUserLoaded(player)) {
            return false;
        }
        String pending = read(player);
        String stripped = CosmeticsHook.strip(player);
        // Пустая строка тоже требует showCosmetics (рюкзаки и другие скрытые слоты).
        player.getPersistentDataContainer().set(saved, PersistentDataType.STRING,
                CosmeticsHook.merge(pending, stripped));
        return true;
    }

    private String read(Player player) {
        var data = player.getPersistentDataContainer();
        String pending = data.get(saved, PersistentDataType.STRING);
        String fog = data.get(legacyFog, PersistentDataType.STRING);
        if (fog != null) {
            pending = CosmeticsHook.merge(pending, fog);
            data.set(saved, PersistentDataType.STRING, pending);
            data.remove(legacyFog);
        }
        return pending;
    }

    void end(Player player) {
        active.remove(player.getUniqueId());
        restore(player, 10);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (read(player) != null) {
            retry(player, 10);
        }
    }

    private void retry(Player player, int attempts) {
        if (attempts > 0 && plugin.isEnabled() && CosmeticsHook.isAvailable()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    restore(player, attempts - 1);
                }
            }, 20L);
        }
    }

    private void restore(Player player, int attempts) {
        if (active.contains(player.getUniqueId())) {
            return; // end() повторит восстановление по окончании эффекта любой длительности.
        }
        String pending = read(player);
        if (pending == null) {
            return;
        }
        String remaining = CosmeticsHook.restore(player, pending);
        if (remaining == null) {
            player.getPersistentDataContainer().remove(saved);
        } else {
            player.getPersistentDataContainer().set(saved, PersistentDataType.STRING, remaining);
            retry(player, attempts);
        }
    }
}
