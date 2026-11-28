package dev.yukio.originweapon.item;

import dev.yukio.originweapon.OriginWeapon;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Предмет со способностью по ПКМ. Общие настройки — секция {@code ability}:
 * <pre>
 * ability:
 *   main-hand: true          # срабатывает из основной руки
 *   off-hand: true           # срабатывает из второй руки
 *   cooldown-ticks: 400      # перезарядка (20 тиков = 1 сек)
 *   cooldown-on-item: true   # показывать КД на самом предмете (ванильная перезарядка)
 *   cooldown-message: ""     # action bar во время КД, <time> — секунды; "" — не показывать
 *   cancel-vanilla-use: true # отменять обычное использование предмета (если это, например, еда/снаряд)
 * </pre>
 * Клик ПКМ по интерактивному блоку (сундук, дверь...) без приседа способность не запускает.
 */
public abstract class AbilityItem extends AbstractOriginItem implements Listener {

    private boolean mainHand;
    private boolean offHand;
    private int cooldownTicks;
    private boolean cooldownOnItem;
    private String cooldownMessage = "";
    private boolean cancelVanillaUse;

    private final Map<UUID, Integer> lastUseTick = new HashMap<>();

    protected AbilityItem(OriginWeapon plugin, String id) {
        super(plugin, id);
    }

    @Override
    protected final void loadSettings(ConfigurationSection section) {
        ConfigurationSection ability = section.getConfigurationSection("ability");
        if (ability == null) {
            ability = new MemoryConfiguration();
        }
        mainHand = ability.getBoolean("main-hand", true);
        offHand = ability.getBoolean("off-hand", true);
        cooldownTicks = Math.max(0, ability.getInt("cooldown-ticks", 0));
        cooldownOnItem = ability.getBoolean("cooldown-on-item", true);
        cooldownMessage = ability.getString("cooldown-message", "");
        cancelVanillaUse = ability.getBoolean("cancel-vanilla-use", true);
        loadAbility(section);
    }

    /** Чтение параметров способности конкретного предмета. */
    protected abstract void loadAbility(ConfigurationSection section);

    /**
     * Запустить способность.
     *
     * @return true — способность сработала и надо запустить перезарядку
     */
    protected abstract boolean activate(Player player, ItemStack stack, EquipmentSlot hand);

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation") // Material#isInteractable — достаточно, чтобы не мешать открывать сундуки/двери
    public final void onInteract(PlayerInteractEvent event) {
        if (!isEnabled()) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.useItemInHand() == Event.Result.DENY) {
            return; // использование предмета запретил другой плагин (или облик мыши ведьмы)
        }
        EquipmentSlot hand = event.getHand();
        if (hand == null || !matches(event.getItem())) {
            return;
        }
        Player player = event.getPlayer();
        if (hand == EquipmentSlot.HAND ? !mainHand : !offHand) {
            return;
        }
        // предмет в обеих руках — срабатываем только от основной
        if (hand == EquipmentSlot.OFF_HAND && mainHand && matches(player.getInventory().getItemInMainHand())) {
            return;
        }
        if (action == Action.RIGHT_CLICK_BLOCK && !player.isSneaking()) {
            Block clicked = event.getClickedBlock();
            if (clicked != null && clicked.getType().isInteractable()) {
                return;
            }
        }
        if (cancelVanillaUse) {
            event.setUseItemInHand(Event.Result.DENY);
        }

        UUID uuid = player.getUniqueId();
        int now = Bukkit.getCurrentTick();
        Integer last = lastUseTick.get(uuid);
        if (last != null && last == now) {
            return; // повторное событие в том же тике
        }
        lastUseTick.put(uuid, now);

        if (!hasPermission(player)) {
            return;
        }
        int left = plugin.cooldowns().remaining(player, id());
        if (left > 0) {
            sendCooldownMessage(player, left);
            return;
        }
        ItemStack live = player.getInventory().getItem(hand);
        if (activate(player, live, hand)) {
            plugin.cooldowns().start(player, id(), cooldownTicks, cooldownOnItem, live);
        }
    }

    @EventHandler
    public final void onAbilityQuit(PlayerQuitEvent event) {
        lastUseTick.remove(event.getPlayer().getUniqueId());
    }

    protected void sendCooldownMessage(Player player, int ticksLeft) {
        if (cooldownMessage == null || cooldownMessage.isEmpty()) {
            return;
        }
        String seconds = String.format(Locale.ROOT, "%.1f", ticksLeft / 20.0);
        player.sendActionBar(MiniMessage.miniMessage().deserialize(cooldownMessage,
                Placeholder.unparsed("time", seconds)));
    }
}
