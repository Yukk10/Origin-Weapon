package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** Одноразовая книга, сохраняющая точное количество очков опыта. */
public final class ExperienceBook extends AbilityItem {

    private static final int DEFAULT_POINTS = 79_095;

    private final NamespacedKey storedExperienceKey;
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
    protected void loadAbility(ConfigurationSection section) {
        experiencePoints = Math.max(1, section.getInt("experience-points", DEFAULT_POINTS));
        emptyLore = renderLore(section.getStringList("lore"), experiencePoints);
        filledLore = section.getStringList("filled-lore");
        noSpaceMessage = MiniMessage.miniMessage().deserialize(section.getString("no-space-message", ""));
        stored = readFeedback(section, "store");
        redeemed = readFeedback(section, "redeem");
        failed = readFeedback(section, "failure");
    }

    @Override
    public ItemStack createItem() {
        ItemStack book = super.createItem();
        book.editMeta(meta -> meta.lore(emptyLore));
        return book;
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (!matches(stack)) {
            return false;
        }
        int current = player.calculateTotalExperiencePoints();
        int points = stack.getPersistentDataContainer().getOrDefault(storedExperienceKey,
                PersistentDataType.INTEGER, 0);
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
        int spareSlot = -1;
        if (stack.getAmount() > 1) {
            spareSlot = inventory.firstEmpty();
            if (spareSlot == -1) {
                player.sendActionBar(noSpaceMessage);
                failed.play(at);
                return false;
            }
        }

        ItemStack book = stack.clone();
        book.setAmount(1);
        if (!book.editMeta(meta -> {
            meta.setMaxStackSize(1);
            meta.lore(renderLore(filledLore, experiencePoints));
            meta.getPersistentDataContainer().set(plugin.itemIdKey(), PersistentDataType.STRING, id());
            meta.getPersistentDataContainer().set(storedExperienceKey, PersistentDataType.INTEGER, experiencePoints);
        })) {
            return false;
        }
        if (spareSlot != -1) {
            ItemStack remainder = stack.clone();
            remainder.setAmount(stack.getAmount() - 1);
            inventory.setItem(spareSlot, remainder);
        }
        inventory.setItem(hand, book);
        player.setExperienceLevelAndProgress(current - experiencePoints);
        stored.play(at);
        return true;
    }

    private static List<Component> renderLore(List<String> lines, int points) {
        return lines.stream()
                .map(line -> MiniMessage.miniMessage().deserialize(line, Placeholder.unparsed("points", Integer.toString(points)))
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
