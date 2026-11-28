package dev.yukio.originweapon.effect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Одна запись частиц из конфига.
 * <pre>
 * - type: CLOUD     # id частицы (CLOUD, POOF, SNOWFLAKE, BLOCK, DUST, minecraft:gust ...)
 *   shape: RING     # POINT — облако в точке, RING — кольцо, разлетающееся наружу
 *   count: 16       # кол-во частиц (для RING — точек на кольце)
 *   radius: 0.6     # радиус кольца (только RING)
 *   offset-x: 0.3   # разброс (POINT)
 *   offset-y: 0.05
 *   offset-z: 0.3
 *   speed: 0.05     # скорость частиц
 *   # доп. данные — только для частиц, которым они нужны:
 *   block: ground   # BLOCK / BLOCK_CRUMBLE / FALLING_DUST / BLOCK_MARKER / DUST_PILLAR:
 *                   #   ground — блок под точкой, либо материал (ICE, STONE ...)
 *   color: "#9fe3ff" # DUST / DUST_COLOR_TRANSITION / ENTITY_EFFECT ...
 *   to-color: "#ffffff" # DUST_COLOR_TRANSITION
 *   size: 1.0       # размер DUST
 *   item: SNOWBALL  # ITEM
 * </pre>
 */
public final class ParticleEffect {

    public enum Shape { POINT, RING }

    private final Particle particle;
    private final @Nullable Object data;
    private final boolean groundBlock;
    private final Shape shape;
    private final int count;
    private final double radius;
    private final double offsetX;
    private final double offsetY;
    private final double offsetZ;
    private final double speed;

    private ParticleEffect(Particle particle, @Nullable Object data, boolean groundBlock, Shape shape, int count,
                           double radius, double offsetX, double offsetY, double offsetZ, double speed) {
        this.particle = particle;
        this.data = data;
        this.groundBlock = groundBlock;
        this.shape = shape;
        this.count = count;
        this.radius = radius;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
        this.speed = speed;
    }

    /** Проиграть эффект в точке с учётом shape. */
    public void play(Location at) {
        World world = at.getWorld();
        if (world == null || count <= 0) {
            return;
        }
        Object resolved = resolveData(at);
        if (groundBlock && resolved == null) {
            return;
        }
        if (shape == Shape.POINT) {
            spawn(world, at.getX(), at.getY(), at.getZ(), count, offsetX, offsetY, offsetZ, resolved);
            return;
        }
        ring(world, at.getX(), at.getY(), at.getZ(), radius, resolved);
    }

    /** Кольцо заданного радиуса (игнорирует shape/radius из конфига). */
    public void ring(Location center, double ringRadius) {
        World world = center.getWorld();
        if (world == null || count <= 0) {
            return;
        }
        if (!groundBlock) {
            ring(world, center.getX(), center.getY(), center.getZ(), ringRadius, data);
            return;
        }
        // для блочных частиц — блок под каждой точкой кольца
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);
            Location point = new Location(world, center.getX() + dx * ringRadius, center.getY(), center.getZ() + dz * ringRadius);
            Object block = resolveData(point);
            if (block != null) {
                spawn(world, point.getX(), point.getY(), point.getZ(), 0, dx, 0.2, dz, block);
            }
        }
    }

    /** Линия частиц от from до to, точка каждые spacing блоков (каждая точка — как POINT). */
    public void line(Location from, Location to, double spacing) {
        World world = from.getWorld();
        if (world == null || count <= 0 || !world.equals(to.getWorld())) {
            return;
        }
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int points = Math.max(1, (int) Math.ceil(length / Math.max(0.05, spacing)));
        for (int i = 0; i <= points; i++) {
            double t = (double) i / points;
            double x = from.getX() + dx * t;
            double y = from.getY() + dy * t;
            double z = from.getZ() + dz * t;
            Object resolved = groundBlock ? resolveData(new Location(world, x, y, z)) : data;
            if (groundBlock && resolved == null) {
                continue;
            }
            spawn(world, x, y, z, count, offsetX, offsetY, offsetZ, resolved);
        }
    }

    private void ring(World world, double cx, double cy, double cz, double ringRadius, @Nullable Object resolved) {
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);
            // count = 0 → offset задаёт направление движения, speed — его скорость
            spawn(world, cx + dx * ringRadius, cy, cz + dz * ringRadius, 0, dx, 0, dz, resolved);
        }
    }

    private void spawn(World world, double x, double y, double z, int amount,
                       double ox, double oy, double oz, @Nullable Object resolved) {
        world.spawnParticle(particle, x, y, z, amount, ox, oy, oz, speed, resolved);
    }

    private @Nullable Object resolveData(Location at) {
        if (!groundBlock) {
            return data;
        }
        Block block = at.getBlock();
        if (block.isPassable()) {
            block = block.getRelative(BlockFace.DOWN);
        }
        return block.getType().isAir() || block.isLiquid() ? null : block.getBlockData();
    }

    // ── чтение из конфига ───────────────────────────────────────────

    /** Прочитать список частиц (path — путь к списку внутри section). */
    public static List<ParticleEffect> parseList(ConfigurationSection section, String path, Logger logger) {
        List<ParticleEffect> result = new ArrayList<>();
        String where = section.getCurrentPath() + "." + path;
        for (Map<?, ?> raw : section.getMapList(path)) {
            MemoryConfiguration entry = new MemoryConfiguration();
            raw.forEach((k, v) -> entry.set(String.valueOf(k), v));
            ParticleEffect effect = parse(entry, where, logger);
            if (effect != null) {
                result.add(effect);
            }
        }
        return List.copyOf(result);
    }

    private static @Nullable ParticleEffect parse(ConfigurationSection entry, String where, Logger logger) {
        String type = entry.getString("type", "");
        NamespacedKey key = NamespacedKey.fromString(type.toLowerCase(Locale.ROOT));
        Particle particle = key == null ? null : Registry.PARTICLE_TYPE.get(key);
        if (particle == null) {
            logger.warning(where + ": неизвестная частица '" + type + "', пропускаю.");
            return null;
        }

        Object data = null;
        boolean ground = false;
        Class<?> dataType = particle.getDataType();
        try {
            if (dataType == Void.class) {
                data = null;
            } else if (dataType == BlockData.class) {
                String block = entry.getString("block", "ground");
                if (block.equalsIgnoreCase("ground")) {
                    ground = true;
                } else {
                    Material material = Material.matchMaterial(block);
                    if (material == null || !material.isBlock()) {
                        throw new IllegalArgumentException("неизвестный блок '" + block + "'");
                    }
                    data = material.createBlockData();
                }
            } else if (dataType == Particle.DustOptions.class) {
                data = new Particle.DustOptions(color(entry.getString("color", "#ffffff")),
                        (float) entry.getDouble("size", 1.0));
            } else if (dataType == Particle.DustTransition.class) {
                data = new Particle.DustTransition(color(entry.getString("color", "#ffffff")),
                        color(entry.getString("to-color", "#ffffff")), (float) entry.getDouble("size", 1.0));
            } else if (dataType == Color.class) {
                data = color(entry.getString("color", "#ffffff"));
            } else if (dataType == ItemStack.class) {
                Material material = Material.matchMaterial(entry.getString("item", "SNOWBALL"));
                if (material == null || !material.isItem()) {
                    throw new IllegalArgumentException("неизвестный предмет '" + entry.getString("item") + "'");
                }
                data = ItemStack.of(material);
            } else if (dataType == Float.class) {
                data = (float) entry.getDouble("value", 0.0);
            } else if (dataType == Integer.class) {
                data = entry.getInt("value", 0);
            } else {
                logger.warning(where + ": частица '" + type + "' требует данные, которые не поддерживаются, пропускаю.");
                return null;
            }
        } catch (IllegalArgumentException e) {
            logger.warning(where + ": частица '" + type + "': " + e.getMessage() + ", пропускаю.");
            return null;
        }

        Shape shape;
        try {
            shape = Shape.valueOf(entry.getString("shape", "POINT").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            logger.warning(where + ": неизвестная форма '" + entry.getString("shape") + "', использую POINT.");
            shape = Shape.POINT;
        }
        return new ParticleEffect(particle, data, ground, shape,
                Math.max(0, entry.getInt("count", 10)),
                entry.getDouble("radius", 0.6),
                entry.getDouble("offset-x", 0.3),
                entry.getDouble("offset-y", 0.05),
                entry.getDouble("offset-z", 0.3),
                entry.getDouble("speed", 0.05));
    }

    /** "#RRGGBB" или "R,G,B". */
    private static Color color(String raw) {
        String s = raw.trim();
        if (s.startsWith("#")) {
            s = s.substring(1);
        }
        if (s.contains(",")) {
            String[] parts = s.split(",");
            if (parts.length != 3) {
                throw new IllegalArgumentException("неверный цвет '" + raw + "'");
            }
            return Color.fromRGB(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
        }
        if (s.length() != 6) {
            throw new IllegalArgumentException("неверный цвет '" + raw + "'");
        }
        return Color.fromRGB(Integer.parseInt(s, 16));
    }

    /** Проиграть все эффекты списка. */
    public static void playAll(List<ParticleEffect> effects, Location at) {
        for (ParticleEffect effect : effects) {
            effect.play(at);
        }
    }
}
