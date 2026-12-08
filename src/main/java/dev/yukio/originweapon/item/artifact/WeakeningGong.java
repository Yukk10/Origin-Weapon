package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Гонг ослабления (ItemsAdder: gong_of_weakening).
 * <p>
 * ПКМ — удар в гонг: всем в радиусе на время действия снижается наносимый урон
 * (в процентах, в т.ч. снарядами) и накладываются эффекты (замедление), на них —
 * частицы слабости. Только по тем, кого можно атаковать (PvP / регионы).
 */
public final class WeakeningGong extends AbilityItem {

    public static final String ID = "gong_of_weakening";

    private record Weakened(LivingEntity entity, int endTick, double multiplier) {
    }

    private final Map<UUID, Weakened> weakened = new HashMap<>();
    private @Nullable BukkitTask task;
    private int age;

    private double radius;
    private int duration;
    private double damageReduction;
    private boolean respectProtection;
    private List<PotionSpec> effects = List.of();
    private List<ParticleEffect> gongParticles = List.of();
    private double waveSpeed;
    private List<ParticleEffect> waveParticles = List.of();
    private List<SoundEffect> gongSounds = List.of();
    private int markInterval;
    private List<ParticleEffect> markParticles = List.of();

    public WeakeningGong(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        radius = Math.max(0.5, section.getDouble("gong.radius", 8));
        duration = Math.max(1, section.getInt("gong.duration-ticks", 300));
        damageReduction = Math.clamp(section.getDouble("gong.damage-reduction-percent", 40), 0, 100) / 100.0;
        respectProtection = section.getBoolean("gong.respect-protection", true);
        effects = readEffects(section, "gong.effects");
        gongParticles = readParticles(section, "gong.particles");
        waveSpeed = Math.max(0.1, section.getDouble("gong.wave-speed", 0.8));
        waveParticles = readParticles(section, "gong.wave-particles");
        gongSounds = readSounds(section, "gong.sounds");
        markInterval = Math.max(1, section.getInt("gong.mark-interval-ticks", 10));
        markParticles = readParticles(section, "gong.mark-particles");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Location center = player.getLocation();
        ParticleEffect.playAll(gongParticles, center.clone().add(0, 1.2, 0));
        SoundEffect.playAll(gongSounds, center);
        startWave(center.clone().add(0, 0.3, 0));
        int until = Bukkit.getCurrentTick() + duration;
        for (LivingEntity entity : center.getNearbyLivingEntities(radius)) {
            if (!Targets.isValid(player, entity) || (respectProtection && !Targets.canHarm(player, entity))) {
                continue;
            }
            PotionSpec.applyAll(effects, entity);
            weakened.put(entity.getUniqueId(), new Weakened(entity, until, 1.0 - damageReduction));
        }
        if (!weakened.isEmpty() && task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
        return true;
    }

    private void startWave(Location center) {
        final double[] r = {0.5};
        final BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (r[0] > radius || !center.isWorldLoaded()) {
                holder[0].cancel();
                return;
            }
            for (ParticleEffect effect : waveParticles) {
                effect.ring(center, r[0]);
            }
            r[0] += waveSpeed;
        }, 0L, 1L);
    }

    private void tick() {
        int now = Bukkit.getCurrentTick();
        boolean particles = age++ % markInterval == 0;
        var it = weakened.values().iterator();
        while (it.hasNext()) {
            Weakened w = it.next();
            if (!w.entity().isValid() || w.entity().isDead() || now >= w.endTick()) {
                it.remove();
                continue;
            }
            if (particles) {
                ParticleEffect.playAll(markParticles, w.entity().getLocation().add(0, w.entity().getHeight() * 0.7, 0));
            }
        }
        if (weakened.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Ослабленный наносит меньше урона (в т.ч. снарядами). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (weakened.isEmpty()) {
            return;
        }
        LivingEntity attacker = Targets.attacker(event.getDamager());
        if (attacker == null) {
            return;
        }
        Weakened w = weakened.get(attacker.getUniqueId());
        if (w != null && Bukkit.getCurrentTick() < w.endTick()) {
            event.setDamage(event.getDamage() * w.multiplier());
        }
    }

    @Override
    public void shutdown() {
        weakened.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
    }
}
