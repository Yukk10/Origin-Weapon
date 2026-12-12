package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.util.MeleeHits;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffectType;

/** Первый успешный прямой удар получает бонус и рассеивает туман. */
public final class EnderFog extends VeilItem {
    public static final String ID = "ender_tuman";
    private double damageMultiplier;

    public EnderFog(OriginWeapon plugin, VeilRecovery recovery) {
        super(plugin, ID, recovery);
    }

    @Override
    protected void loadVeilSettings(ConfigurationSection section) {
        damageMultiplier = 1 + Math.max(0, section.getDouble("damage-bonus-percent", 30)) / 100;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        Player attacker = MeleeHits.meleeAttacker(event);
        if (!isEnabled() || attacker == null || damageMultiplier == 1) {
            return;
        }
        Veil veil = veil(attacker);
        if (veil != null && Bukkit.getCurrentTick() < veil.endTick
                && attacker.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            event.setDamage(event.getDamage() * damageMultiplier);
        }
    }

    // Дожидаемся решения защиты регионов и уклонения. Нулевой бонус не отменяет выход из тумана.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHitConfirmed(EntityDamageByEntityEvent event) {
        Player attacker = MeleeHits.meleeAttacker(event);
        if (!isEnabled() || attacker == null) {
            return;
        }
        Veil veil = veil(attacker);
        if (veil != null && event.getFinalDamage() > 0) {
            stop(veil, true);
        }
    }
}
