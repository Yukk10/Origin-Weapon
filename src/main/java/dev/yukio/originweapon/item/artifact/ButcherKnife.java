package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

public final class ButcherKnife extends AbstractOriginItem implements Listener {
    private final Properties textures = new Properties();
    private int cooldown;
    private boolean visual;
    private List<ParticleEffect> smoke = List.of();
    private List<ParticleEffect> blood = List.of();
    private List<SoundEffect> sounds = List.of();

    public ButcherKnife(OriginWeapon plugin) {
        super(plugin, "butcher_knife");
        try (var stream = plugin.getResource("mob-heads.properties")) {
            if (stream != null) {
                textures.load(stream);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось загрузить текстуры голов: " + e.getMessage());
        }
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        cooldown = Math.max(0, section.getInt("cooldown-ticks", 600));
        visual = section.getBoolean("cooldown-on-item", true);
        smoke = readParticles(section, "failure-particles");
        blood = readParticles(section, "hit-particles");
        sounds = readSounds(section, "hit-sounds");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onUse(PlayerInteractEntityEvent event) {
        if (!isEnabled() || !(event.getRightClicked() instanceof Mob mob)
                || mob.getType() == EntityType.WARDEN || mob.getType() == EntityType.WITHER
                || mob.getType() == EntityType.ENDER_DRAGON) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack stack = player.getInventory().getItem(event.getHand());
        if (!matches(stack) || !hasPermission(player) || !Targets.isValid(player, mob)) {
            return;
        }
        boolean denied = event.isCancelled();
        event.setCancelled(true);
        if (plugin.cooldowns().remaining(player, id()) > 0) {
            return;
        }
        var at = mob.getEyeLocation();
        if (denied || mob.isInvulnerable() || !Targets.canHarm(player, mob)) {
            ParticleEffect.playAll(smoke, at);
            return;
        }
        // Череп скелета-иссушителя выпадает только по правилам таблицы добычи сервера.
        boolean regularLootOnly = mob.getType() == EntityType.WITHER_SKELETON;
        ItemStack head = regularLootOnly ? null : head(mob.getType());
        if (!regularLootOnly && head == null) {
            return;
        }
        // Реальное событие урона тоже можно отменить. Голова выдаётся только после смерти.
        Targets.damage(player, mob, (mob.getHealth() + mob.getAbsorptionAmount() + 1) * 100);
        if (!mob.isDead() || mob.getHealth() > 0) {
            ParticleEffect.playAll(smoke, at);
            return;
        }
        plugin.cooldowns().start(player, id(), cooldown, visual, stack);
        if (head != null) {
            at.getWorld().dropItemNaturally(at, head);
        }
        ParticleEffect.playAll(blood, at);
        SoundEffect.playAll(sounds, at);
    }

    private @Nullable ItemStack head(EntityType type) {
        Material vanilla = switch (type) {
            case CREEPER -> Material.CREEPER_HEAD;
            case ZOMBIE -> Material.ZOMBIE_HEAD;
            case PIGLIN -> Material.PIGLIN_HEAD;
            case SKELETON -> Material.SKELETON_SKULL;
            default -> null;
        };
        if (vanilla != null) {
            return new ItemStack(vanilla);
        }
        String hash = textures.getProperty(type.name());
        if (hash == null) {
            return null;
        }
        var profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(hash.getBytes(StandardCharsets.US_ASCII)));
        var skin = profile.getTextures();
        try {
            skin.setSkin(URI.create("https://textures.minecraft.net/texture/" + hash).toURL());
        } catch (IOException e) {
            return null;
        }
        profile.setTextures(skin);
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, meta -> {
            meta.setPlayerProfile(profile);
            meta.itemName(Component.text("Голова — ").append(Component.translatable(type)));
        });
        return head;
    }
}
