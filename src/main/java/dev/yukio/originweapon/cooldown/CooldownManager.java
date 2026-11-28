package dev.yukio.originweapon.cooldown;

import dev.yukio.originweapon.OriginWeapon;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.UseCooldown;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Перезарядки способностей всех предметов.
 * <p>
 * Время хранится на сервере (в тиках) и не сбрасывается выходом с сервера,
 * сменой мира или смертью. Если у предмета включено {@code cooldown-on-item},
 * предмет визуально уходит в ванильный КД (как жемчуг Эндера или щит):
 * у стака ставится своя группа КД {@code originweapon:<id>}, поэтому другие
 * предметы того же материала не затрагиваются.
 */
public final class CooldownManager implements Listener {

    /** Как часто чистить истёкшие записи (тики). */
    private static final long CLEANUP_PERIOD = 20L * 60;
    /** Минимальная длительность компонента use_cooldown (он обязателен, чтобы задать группу). */
    private static final float MIN_USE_COOLDOWN_SECONDS = 0.05f;

    private record Entry(int readyAtTick, boolean visual) {
    }

    private final OriginWeapon plugin;
    private final Map<UUID, Map<String, Entry>> cooldowns = new HashMap<>();
    private @Nullable BukkitTask cleanupTask;

    public CooldownManager(OriginWeapon plugin) {
        this.plugin = plugin;
    }

    public void start() {
        cleanupTask = Bukkit.getScheduler().runTaskTimer(plugin, this::cleanup, CLEANUP_PERIOD, CLEANUP_PERIOD);
    }

    public void stop() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        cooldowns.clear();
    }

    /** Ключ группы КД предмета. */
    public Key groupKey(String itemId) {
        return new NamespacedKey(plugin, itemId);
    }

    /** Сколько тиков осталось до конца КД (0 — готово). */
    public int remaining(Player player, String itemId) {
        Map<String, Entry> map = cooldowns.get(player.getUniqueId());
        if (map == null) {
            return 0;
        }
        Entry entry = map.get(itemId);
        if (entry == null) {
            return 0;
        }
        int left = entry.readyAtTick() - Bukkit.getCurrentTick();
        if (left <= 0) {
            map.remove(itemId);
            if (map.isEmpty()) {
                cooldowns.remove(player.getUniqueId());
            }
            return 0;
        }
        return left;
    }

    /**
     * Запустить КД.
     *
     * @param usedStack стак, которым воспользовались (живой стак из инвентаря) —
     *                  ему ставится группа КД, чтобы показать перезарядку на предмете
     */
    public void start(Player player, String itemId, int ticks, boolean visual, @Nullable ItemStack usedStack) {
        if (ticks <= 0) {
            return;
        }
        cooldowns.computeIfAbsent(player.getUniqueId(), k -> new HashMap<>())
                .put(itemId, new Entry(Bukkit.getCurrentTick() + ticks, visual));
        if (visual) {
            Key key = groupKey(itemId);
            if (usedStack != null) {
                tagCooldownGroup(usedStack, key);
            }
            player.setCooldown(key, ticks);
        }
    }

    /** Поставить стаку группу КД предмета (если её ещё нет). */
    public static void tagCooldownGroup(ItemStack stack, Key group) {
        if (stack.isEmpty()) {
            return;
        }
        UseCooldown current = stack.getData(DataComponentTypes.USE_COOLDOWN);
        if (current != null && group.equals(current.cooldownGroup())) {
            return;
        }
        float seconds = current != null ? current.seconds() : MIN_USE_COOLDOWN_SECONDS;
        stack.setData(DataComponentTypes.USE_COOLDOWN, UseCooldown.useCooldown(seconds).cooldownGroup(group).build());
    }

    // ── повторный показ КД после входа / смерти / смены мира ──────────

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        resyncLater(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        resyncLater(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        resyncLater(event.getPlayer());
    }

    private void resyncLater(Player player) {
        if (!cooldowns.containsKey(player.getUniqueId())) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            Map<String, Entry> map = cooldowns.get(player.getUniqueId());
            if (map == null) {
                return;
            }
            int now = Bukkit.getCurrentTick();
            map.forEach((id, entry) -> {
                int left = entry.readyAtTick() - now;
                if (entry.visual() && left > 0) {
                    player.setCooldown(groupKey(id), left);
                }
            });
        }, 1L);
    }

    private void cleanup() {
        int now = Bukkit.getCurrentTick();
        Iterator<Map<String, Entry>> players = cooldowns.values().iterator();
        while (players.hasNext()) {
            Map<String, Entry> map = players.next();
            map.values().removeIf(entry -> entry.readyAtTick() <= now);
            if (map.isEmpty()) {
                players.remove();
            }
        }
    }
}
