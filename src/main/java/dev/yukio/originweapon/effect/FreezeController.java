package dev.yukio.originweapon.effect;

import dev.yukio.originweapon.OriginWeapon;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * «Заморозка экрана» как от рыхлого снега: держит уровень заморозки сущности
 * заданное время, затем снимает. Один общий таймер на всех.
 * Снимается при выходе с сервера, смерти и выключении плагина.
 */
public final class FreezeController implements Listener {

    /** С этого уровня ванилла начинает наносить урон от холода. */
    public static final int DAMAGE_THRESHOLD = 140;
    private static final long CHECK_PERIOD = 5L;

    private record Frozen(LivingEntity entity, int untilTick) {
    }

    private final OriginWeapon plugin;
    private final Map<UUID, Frozen> frozen = new HashMap<>();
    private @Nullable BukkitTask task;

    public FreezeController(OriginWeapon plugin) {
        this.plugin = plugin;
    }

    /**
     * Заморозить сущность.
     *
     * @param level уровень заморозки 1..140+ (140 и выше — полный экран и урон от холода)
     */
    public void freeze(LivingEntity entity, int durationTicks, int level) {
        if (durationTicks <= 0 || level <= 0) {
            return;
        }
        int until = Bukkit.getCurrentTick() + durationTicks;
        Frozen previous = frozen.get(entity.getUniqueId());
        if (previous != null && previous.untilTick() > until) {
            until = previous.untilTick();
        }
        entity.setFreezeTicks(Math.max(entity.getFreezeTicks(), level));
        entity.lockFreezeTicks(true);
        frozen.put(entity.getUniqueId(), new Frozen(entity, until));
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, CHECK_PERIOD, CHECK_PERIOD);
        }
    }

    private void tick() {
        int now = Bukkit.getCurrentTick();
        Iterator<Frozen> it = frozen.values().iterator();
        while (it.hasNext()) {
            Frozen f = it.next();
            if (!f.entity().isValid() || now >= f.untilTick()) {
                release(f.entity());
                it.remove();
            }
        }
        if (frozen.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    private static void release(LivingEntity entity) {
        entity.lockFreezeTicks(false);
        entity.setFreezeTicks(0);
    }

    public void releaseAll() {
        frozen.values().forEach(f -> release(f.entity()));
        frozen.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Frozen f = frozen.remove(event.getPlayer().getUniqueId());
        if (f != null) {
            release(f.entity());
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        Frozen f = frozen.remove(event.getEntity().getUniqueId());
        if (f != null) {
            release(f.entity());
        }
    }
}
