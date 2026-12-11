package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Одноразовая книга, сохраняющая точное количество очков опыта. */
public final class ExperienceBook extends AbilityItem {

    private static final int DEFAULT_POINTS = 79_095;

    private final NamespacedKey storedExperienceKey;
    private final Set<UUID> pendingLoreRefreshes = new HashSet<>();
    private int experiencePoints;
    private List<Component> emptyLore = List.of();
    private List<String> filledLore = List.of();
    private Component noSpaceMessage = Component.empty();
    private Feedback stored;
    private Feedback redeemed;
    private Feedback failed;

    public ExperienceBook(OriginWeapon plugin) {
        super(plugin, "experience_book");
        storedExperienceKey = new NamespacedKey(plugin, "stored_experience");
    }

    @Override
    protected TagResolver lorePlaceholders(ConfigurationSection section) {
        return pointsPlaceholder(configuredPoints(section));
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        experiencePoints = configuredPoints(section);
        emptyLore = renderLore(section.getStringList("lore"), experiencePoints);
        filledLore = section.getStringList("filled-lore");
        noSpaceMessage = MiniMessage.miniMessage().deserialize(section.getString("no-space-message", ""));
        stored = readFeedback(section, "store");
        redeemed = readFeedback(section, "redeem");
        failed = readFeedback(section, "failure");
        if (isEnabled() && overridesItemsAdderDisplay()) {
            plugin.getServer().getOnlinePlayers().forEach(this::refreshInventoryLore);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (isEnabled() && overridesItemsAdderDisplay()) {
            refreshInventoryLore(event.getPlayer());
        }
    }

    @EventHandler
    public void onInventoryChange(PlayerInventorySlotChangeEvent event) {
        if (!isEnabled() || !overridesItemsAdderDisplay() || !needsEmptyLore(event.getNewItemStack())) {
            return;
        }
        UUID playerId = event.getPlayer().getUniqueId();
        if (!pendingLoreRefreshes.add(playerId)) {
            return;
        }
        // Индексы события зависят от открытого окна, поэтому проверяем инвентарь целиком.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            pendingLoreRefreshes.remove(playerId);
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null && isEnabled() && overridesItemsAdderDisplay()) {
                refreshInventoryLore(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (containsFilledBook(event.getInventory().getMatrix())) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (containsFilledBook(event.getInventory().getMatrix())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (event.getBlock().getState() instanceof Crafter crafter
                && containsFilledBook(crafter.getInventory().getContents())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (!matches(stack)) {
            return false;
        }
        int current = player.calculateTotalExperiencePoints();
        int points = storedPoints(stack);
        Location at = player.getLocation().add(0, 1, 0);
        if (points > 0) {
            if (stack.getAmount() != 1 || points > Integer.MAX_VALUE - current) {
                failed.play(at);
                return false;
            }
            player.getInventory().setItem(hand, null);
            player.setExperienceLevelAndProgress(current + points);
            redeemed.play(at);
            return true;
        }

        if (current < experiencePoints) {
            failed.play(at);
            return false;
        }

        PlayerInventory inventory = player.getInventory();
        ItemStack book = stack.asQuantity(1);
        if (!book.editMeta(meta -> {
            meta.setMaxStackSize(1);
            meta.lore(renderLore(filledLore, experiencePoints));
            meta.getPersistentDataContainer().set(plugin.itemIdKey(), PersistentDataType.STRING, id());
            meta.getPersistentDataContainer().set(storedExperienceKey, PersistentDataType.INTEGER, experiencePoints);
        })) {
            return false;
        }
        if (stack.getAmount() > 1 && !storeRemainder(inventory, stack, hand)) {
            player.sendActionBar(noSpaceMessage);
            failed.play(at);
            return false;
        }
        inventory.setItem(hand, book);
        player.setExperienceLevelAndProgress(current - experiencePoints);
        stored.play(at);
        return true;
    }

    private boolean containsFilledBook(ItemStack[] ingredients) {
        return Arrays.stream(ingredients)
                .anyMatch(stack -> stack != null && !stack.isEmpty() && storedPoints(stack) > 0);
    }

    private int storedPoints(ItemStack stack) {
        return stack.getPersistentDataContainer().getOrDefault(storedExperienceKey, PersistentDataType.INTEGER, 0);
    }

    private void refreshInventoryLore(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            refreshSlotLore(inventory, slot);
        }
    }

    private boolean needsEmptyLore(ItemStack stack) {
        if (!matches(stack) || storedPoints(stack) > 0) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        List<Component> lore = emptyLore.isEmpty() ? null : emptyLore;
        return meta != null && !Objects.equals(meta.lore(), lore);
    }

    private void refreshSlotLore(PlayerInventory inventory, int slot) {
        ItemStack stack = inventory.getItem(slot);
        if (needsEmptyLore(stack)) {
            ItemStack updated = stack.clone();
            if (updated.editMeta(meta -> meta.lore(emptyLore.isEmpty() ? null : emptyLore))) {
                inventory.setItem(slot, updated);
            }
        }
    }

    /** Сначала проверяем место для всего остатка, затем меняем ячейки. */
    private static boolean storeRemainder(PlayerInventory inventory, ItemStack stack, EquipmentSlot hand) {
        ItemStack[] contents = inventory.getStorageContents();
        int heldSlot = hand == EquipmentSlot.HAND ? inventory.getHeldItemSlot() : -1;
        int maxSize = Math.min(stack.getMaxStackSize(), inventory.getMaxStackSize());
        int remaining = stack.getAmount() - 1;
        Map<Integer, Integer> amounts = new LinkedHashMap<>();
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            ItemStack existing = contents[slot];
            if (slot != heldSlot && existing != null && existing.isSimilar(stack)) {
                int added = Math.min(remaining, maxSize - existing.getAmount());
                if (added > 0) {
                    amounts.put(slot, existing.getAmount() + added);
                    remaining -= added;
                }
            }
        }
        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            if (slot != heldSlot && (contents[slot] == null || contents[slot].isEmpty())) {
                int added = Math.min(remaining, maxSize);
                amounts.put(slot, added);
                remaining -= added;
            }
        }
        if (remaining > 0) {
            return false;
        }
        amounts.forEach((slot, amount) -> inventory.setItem(slot, stack.asQuantity(amount)));
        return true;
    }

    private static int configuredPoints(ConfigurationSection section) {
        return Math.max(1, section.getInt("experience-points", DEFAULT_POINTS));
    }

    private static TagResolver pointsPlaceholder(int points) {
        return Placeholder.unparsed("points", Integer.toString(points));
    }

    private static List<Component> renderLore(List<String> lines, int points) {
        TagResolver placeholder = pointsPlaceholder(points);
        return lines.stream()
                .map(line -> MiniMessage.miniMessage().deserialize(line, placeholder)
                        .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                .toList();
    }

    private Feedback readFeedback(ConfigurationSection section, String path) {
        return new Feedback(readParticles(section, "feedback." + path + ".particles"),
                readSounds(section, "feedback." + path + ".sounds"));
    }

    private record Feedback(List<ParticleEffect> particles, List<SoundEffect> sounds) {
        void play(Location at) {
            ParticleEffect.playAll(particles, at);
            SoundEffect.playAll(sounds, at);
        }
    }
}
