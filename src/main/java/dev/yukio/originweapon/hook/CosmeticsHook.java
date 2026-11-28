package dev.yukio.originweapon.hook;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Скрытие косметики HMCCosmetics (шляпы, рюкзаки, бэкпаки и т.п.) через её API,
 * по рефлексии — без compile-зависимости. Если плагина нет, ничего не делает.
 */
public final class CosmeticsHook {

    private static @Nullable Method getUser;

    private CosmeticsHook() {
    }

    public static void init(Logger logger) {
        getUser = null;
        if (Bukkit.getPluginManager().getPlugin("HMCCosmetics") == null) {
            return;
        }
        try {
            Class<?> api = Class.forName("com.hibiscusmc.hmccosmetics.api.HMCCosmeticsAPI", true,
                    CosmeticsHook.class.getClassLoader());
            getUser = api.getMethod("getUser", UUID.class);
            logger.info("HMCCosmetics найден — косметика будет скрываться, где нужно.");
        } catch (ReflectiveOperationException | LinkageError e) {
            logger.warning("HMCCosmetics найден, но его API недоступно: " + e);
        }
    }

    /** Скрыть косметику игрока (причина PLUGIN). */
    public static void hide(Player player) {
        call(player, "hideCosmetics");
    }

    /** Вернуть косметику игрока, скрытую {@link #hide}. */
    public static void show(Player player) {
        call(player, "showCosmetics");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void call(Player player, String methodName) {
        if (getUser == null) {
            return;
        }
        try {
            Object user = getUser.invoke(null, player.getUniqueId());
            if (user == null) {
                return;
            }
            for (Method method : user.getClass().getMethods()) {
                if (method.getName().equals(methodName) && method.getParameterCount() == 1
                        && method.getParameterTypes()[0].isEnum()) {
                    Class<? extends Enum> reason = (Class<? extends Enum>) method.getParameterTypes()[0];
                    method.invoke(user, Enum.valueOf(reason, "PLUGIN"));
                    return;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // другая версия API — просто не трогаем косметику
        }
    }
}
