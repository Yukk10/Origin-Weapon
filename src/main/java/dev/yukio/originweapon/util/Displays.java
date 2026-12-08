package dev.yukio.originweapon.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jetbrains.annotations.Nullable;

/** Помощники для «летящих моделей» предметов (Item Display) и поиска земли. */
public final class Displays {

    private Displays() {
    }

    /**
     * Стак для показа: модель предмета, которым воспользовались (в т.ч. ItemsAdder),
     * либо запасной материал.
     */
    public static ItemStack displayStack(@Nullable ItemStack used, String fallbackMaterial) {
        if (used != null && !used.isEmpty()) {
            ItemStack copy = used.clone();
            copy.setAmount(1);
            return copy;
        }
        Material material = Material.matchMaterial(fallbackMaterial);
        return ItemStack.of(material != null && material.isItem() ? material : Material.STICK);
    }

    /** Item Display с моделью предмета: не сохраняется в мир, плавно двигается при телепорте. */
    public static ItemDisplay spawnItem(Location at, ItemStack stack, float scale, NamespacedKey tag) {
        return at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(stack);
            d.setPersistent(false);
            d.setTeleportDuration(2);
            d.setBillboard(Display.Billboard.FIXED);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            d.setTransformation(transform(new Quaternionf(), scale));
            d.getPersistentDataContainer().set(tag, PersistentDataType.BYTE, (byte) 1);
        });
    }

    public static Transformation transform(Quaternionf rotation, float scale) {
        return new Transformation(new Vector3f(), rotation, new Vector3f(scale, scale, scale), new Quaternionf());
    }

    /** Высота поверхности под точкой (поиск от y+2 до y-3): твёрдый блок с двумя проходимыми сверху. */
    public static double groundY(World world, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int by = (int) Math.floor(y);
        for (int dy = 2; dy >= -3; dy--) {
            Block block = world.getBlockAt(bx, by + dy - 1, bz);
            Block above = block.getRelative(0, 1, 0);
            if (!block.isPassable() && above.isPassable() && above.getRelative(0, 1, 0).isPassable()) {
                return by + dy;
            }
        }
        return y;
    }
}
