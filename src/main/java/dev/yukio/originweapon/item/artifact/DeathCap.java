package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Бледная поганка (ItemsAdder: death_cap_mushroom).
 * <p>
 * ПКМ — игрок «съедает» поганку и впадает в берсерк: эффекты (скорость), прибавка к
 * скорости атаки (временный модификатор атрибута — не сохраняется в мир), фиолетовые
 * частицы ярости. По окончании — эффекты-откат (замедление).
 */
public final class DeathCap extends AbilityItem {

    public static final String ID = "death_cap_mushroom";

    private final class Rage {
        final Player player;
        final int endTick;
        int age;
        BukkitTask task;

        Rage(Player player, int endTick) {
            this.player = player;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey attackSpeedKey;
    private final Map<UUID, Rage> rages = new HashMap<>();

    private int duration;
    private List<PotionSpec> effects = List.of();
    private double attackSpeedBonus;
    private List<PotionSpec> afterEffects = List.of();
    private int particleInterval;
    private List<ParticleEffect> particles = List.of();
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private List<SoundEffect> endSounds = List.of();

    public DeathCap(OriginWeapon plugin) {
        super(plugin, ID);
        this.attackSpeedKey = new NamespacedKey(plugin, "death_cap_attack_speed");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        duration = Math.max(1, section.getInt("berserk.duration-ticks", 200));
        effects = readEffects(section, "berserk.effects");
        attackSpeedBonus = section.getDouble("berserk.attack-speed-bonus", 0.5);
        afterEffects = readEffects(section, "berserk.after-effects");
        particleInterval = Math.max(1, section.getInt("berserk.particle-interval-ticks", 4));
        particles = readParticles(section, "berserk.particles");
        startParticles = readParticles(section, "berserk.start-particles");
        startSounds = readSounds(section, "berserk.start-sounds");
        endSounds = readSounds(section, "berserk.end-sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (rages.containsKey(player.getUniqueId())) {
            return false;
        }
        Rage rage = new Rage(player, Bukkit.getCurrentTick() + duration);
        rages.put(player.getUniqueId(), rage);
        PotionSpec.applyAll(effects, player);
        if (attackSpeedBonus != 0) {
            AttributeInstance speed = player.getAttribute(Attribute.ATTACK_SPEED);
            if (speed != null && speed.getModifier(attackSpeedKey) == null) {
                speed.addTransientModifier(new AttributeModifier(attackSpeedKey, attackSpeedBonus,
                        AttributeModifier.Operation.ADD_SCALAR, EquipmentSlotGroup.ANY));
            }
        }
        ParticleEffect.playAll(startParticles, player.getLocation().add(0, 1, 0));
        SoundEffect.playAll(startSounds, player.getLocation());
        rage.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(rage), 1L, 1L);
        return true;
    }

    private void tick(Rage rage) {
        Player player = rage.player;
        if (!player.isOnline() || player.isDead() || !isEnabled()) {
            stop(rage, false);
            return;
        }
        if (Bukkit.getCurrentTick() >= rage.endTick) {
            stop(rage, true);
            return;
        }
        if (rage.age++ % particleInterval == 0) {
            ParticleEffect.playAll(particles, player.getLocation().add(0, 1, 0));
        }
    }

    private void stop(Rage rage, boolean finished) {
        if (rage.task != null) {
            rage.task.cancel();
        }
        rages.remove(rage.player.getUniqueId(), rage);
        AttributeInstance speed = rage.player.getAttribute(Attribute.ATTACK_SPEED);
        if (speed != null) {
            speed.removeModifier(attackSpeedKey);
        }
        if (finished && rage.player.isOnline()) {
            PotionSpec.applyAll(afterEffects, rage.player);
            SoundEffect.playAll(endSounds, rage.player.getLocation());
        }
    }

    private void stop(UUID uuid) {
        Rage rage = rages.get(uuid);
        if (rage != null) {
            stop(rage, false);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (Rage rage : List.copyOf(rages.values())) {
            stop(rage, false);
        }
    }
}
