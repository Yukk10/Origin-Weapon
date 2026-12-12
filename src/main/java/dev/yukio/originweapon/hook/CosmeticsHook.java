package dev.yukio.originweapon.hook;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Работа с косметикой HMCCosmetics через её API по рефлексии (без compile-зависимости).
 * Если плагина нет, ничего не делает.
 * <p>
 * HMCCosmetics перехватывает пакеты экипировки, которые идут самому игроку, и в слоты
 * с косметикой подставляет косметику (а если она скрыта — настоящий предмет). Поэтому,
 * чтобы игрок не видел на себе ни косметики, ни брони, косметику из этих слотов
 * на время снимаем ({@link #strip}) и потом надеваем обратно ({@link #restore}).
 */
public final class CosmeticsHook {

    /** Слоты HMCCosmetics, которые HMC подменяет в пакетах экипировки. */
    private static final List<String> EQUIPMENT_SLOTS =
            List.of("HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS", "MAINHAND", "OFFHAND");

    private static @Nullable Method getUser;
    private static @Nullable Method getCosmeticById;
    private static @Nullable Method equipCosmetic;
    private static @Nullable Method slotValueOf;
    private static @Nullable Class<?> slotClass;

    private CosmeticsHook() {
    }

    public static void init(Logger logger) {
        getUser = null;
        getCosmeticById = null;
        equipCosmetic = null;
        slotValueOf = null;
        slotClass = null;
        if (Bukkit.getPluginManager().getPlugin("HMCCosmetics") == null) {
            return;
        }
        ClassLoader loader = CosmeticsHook.class.getClassLoader();
        try {
            Class<?> api = Class.forName("com.hibiscusmc.hmccosmetics.api.HMCCosmeticsAPI", true, loader);
            getUser = api.getMethod("getUser", UUID.class);
            logger.info("HMCCosmetics найден — косметика будет скрываться, где нужно.");
        } catch (ReflectiveOperationException | LinkageError e) {
            logger.warning("HMCCosmetics найден, но его API недоступно: " + e);
            return;
        }
        try {
            Class<?> api = Class.forName("com.hibiscusmc.hmccosmetics.api.HMCCosmeticsAPI", true, loader);
            slotClass = Class.forName("com.hibiscusmc.hmccosmetics.cosmetic.CosmeticSlot", true, loader);
            Class<?> cosmeticClass = Class.forName("com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic", true, loader);
            Class<?> userClass = Class.forName("com.hibiscusmc.hmccosmetics.user.CosmeticUser", true, loader);
            slotValueOf = slotClass.getMethod("valueOf", String.class);
            getCosmeticById = api.getMethod("getCosmetic", String.class);
            equipCosmetic = api.getMethod("equipCosmetic", userClass, cosmeticClass, Color.class);
        } catch (ReflectiveOperationException | LinkageError e) {
            logger.warning("HMCCosmetics: не удалось подключить снятие косметики (" + e
                    + ") — косметика в слотах брони/рук может быть видна игроку на себе.");
            slotValueOf = null;
        }
    }

    /**
     * Спрятать косметику игрока: косметику из слотов брони и рук снять,
     * остальную (рюкзак, шарик) скрыть.
     *
     * @return снятая косметика в виде строки для {@link #restore} ("" — ничего не снято)
     */
    public static String strip(Player player) {
        Object user = user(player);
        if (user == null) {
            return "";
        }
        List<String> removed = new ArrayList<>();
        if (slotValueOf != null) {
            for (String slotName : EQUIPMENT_SLOTS) {
                try {
                    Object slot = slotValueOf.invoke(null, slotName);
                    Object cosmetic = invoke(user, "getCosmetic", slot);
                    if (cosmetic == null) {
                        continue;
                    }
                    String id = (String) cosmetic.getClass().getMethod("getId").invoke(cosmetic);
                    Object color = invoke(user, "getCosmeticColor", slot);
                    invoke(user, "removeCosmeticSlot", slot);
                    removed.add(slotName + "=" + id + (color instanceof Color c ? "#" + c.asRGB() : ""));
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // слот не поддерживается этой версией HMC
                }
            }
        }
        callReason(user, "hideCosmetics");
        return String.join(";", removed);
    }

    /** При повторном скрытии сохраняем исходный предмет и цвет каждого слота. */
    public static String merge(@Nullable String pending, String stripped) {
        if (pending == null || pending.isEmpty()) {
            return stripped;
        }
        var slots = new LinkedHashMap<String, String>();
        for (String entry : (pending + ";" + stripped).split(";")) {
            if (!entry.isEmpty()) {
                int eq = entry.indexOf('=');
                slots.putIfAbsent(eq < 0 ? entry : entry.substring(0, eq), entry);
            }
        }
        return String.join(";", slots.values());
    }

    /** Возвращает невосстановленные слоты, пустую строку для повтора показа или null при успехе. */
    public static @Nullable String restore(Player player, String stripped) {
        Object user = user(player);
        if (user == null) {
            return stripped;
        }
        boolean shown = callReason(user, "showCosmetics");
        if (stripped.isEmpty()) {
            return shown ? null : "";
        }
        if (getCosmeticById == null || equipCosmetic == null) {
            return stripped;
        }
        List<String> failed = new ArrayList<>();
        for (String entry : stripped.split(";")) {
            int eq = entry.indexOf('=');
            if (eq < 0) {
                failed.add(entry);
                continue;
            }
            String rest = entry.substring(eq + 1);
            int hash = rest.indexOf('#');
            String id = hash >= 0 ? rest.substring(0, hash) : rest;
            Color color = null;
            try {
                if (hash >= 0) {
                    color = Color.fromRGB(Integer.parseInt(rest.substring(hash + 1)));
                }
                Object cosmetic = getCosmeticById.invoke(null, id);
                if (cosmetic == null || Boolean.FALSE.equals(equipCosmetic.invoke(null, user, cosmetic, color))) {
                    failed.add(entry);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                failed.add(entry);
            }
        }
        return shown && failed.isEmpty() ? null : String.join(";", failed);
    }

    /** Загружен ли уже пользователь HMC (после входа он грузится не сразу). */
    public static boolean isUserLoaded(Player player) {
        return user(player) != null;
    }

    public static boolean isAvailable() {
        return getUser != null;
    }

    private static @Nullable Object user(Player player) {
        if (getUser == null) {
            return null;
        }
        try {
            return getUser.invoke(null, player.getUniqueId());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static @Nullable Object invoke(Object user, String name, Object slot) throws ReflectiveOperationException {
        return user.getClass().getMethod(name, slotClass).invoke(user, slot);
    }

    /** hideCosmetics / showCosmetics с причиной PLUGIN. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean callReason(Object user, String methodName) {
        try {
            for (Method method : user.getClass().getMethods()) {
                if (method.getName().equals(methodName) && method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isEnum()) {
                    Class<? extends Enum> reason = (Class<? extends Enum>) method.getParameterTypes()[0];
                    return !Boolean.FALSE.equals(method.invoke(user, Enum.valueOf(reason, "PLUGIN")));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Другая версия API. Оставляем запись для повторной попытки.
        }
        return false;
    }
}
