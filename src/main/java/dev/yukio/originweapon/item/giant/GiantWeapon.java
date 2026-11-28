package dev.yukio.originweapon.item.giant;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Реликвия гиганта (ItemsAdder: gigant_weapon), способность «Землетрясение».
 * <p>
 * ПКМ — удар ногой о землю: гигант получает сопротивление, все существа в радиусе
 * (в том числе в воздухе) отбрасываются от него, получают урон и замедление;
 * близко к центру — дополнительный урон. По земле расходится волна трещин.
 * Урон, отбрасывание и эффекты не действуют там, где PvP / урон мобам запрещён.
 */
public final class GiantWeapon extends AbilityItem {

    public static final String ID = "gigant_weapon";

    private boolean requireOnGround;
    private double radius;
    private double height;
    private boolean affectAirborne;
    private boolean respectProtection;
    private double damage;
    private double centerRadius;
    private double centerBonusDamage;
    private double knockbackHorizontal;
    private double knockbackVertical;
    private boolean knockbackFalloff;
    private List<PotionSpec> targetEffects = List.of();
    private List<PotionSpec> selfEffects = List.of();

    private boolean waveEnabled;
    private double waveSpeed;
    private List<ParticleEffect> waveParticles = List.of();
    private List<ParticleEffect> centerParticles = List.of();
    private List<ParticleEffect> hitParticles = List.of();
    private List<SoundEffect> sounds = List.of();

    private final List<Wave> waves = new ArrayList<>();
    private final NamespacedKey displayKey;

    private boolean blocksEnabled;
    private float liftHeight;
    private double liftFalloff;
    private double liftRandom;
    private double liftTilt;
    private int liftUpTicks;
    private int liftDownTicks;
    private int liftMaxBlocks;
    private double liftSkipCenter;
    private int liftSearch;
    private float liftViewRange;
    /** Яркость копий 0..15; -1 — как у блока над поверхностью (auto). */
    private int liftBrightness;

    public GiantWeapon(OriginWeapon plugin) {
        super(plugin, ID);
        this.displayKey = new NamespacedKey(plugin, "quake_block");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        var log = plugin.getLogger();
        requireOnGround = section.getBoolean("quake.require-on-ground", false);
        radius = Math.max(0.5, section.getDouble("quake.radius", 6));
        height = Math.max(0.5, section.getDouble("quake.height", 4));
        affectAirborne = section.getBoolean("quake.affect-airborne", true);
        respectProtection = section.getBoolean("quake.respect-protection", true);
        damage = Math.max(0, section.getDouble("quake.damage", 6));
        centerRadius = Math.max(0, section.getDouble("quake.center-radius", 2.5));
        centerBonusDamage = Math.max(0, section.getDouble("quake.center-bonus-damage", 4));
        knockbackHorizontal = section.getDouble("quake.knockback.horizontal", 1.2);
        knockbackVertical = section.getDouble("quake.knockback.vertical", 0.5);
        knockbackFalloff = section.getBoolean("quake.knockback.falloff", true);
        ConfigurationSection quake = section.getConfigurationSection("quake");
        targetEffects = quake == null ? List.of() : PotionSpec.parseList(quake, "target-effects", log);
        selfEffects = quake == null ? List.of() : PotionSpec.parseList(quake, "self-effects", log);

        waveEnabled = section.getBoolean("wave.enabled", true);
        waveSpeed = Math.max(0.1, section.getDouble("wave.speed", 0.75));
        blocksEnabled = section.getBoolean("wave.blocks.enabled", true);
        liftHeight = (float) Math.max(0, section.getDouble("wave.blocks.lift", 0.6));
        liftFalloff = Math.clamp(section.getDouble("wave.blocks.lift-falloff", 0.5), 0.0, 1.0);
        liftRandom = Math.max(0, section.getDouble("wave.blocks.random-lift", 0.15));
        liftTilt = Math.max(0, section.getDouble("wave.blocks.tilt-degrees", 10));
        liftUpTicks = Math.max(1, section.getInt("wave.blocks.up-ticks", 3));
        liftDownTicks = Math.max(1, section.getInt("wave.blocks.down-ticks", 5));
        liftMaxBlocks = Math.max(0, section.getInt("wave.blocks.max-blocks", 300));
        liftSkipCenter = Math.max(0, section.getDouble("wave.blocks.skip-center-radius", 1.0));
        liftSearch = Math.max(0, section.getInt("wave.blocks.search-height", 2));
        liftViewRange = (float) Math.max(0.1, section.getDouble("wave.blocks.view-range", 1.0));
        String brightness = section.getString("wave.blocks.brightness", "15").trim();
        if (brightness.equalsIgnoreCase("auto")) {
            liftBrightness = -1;
        } else {
            try {
                liftBrightness = Math.clamp(Integer.parseInt(brightness), 0, 15);
            } catch (NumberFormatException e) {
                plugin.getLogger().warning("items." + ID + ".wave.blocks.brightness: ожидается 0-15 или auto, а не '"
                        + brightness + "' — ставлю 15.");
                liftBrightness = 15;
            }
        }
        ConfigurationSection wave = section.getConfigurationSection("wave");
        waveParticles = wave == null ? List.of() : ParticleEffect.parseList(wave, "particles", log);
        ConfigurationSection fx = section.getConfigurationSection("effects");
        centerParticles = fx == null ? List.of() : ParticleEffect.parseList(fx, "center-particles", log);
        hitParticles = fx == null ? List.of() : ParticleEffect.parseList(fx, "hit-particles", log);
        sounds = fx == null ? List.of() : SoundEffect.parseList(fx, "sounds", log);
    }

    @Override
    @SuppressWarnings("deprecation") // onGround от клиента — достаточно для проверки «стоит на земле»
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        if (requireOnGround && !player.isOnGround()) {
            return false;
        }
        Location center = player.getLocation();
        PotionSpec.applyAll(selfEffects, player);
        ParticleEffect.playAll(centerParticles, center);
        SoundEffect.playAll(sounds, center);
        if (waveEnabled) {
            startWave(center.clone().add(0, 0.1, 0));
        }

        int hits = 0;
        for (LivingEntity entity : center.getNearbyLivingEntities(radius, height)) {
            if (!Targets.isValid(player, entity)) {
                continue;
            }
            double distance = horizontalDistance(center, entity.getLocation());
            if (distance > radius) {
                continue;
            }
            if (!affectAirborne && !entity.isOnGround()) {
                continue;
            }
            if (respectProtection && !Targets.canHarm(player, entity)) {
                continue;
            }
            double amount = damage + (distance <= centerRadius ? centerBonusDamage : 0);
            Targets.damage(player, entity, amount);
            if (entity.isDead()) {
                continue;
            }
            entity.setVelocity(knockback(center, entity.getLocation(), distance));
            PotionSpec.applyAll(targetEffects, entity);
            ParticleEffect.playAll(hitParticles, entity.getLocation().add(0, entity.getHeight() / 2, 0));
            hits++;
        }
        plugin.debug(ID + ": " + player.getName() + " — землетрясение, задето " + hits);
        return true;
    }

    private Vector knockback(Location center, Location target, double distance) {
        Vector dir = new Vector(target.getX() - center.getX(), 0, target.getZ() - center.getZ());
        if (dir.lengthSquared() < 1.0E-4) {
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            dir = new Vector(Math.cos(angle), 0, Math.sin(angle));
        }
        double scale = knockbackFalloff ? 1.0 - 0.5 * Math.min(1.0, distance / radius) : 1.0;
        return dir.normalize().multiply(knockbackHorizontal * scale).setY(knockbackVertical * scale);
    }

    /** Ударная волна: кольцо частиц + «вспучивание» блоков земли по мере прохождения волны. */
    private final class Wave {
        final Location center;
        final List<GroundBlock> pending;
        final List<Lifted> lifted = new ArrayList<>();
        double current = 0.5;
        int nextPending;
        BukkitTask task;

        Wave(Location center, List<GroundBlock> pending) {
            this.center = center;
            this.pending = pending;
        }

        void tick() {
            if (!center.isWorldLoaded()) {
                finish();
                return;
            }
            if (current <= radius) {
                for (ParticleEffect effect : waveParticles) {
                    effect.ring(center, current);
                }
                // блоки, до которых дошла волна
                while (nextPending < pending.size() && pending.get(nextPending).distance() <= current) {
                    GroundBlock ground = pending.get(nextPending++);
                    Lifted l = lift(ground);
                    if (l != null) {
                        lifted.add(l);
                    }
                }
                current += waveSpeed;
            }
            animate();
            if (current > radius && lifted.isEmpty()) {
                finish();
            }
        }

        void animate() {
            Iterator<Lifted> it = lifted.iterator();
            while (it.hasNext()) {
                Lifted l = it.next();
                int age = l.age++;
                if (!l.display.isValid()) {
                    it.remove();
                    continue;
                }
                if (age == 1) {
                    // вверх (интерполяция запускается со следующего тика после появления на клиенте)
                    l.display.setInterpolationDelay(0);
                    l.display.setInterpolationDuration(liftUpTicks);
                    l.display.setTransformation(l.raised);
                } else if (age == 1 + liftUpTicks) {
                    l.display.setInterpolationDelay(0);
                    l.display.setInterpolationDuration(liftDownTicks);
                    l.display.setTransformation(REST);
                } else if (age >= 2 + liftUpTicks + liftDownTicks) {
                    l.display.remove();
                    it.remove();
                }
            }
        }

        void finish() {
            if (task != null) {
                task.cancel();
            }
            lifted.forEach(l -> l.display.remove());
            lifted.clear();
            waves.remove(this);
        }
    }

    private record GroundBlock(Block block, double distance, double dx, double dz) {
    }

    private static final class Lifted {
        final BlockDisplay display;
        final Transformation raised;
        int age;

        Lifted(BlockDisplay display, Transformation raised) {
            this.display = display;
            this.raised = raised;
        }
    }

    /** Положение «в покое» — чуть больше блока, чтобы копия не мерцала, совпадая с настоящим блоком. */
    private static final Transformation REST = new Transformation(
            new Vector3f(-0.002f, -0.002f, -0.002f), new Quaternionf(), new Vector3f(1.004f, 1.004f, 1.004f),
            new Quaternionf());

    private void startWave(Location center) {
        List<GroundBlock> ground = blocksEnabled ? collectGround(center) : List.of();
        Wave wave = new Wave(center, ground);
        waves.add(wave);
        wave.task = Bukkit.getScheduler().runTaskTimer(plugin, wave::tick, 0L, 1L);
    }

    /** Верхние блоки земли в радиусе волны, от ближних к дальним. */
    private List<GroundBlock> collectGround(Location center) {
        World world = center.getWorld();
        List<GroundBlock> result = new ArrayList<>();
        int r = (int) Math.ceil(radius);
        int baseY = center.getBlockY();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double cx = center.getBlockX() + x + 0.5;
                double cz = center.getBlockZ() + z + 0.5;
                double dx = cx - center.getX();
                double dz = cz - center.getZ();
                double distance = Math.sqrt(dx * dx + dz * dz);
                if (distance > radius || distance < liftSkipCenter) {
                    continue;
                }
                Block surface = findSurface(world, center.getBlockX() + x, baseY, center.getBlockZ() + z);
                if (surface != null) {
                    result.add(new GroundBlock(surface, distance, dx, dz));
                }
            }
        }
        result.sort(Comparator.comparingDouble(GroundBlock::distance));
        if (result.size() > liftMaxBlocks) {
            return new ArrayList<>(result.subList(0, liftMaxBlocks));
        }
        return result;
    }

    /** Твёрдый блок с проходимым блоком сверху, около высоты ног (±liftSearch). */
    private @Nullable Block findSurface(World world, int x, int baseY, int z) {
        for (int dy = liftSearch; dy >= -liftSearch; dy--) {
            Block block = world.getBlockAt(x, baseY - 1 + dy, z);
            if (!block.getType().isSolid() || block.isPassable()) {
                continue;
            }
            if (block.getRelative(BlockFace.UP).isPassable()) {
                return block;
            }
        }
        return null;
    }

    private @Nullable Lifted lift(GroundBlock ground) {
        Block block = ground.block();
        if (!block.getType().isSolid()) {
            return null; // блок успели сломать
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double falloff = 1.0 - liftFalloff * Math.min(1.0, ground.distance() / radius);
        float height = (float) Math.max(0, liftHeight * falloff + random.nextDouble(-liftRandom, liftRandom));

        // наклон «от центра»: блок приподнимается и чуть заваливается наружу
        Quaternionf rotation = new Quaternionf();
        if (liftTilt > 0 && ground.distance() > 1.0E-3) {
            float angle = (float) Math.toRadians(liftTilt * falloff + random.nextDouble(-liftTilt, liftTilt) * 0.3);
            // ось ⟂ радиусу: при положительном угле верх блока уходит наружу от центра
            Vector3f axis = new Vector3f((float) ground.dz(), 0, (float) -ground.dx()).normalize();
            rotation.rotateAxis(angle, axis);
        }
        // вращение вокруг центра блока: translation = поднятие + (c - R·c)
        Vector3f c = new Vector3f(0.5f, 0.5f, 0.5f);
        Vector3f rotatedC = rotation.transform(new Vector3f(c));
        Vector3f translation = new Vector3f(c).sub(rotatedC).add(0, height, 0);
        Transformation raised = new Transformation(translation, rotation, new Vector3f(1, 1, 1), new Quaternionf());

        BlockData data = block.getBlockData();
        // копия стоит внутри настоящего блока, где свет 0 — без этого она чёрная
        Display.Brightness light;
        if (liftBrightness >= 0) {
            light = new Display.Brightness(liftBrightness, liftBrightness);
        } else {
            Block above = block.getRelative(BlockFace.UP);
            light = new Display.Brightness(above.getLightFromBlocks(), above.getLightFromSky());
        }
        BlockDisplay display = block.getWorld().spawn(block.getLocation(), BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setBrightness(light);
            d.setPersistent(false);
            d.setTransformation(REST);
            d.setViewRange(liftViewRange);
            d.getPersistentDataContainer().set(displayKey, PersistentDataType.BYTE, (byte) 1);
        });
        return new Lifted(display, raised);
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    @Override
    public void shutdown() {
        for (Wave wave : List.copyOf(waves)) {
            wave.finish();
        }
    }
}
