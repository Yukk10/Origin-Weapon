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

import java.util.Set;
import java.util.UUID;

/** Эндер-туман усиливает прямые удары только во время своей невидимости. */
public final class EnderFog extends VeilItem {
    public static final String ID = "ender_tuman";
    private double damageMultiplier;

    public EnderFog(OriginWeapon plugin, Set<UUID> active) {
        super(plugin, ID, active, "fog_cosmetics");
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
}
