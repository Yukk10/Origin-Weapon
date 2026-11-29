package dev.yukio.originweapon.item.cow;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Ведро Коровы (ItemsAdder: cow_weapon).
 * <p>
 * ПКМ — игрок обливается молоком на время действия: снимаются все негативные эффекты
 * и новые не накладываются; культуры вокруг понемногу растут; стоящих рядом
 * периодически обрызгивает молоком (замедление, слабость — с учётом защиты регионов).
 */
public final class CowBucket extends AbilityItem {

    public static final String ID = "cow_weapon";

    private final class Milk {
        final Player player;
        final int endTick;
        int age;
        BukkitTask task;

        Milk(Player player, int endTick) {
            this.player = player;
            this.endTick = endTick;
        }
    }

    private final Map<UUID, Milk> active = new HashMap<>();

    private int duration;
    private boolean cleanse;
    private boolean blockNegative;
    private List<PotionSpec> selfEffects = List.of();
    private int particleInterval;
    private List<ParticleEffect> milkParticles = List.of();
    private List<ParticleEffect> startParticles = List.of();
    private List<SoundEffect> startSounds = List.of();
    private String actionbar = "";

    private boolean cropsEnabled;
    private int cropRadius;
    private int cropInterval;
    private double cropChance;
    private int cropStep;
    private Set<Material> extraCrops = EnumSet.noneOf(Material.class);
    private List<ParticleEffect> cropParticles = List.of();

    private boolean splashEnabled;
    private double splashRadius;
    private int splashInterval;
    private boolean respectProtection;
    private List<PotionSpec> splashEffects = List.of();
    private List<ParticleEffect> splashParticles = List.of();
    private List<SoundEffect> splashSounds = List.of();

    public CowBucket(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        duration = Math.max(1, section.getInt("milk.duration-ticks", 200));
        cleanse = section.getBoolean("milk.cleanse-on-start", true);
        blockNegative = section.getBoolean("milk.block-negative-effects", true);
        selfEffects = readEffects(section, "milk.self-effects");
        particleInterval = Math.max(1, section.getInt("milk.particle-interval-ticks", 4));
        milkParticles = readParticles(section, "milk.particles");
        startParticles = readParticles(section, "milk.start-particles");
        startSounds = readSounds(section, "milk.start-sounds");
        actionbar = section.getString("milk.actionbar", "");

        cropsEnabled = section.getBoolean("crops.enabled", true);
        cropRadius = Math.clamp(section.getInt("crops.radius", 4), 0, 16);
        cropInterval = Math.max(1, section.getInt("crops.interval-ticks", 40));
        cropChance = Math.clamp(section.getDouble("crops.chance", 0.35), 0.0, 1.0);
        cropStep = Math.max(1, section.getInt("crops.growth-step", 1));
        Set<Material> extra = EnumSet.noneOf(Material.class);
        for (String name : section.getStringList("crops.extra-blocks")) {
            Material material = Material.matchMaterial(name);
            if (material != null && material.isBlock()) {
                extra.add(material);
            } else {
                plugin.getLogger().warning("items." + ID + ".crops.extra-blocks: неизвестный блок '" + name + "'.");
            }
        }
        extraCrops = extra;
        cropParticles = readParticles(section, "crops.particles");

        splashEnabled = section.getBoolean("splash.enabled", true);
        splashRadius = Math.max(0.5, section.getDouble("splash.radius", 3.0));
        splashInterval = Math.max(1, section.getInt("splash.interval-ticks", 20));
        respectProtection = section.getBoolean("splash.respect-protection", true);
        splashEffects = readEffects(section, "splash.effects");
        splashParticles = readParticles(section, "splash.particles");
        splashSounds = readSounds(section, "splash.sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (active.containsKey(player.getUniqueId())) {
            return false;
        }
        Milk milk = new Milk(player, Bukkit.getCurrentTick() + duration);
        active.put(player.getUniqueId(), milk);
        if (cleanse) {
            removeNegative(player);
        }
        PotionSpec.applyAll(selfEffects, player);
        ParticleEffect.playAll(startParticles, player.getLocation().add(0, 1.2, 0));
        SoundEffect.playAll(startSounds, player.getLocation());
        milk.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(milk), 1L, 1L);
        return true;
    }

    private static boolean isNegative(PotionEffectType type) {
        return type.getEffectCategory() == PotionEffectType.Category.HARMFUL;
    }

    private static void removeNegative(Player player) {
        for (PotionEffect effect : player.getActivePotionEffects()) {
            if (isNegative(effect.getType())) {
                player.removePotionEffect(effect.getType());
            }
        }
    }

    private void tick(Milk milk) {
        Player player = milk.player;
        int now = Bukkit.getCurrentTick();
        if (!player.isOnline() || player.isDead() || now >= milk.endTick || !isEnabled()) {
            stop(milk);
            return;
        }
        int age = milk.age++;
        Location loc = player.getLocation();
        if (age % particleInterval == 0) {
            ParticleEffect.playAll(milkParticles, loc.clone().add(0, 1, 0));
        }
        if (!actionbar.isEmpty() && age % 10 == 0) {
            player.sendActionBar(MiniMessage.miniMessage().deserialize(actionbar,
                    Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", (milk.endTick - now) / 20.0))));
        }
        if (cropsEnabled && age % cropInterval == 0) {
            growCrops(loc);
        }
        if (splashEnabled && age > 0 && age % splashInterval == 0) {
            splash(player);
        }
    }

    // ── рост культур ─────────────────────────────────────────────────

    private boolean isCrop(Material material) {
        return Tag.CROPS.isTagged(material) || extraCrops.contains(material);
    }

    private void growCrops(Location center) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int dx = -cropRadius; dx <= cropRadius; dx++) {
            for (int dz = -cropRadius; dz <= cropRadius; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    Block block = center.getWorld().getBlockAt(center.getBlockX() + dx, center.getBlockY() + dy,
                            center.getBlockZ() + dz);
                    if (!isCrop(block.getType()) || !(block.getBlockData() instanceof Ageable ageable)
                            || ageable.getAge() >= ageable.getMaximumAge() || random.nextDouble() >= cropChance) {
                        continue;
                    }
                    Ageable grown = (Ageable) ageable.clone();
                    grown.setAge(Math.min(ageable.getMaximumAge(), ageable.getAge() + cropStep));
                    BlockState state = block.getState();
                    state.setBlockData(grown);
                    // через событие роста — плагины защиты/фермы могут запретить
                    BlockGrowEvent event = new BlockGrowEvent(block, state);
                    Bukkit.getPluginManager().callEvent(event);
                    if (event.isCancelled()) {
                        continue;
                    }
                    event.getNewState().update(true, true);
                    ParticleEffect.playAll(cropParticles, block.getLocation().add(0.5, 0.5, 0.5));
                }
            }
        }
    }

    // ── обрызгивание ─────────────────────────────────────────────────

    private void splash(Player owner) {
        boolean any = false;
        for (LivingEntity entity : owner.getLocation().getNearbyLivingEntities(splashRadius)) {
            if (!Targets.isValid(owner, entity) || (respectProtection && !Targets.canHarm(owner, entity))) {
                continue;
            }
            PotionSpec.applyAll(splashEffects, entity);
            ParticleEffect.playAll(splashParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            any = true;
        }
        if (any) {
            SoundEffect.playAll(splashSounds, owner.getLocation());
        }
    }

    // ── защита от негативных эффектов ────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (!blockNegative || !active.containsKey(event.getEntity().getUniqueId())) {
            return;
        }
        PotionEffect effect = event.getNewEffect();
        if (effect != null && isNegative(effect.getType())
                && (event.getAction() == EntityPotionEffectEvent.Action.ADDED
                || event.getAction() == EntityPotionEffectEvent.Action.CHANGED)) {
            event.setCancelled(true);
        }
    }

    private void stop(Milk milk) {
        if (milk.task != null) {
            milk.task.cancel();
        }
        active.remove(milk.player.getUniqueId(), milk);
    }

    private void stop(UUID uuid) {
        Milk milk = active.get(uuid);
        if (milk != null) {
            stop(milk);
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

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (Milk milk : List.copyOf(active.values())) {
            stop(milk);
        }
    }
}
