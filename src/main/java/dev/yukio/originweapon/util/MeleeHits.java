package dev.yukio.originweapon.util;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Помощник для способностей «по удару» (ЛКМ): запоминает силу замаха игрока
 * до удара (ванилла обнуляет шкалу атаки ещё до события урона) и отличает
 * настоящий удар рукой от урона, нанесённого самим плагином.
 */
public final class MeleeHits implements Listener {

    private record Charge(float value, int tick) {
    }

    private final Map<UUID, Charge> charges = new HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPreAttack(PrePlayerAttackEntityEvent event) {
        if (event.willAttack()) {
            charges.put(event.getPlayer().getUniqueId(),
                    new Charge(event.getPlayer().getAttackCooldown(), Bukkit.getCurrentTick()));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        charges.remove(event.getPlayer().getUniqueId());
    }

    /** Сила замаха последнего удара (0..1). */
    public float charge(Player player) {
        Charge charge = charges.get(player.getUniqueId());
        if (charge != null && Bukkit.getCurrentTick() - charge.tick() <= 1) {
            return charge.value();
        }
        return player.getAttackCooldown();
    }

    /** Игрок, ударивший рукой (не снаряд, не урон плагина), или null. */
    public static @Nullable Player meleeAttacker(EntityDamageByEntityEvent event) {
        if (Targets.isSynthetic() || event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            return null;
        }
        return event.getDamager() instanceof Player player ? player : null;
    }
}
