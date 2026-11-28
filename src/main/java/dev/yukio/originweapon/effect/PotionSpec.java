package dev.yukio.originweapon.effect;

import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Эффект зелья из конфига.
 * <pre>
 * - type: SLOWNESS        # id эффекта (SLOWNESS, WITHER, WEAVING, DARKNESS, NAUSEA, RESISTANCE ...)
 *   duration-ticks: 100   # длительность в тиках (20 = 1 сек)
 *   amplifier: 0          # уровень: 0 = I, 1 = II, 2 = III ...
 *   particles: true       # частицы эффекта
 *   icon: true            # иконка эффекта на экране
 * </pre>
 */
public record PotionSpec(PotionEffectType type, int durationTicks, int amplifier, boolean particles, boolean icon) {

    public void apply(LivingEntity entity) {
        entity.addPotionEffect(new PotionEffect(type, durationTicks, amplifier, false, particles, icon));
    }

    public static void applyAll(List<PotionSpec> effects, LivingEntity entity) {
        for (PotionSpec effect : effects) {
            effect.apply(entity);
        }
    }

    public static List<PotionSpec> parseList(ConfigurationSection section, String path, Logger logger) {
        List<PotionSpec> result = new ArrayList<>();
        String where = section.getCurrentPath() + "." + path;
        for (Map<?, ?> raw : section.getMapList(path)) {
            MemoryConfiguration entry = new MemoryConfiguration();
            raw.forEach((k, v) -> entry.set(String.valueOf(k), v));
            String typeName = entry.getString("type", "");
            NamespacedKey key = NamespacedKey.fromString(typeName.toLowerCase(Locale.ROOT));
            PotionEffectType type = key == null ? null : Registry.MOB_EFFECT.get(key);
            if (type == null) {
                logger.warning(where + ": неизвестный эффект '" + typeName + "', пропускаю.");
                continue;
            }
            int duration = entry.getInt("duration-ticks", 100);
            if (duration <= 0) {
                continue;
            }
            result.add(new PotionSpec(type, duration, Math.max(0, entry.getInt("amplifier", 0)),
                    entry.getBoolean("particles", true), entry.getBoolean("icon", true)));
        }
        return List.copyOf(result);
    }
}
