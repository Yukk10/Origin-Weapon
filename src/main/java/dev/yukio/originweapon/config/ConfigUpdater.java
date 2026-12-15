package dev.yukio.originweapon.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Дополняет config.yml на сервере недостающими ключами из дефолтного конфига
 * (вместе с комментариями). Значения, которые уже есть у админа, не трогаются.
 */
public final class ConfigUpdater {

    private static final String VERSION_KEY = "config-version";

    /**
     * Ключи, которые больше не используются: удаляются из конфига на сервере,
     * если его версия меньше указанной.
     */
    private static final Map<Integer, List<String>> OBSOLETE_KEYS = Map.of(
            4, List.of(
                    "items.witch_book.transform.fly-speed",
                    "items.witch_book.transform.force-flight"),
            // кольцо ауры Факела пламени заменено огнём на теле (aura.body-particles)
            10, List.of(
                    "items.flame_weapon.aura.particles"));

    private ConfigUpdater() {
    }

    public static void update(JavaPlugin plugin) {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.exists()) {
            plugin.saveDefaultConfig();
            return;
        }

        YamlConfiguration defaults = new YamlConfiguration();
        try (InputStream in = plugin.getResource("config.yml")) {
            if (in == null) {
                return;
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                defaults.load(reader);
            }
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("Не удалось прочитать встроенный config.yml: " + e.getMessage());
            return;
        }

        YamlConfiguration current = new YamlConfiguration();
        try {
            current.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            // не перезаписываем сломанный файл — админ потеряет свои настройки
            plugin.getLogger().severe("config.yml содержит ошибку, автообновление пропущено: " + e.getMessage());
            return;
        }

        if (current.getInt(VERSION_KEY, 0) < 17 && defaults.getInt(VERSION_KEY, 1) >= 17) {
            migrateDolphin(current, defaults);
        }
        List<String> added = merge(current, defaults);

        int defaultVersion = defaults.getInt(VERSION_KEY, 1);
        int currentVersion = current.getInt(VERSION_KEY, 0);
        List<String> removed = removeObsolete(current, currentVersion);
        boolean versionChanged = currentVersion < defaultVersion;
        if (versionChanged) {
            current.set(VERSION_KEY, defaultVersion);
        }

        if (added.isEmpty() && removed.isEmpty() && !versionChanged) {
            return;
        }

        try {
            File backup = new File(plugin.getDataFolder(), "config.yml.bak");
            Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            current.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Не удалось сохранить обновлённый config.yml: " + e.getMessage());
            return;
        }

        List<String> topLevel = added.stream()
                .filter(p -> added.stream().noneMatch(other -> p.startsWith(other + ".")))
                .toList();
        plugin.getLogger().info("config.yml обновлён (версия " + currentVersion + " → " + Math.max(currentVersion, defaultVersion)
                + "), добавлено: " + (topLevel.isEmpty() ? "—" : String.join(", ", topLevel))
                + (removed.isEmpty() ? "" : ", удалено устаревшее: " + String.join(", ", removed))
                + ". Копия старого файла: config.yml.bak");
    }

    // Меняем только прежнюю стандартную пару скоростей и точный текст старого описания.
    static void migrateDolphin(YamlConfiguration current, YamlConfiguration defaults) {
        String path = "items.dolphin_horn.";
        if (current.getDouble(path + "swim-speed") == 0.65
                && current.getDouble(path + "sprint-multiplier") == 1.3) {
            current.set(path + "swim-speed", defaults.getDouble(path + "swim-speed"));
            current.set(path + "sprint-multiplier", defaults.getDouble(path + "sprint-multiplier"));
        }
        if (current.getStringList(path + "lore").equals(
                List.of("<gray>ПКМ — стать дельфином. На суше двигаться нельзя."))) {
            current.set(path + "lore", defaults.getStringList(path + "lore"));
        }
    }

    /** Удалить ключи, устаревшие для версий конфига новее currentVersion. */
    public static List<String> removeObsolete(YamlConfiguration current, int currentVersion) {
        List<String> removed = new ArrayList<>();
        OBSOLETE_KEYS.forEach((version, keys) -> {
            if (currentVersion < version) {
                for (String key : keys) {
                    if (current.contains(key)) {
                        current.set(key, null);
                        removed.add(key);
                    }
                }
            }
        });
        return removed;
    }

    /**
     * Дописать в current ключи из defaults, которых там нет (с комментариями).
     *
     * @return добавленные пути (включая вложенные)
     */
    public static List<String> merge(YamlConfiguration current, YamlConfiguration defaults) {
        List<String> added = new ArrayList<>();
        for (String path : defaults.getKeys(true)) {
            if (path.equals(VERSION_KEY) || current.contains(path)) {
                continue;
            }
            int dot = path.lastIndexOf('.');
            if (dot > 0) {
                String parent = path.substring(0, dot);
                if (current.contains(parent) && !current.isConfigurationSection(parent)) {
                    continue; // у админа на месте секции стоит значение — не ломаем
                }
            }
            if (defaults.isConfigurationSection(path)) {
                current.createSection(path);
            } else {
                current.set(path, defaults.get(path));
            }
            current.setComments(path, defaults.getComments(path));
            current.setInlineComments(path, defaults.getInlineComments(path));
            added.add(path);
        }

        return added;
    }
}
