package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Ghast;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Флейта гаста. Повторная мелодия обновляет время, не складывая бонусы флейт. */
public final class GhastFlute extends AbilityItem {
    public static final String ID = "ghast_flute";

    private static final Key AVIAN_SPEED = Key.key("origins-reborn:avian_ghast_speed");
    private final NamespacedKey speedKey;
    private static final class Boost {
        int left;
        final double amount;
        double previousSpeed;
        boolean knockedBack;

        Boost(int duration, double amount, double speed) {
            left = duration;
            this.amount = amount;
            previousSpeed = speed;
        }

        // У обычного гаста нет FLYING_SPEED. Усиливаем только прирост скорости,
        // иначе умножение всей скорости каждый тик разгоняло бы его без ограничений.
        void accelerate(Ghast ghast) {
            var velocity = ghast.getVelocity();
            double speed = velocity.length();
            if (!knockedBack && speed > previousSpeed && !ghast.isInsideVehicle()) {
                double extra = (speed - previousSpeed) * amount;
                ghast.setVelocity(velocity.multiply(1 + extra / speed));
                speed += extra;
            }
            previousSpeed = speed;
            knockedBack = false;
        }
    }

    private final Map<LivingEntity, Boost> boosted = new HashMap<>();
    private BukkitTask task;
    private Method hasAbility;
    private double radius;
    private double bonus;
    private double avianBonus;
    private int duration;
    private int interval;
    private List<ParticleEffect> notes;
    private List<SoundEffect> sounds;
    private List<SoundEffect> boostSounds;

    public GhastFlute(OriginWeapon plugin) {
        super(plugin, ID);
        speedKey = new NamespacedKey(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        shutdown();
        radius = Math.max(0, section.getDouble("music.radius", 16));
        duration = Math.max(1, section.getInt("music.duration-ticks", 200));
        interval = Math.max(1, section.getInt("music.interval-ticks", 10));
        bonus = Math.max(0, section.getDouble("music.speed-percent", 20)) / 100;
        avianBonus = Math.max(0, section.getDouble("music.avian-speed-percent", 20)) / 100;
        notes = readParticles(section, "music.particles");
        sounds = readSounds(section, "music.sounds");
        boostSounds = readSounds(section, "music.boost-sounds");

        hasAbility = null;
        Plugin origins = Bukkit.getPluginManager().getPlugin("Origins-Reborn");
        if (origins != null) {
            try {
                hasAbility = origins.getClass().getClassLoader()
                        .loadClass("com.starshootercity.util.AbilityRegister")
                        .getMethod("hasAbility", Player.class, Key.class);
            } catch (ReflectiveOperationException | LinkageError e) {
                plugin.getLogger().warning("Флейта: недоступен API Origins-Reborn: " + e);
            }
        }
    }

    private double bonusFor(Player player) {
        if (hasAbility != null) {
            try {
                if (Boolean.TRUE.equals(hasAbility.invoke(null, player, Key.key("origins:avian_ghast")))) {
                    return avianBonus;
                }
            } catch (ReflectiveOperationException | LinkageError e) {
                plugin.getLogger().warning("Флейта: ошибка проверки способности: " + e);
                hasAbility = null;
            }
        }
        return bonus;
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Location center = player.getLocation();
        double amount = bonusFor(player);
        if (amount <= 0) {
            return false;
        }
        boolean played = false;
        for (LivingEntity mob : center.getNearbyLivingEntities(radius)) {
            if (!(mob instanceof HappyGhast || mob instanceof Ghast)
                    || mob.getLocation().distanceSquared(center) > radius * radius) {
                continue;
            }
            if (mob instanceof HappyGhast) {
                AttributeInstance speed = mob.getAttribute(Attribute.FLYING_SPEED);
                if (speed == null) {
                    continue;
                }
                updateSpeed(speed, amount);
            }
            boosted.put(mob, new Boost(duration, amount, mob.getVelocity().length()));
            SoundEffect.playAll(boostSounds, mob.getLocation());
            ParticleEffect.playAll(notes, mob.getEyeLocation());
            played = true;
        }
        if (played) {
            SoundEffect.playAll(sounds, center);
            if (task == null) {
                task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
            }
        }
        return played;
    }

    // Origins-Reborn умножает скорость только у гаста под управлением авиана.
    // Компенсируем этот множитель: (1 + 0.20 / 1.30) * 1.30 = 1.50.
    static double fluteAmount(double bonus, AttributeModifier avian) {
        if (avian != null && avian.getOperation() == AttributeModifier.Operation.MULTIPLY_SCALAR_1
                && avian.getAmount() > 0) {
            return bonus / (1 + avian.getAmount());
        }
        return bonus;
    }

    private void updateSpeed(AttributeInstance speed, double bonus) {
        double amount = fluteAmount(bonus, speed.getModifier(AVIAN_SPEED));
        AttributeModifier current = speed.getModifier(speedKey);
        if (current != null) {
            if (current.getAmount() == amount) {
                return;
            }
            speed.removeModifier(speedKey);
        }
        speed.addTransientModifier(new AttributeModifier(speedKey, amount,
                AttributeModifier.Operation.ADD_SCALAR, EquipmentSlotGroup.ANY));
    }

    // Paper сообщает об импульсе до изменения скорости. Следующий замер
    // становится новой базой, в том числе после взрыва или толчка.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Ghast ghast) {
            Boost boost = boosted.get(ghast);
            if (boost != null) {
                boost.knockedBack = true;
            }
        }
    }

    private void tick() {
        var iterator = boosted.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            LivingEntity mob = entry.getKey();
            Boost boost = entry.getValue();
            boolean valid = mob.isValid() && isEnabled();
            if (valid && mob instanceof Ghast ghast) {
                // Проверяем движение за последний тик до снятия эффекта.
                boost.accelerate(ghast);
            }
            if (!valid || --boost.left <= 0) {
                removeBoost(mob);
                iterator.remove();
            } else {
                if (mob instanceof HappyGhast) {
                    // За время мелодии водитель может смениться или спешиться.
                    AttributeInstance speed = mob.getAttribute(Attribute.FLYING_SPEED);
                    if (speed != null) {
                        updateSpeed(speed, boost.amount);
                    }
                }
                if ((duration - boost.left) % interval == 0) {
                    ParticleEffect.playAll(notes, mob.getEyeLocation());
                }
            }
        }
        if (boosted.isEmpty()) {
            shutdown();
        }
    }

    private void removeBoost(LivingEntity mob) {
        if (!(mob instanceof HappyGhast)) {
            return;
        }
        AttributeInstance speed = mob.getAttribute(Attribute.FLYING_SPEED);
        if (speed != null) {
            speed.removeModifier(speedKey);
        }
    }

    @Override
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        boosted.keySet().forEach(this::removeBoost);
        boosted.clear();
    }
}
