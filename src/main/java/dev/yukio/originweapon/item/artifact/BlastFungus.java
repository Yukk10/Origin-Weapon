package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Displays;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Взрывной гриб (ItemsAdder: blast_fungus).
 * <p>
 * ПКМ — игрок бросает несколько грибов (летит модель самого предмета); каждый катится
 * в своём направлении, отскакивает от стен и взрывается, налетев на существо, либо
 * сам по истечении времени. Взрыв ранит и накладывает эффекты (слепота, замедление) —
 * с учётом защиты регионов.
 */
public final class BlastFungus extends AbilityItem {

    public static final String ID = "blast_fungus";

    private final class Shroom {
        final Player owner;
        final ItemDisplay display;
        final Vector dir;
        final Location pos;
        int age;
        float roll;

        Shroom(Player owner, ItemDisplay display, Vector dir, Location pos) {
            this.owner = owner;
            this.display = display;
            this.dir = dir;
            this.pos = pos;
        }
    }

    private final NamespacedKey displayKey;
    private final List<Shroom> shrooms = new ArrayList<>();
    private BukkitTask task;

    private int count;
    private double spreadDegrees;
    private double speed;
    private int maxTicks;
    private double hitRadius;
    private float scale;
    private String fallbackMaterial = "RED_MUSHROOM";
    private double rollSpeed;
    private List<ParticleEffect> trailParticles = List.of();
    private List<SoundEffect> throwSounds = List.of();

    private double explosionRadius;
    private double damage;
    private boolean respectProtection;
    private List<PotionSpec> effects = List.of();
    private List<ParticleEffect> explosionParticles = List.of();
    private List<SoundEffect> explosionSounds = List.of();

    public BlastFungus(OriginWeapon plugin) {
        super(plugin, ID);
        this.displayKey = new NamespacedKey(plugin, "blast_fungus");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        count = Math.max(1, section.getInt("throw.count", 4));
        spreadDegrees = Math.clamp(section.getDouble("throw.spread-degrees", 140), 0, 360);
        speed = Math.max(0.05, section.getDouble("throw.speed", 0.35));
        maxTicks = Math.max(1, section.getInt("throw.roll-ticks", 60));
        hitRadius = Math.max(0.2, section.getDouble("throw.hit-radius", 0.8));
        scale = (float) Math.max(0.1, section.getDouble("throw.display-scale", 0.7));
        fallbackMaterial = section.getString("throw.fallback-display", "RED_MUSHROOM");
        rollSpeed = section.getDouble("throw.roll-speed", 0.5);
        trailParticles = readParticles(section, "throw.trail-particles");
        throwSounds = readSounds(section, "throw.sounds");

        explosionRadius = Math.max(0.5, section.getDouble("explosion.radius", 2.5));
        damage = Math.max(0, section.getDouble("explosion.damage", 4.0));
        respectProtection = section.getBoolean("explosion.respect-protection", true);
        effects = readEffects(section, "explosion.effects");
        explosionParticles = readParticles(section, "explosion.particles");
        explosionSounds = readSounds(section, "explosion.sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        ItemStack model = Displays.displayStack(stack, fallbackMaterial);
        Location base = player.getLocation();
        double yaw = Math.toRadians(base.getYaw());
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            double offset = Math.toRadians(random.nextDouble(-spreadDegrees / 2, spreadDegrees / 2 + 1.0E-9));
            double a = yaw + offset;
            Vector dir = new Vector(-Math.sin(a), 0, Math.cos(a)).normalize();
            Location pos = base.clone().add(dir.clone().multiply(0.8));
            pos.setY(Displays.groundY(pos.getWorld(), pos.getX(), base.getY(), pos.getZ()) + 0.3);
            ItemDisplay display = Displays.spawnItem(pos, model, scale, displayKey);
            shrooms.add(new Shroom(player, display, dir, pos));
        }
        SoundEffect.playAll(throwSounds, base);
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
        return true;
    }

    private void tick() {
        var it = shrooms.iterator();
        while (it.hasNext()) {
            Shroom s = it.next();
            if (!s.owner.isOnline() || !s.display.isValid() || !isEnabled()
                    || !s.owner.getWorld().equals(s.pos.getWorld())) {
                s.display.remove();
                it.remove();
                continue;
            }
            if (++s.age > maxTicks || hitsSomeone(s)) {
                explode(s);
                it.remove();
                continue;
            }
            move(s);
        }
        if (shrooms.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    private boolean hitsSomeone(Shroom s) {
        for (LivingEntity entity : s.pos.getNearbyLivingEntities(hitRadius)) {
            if (Targets.isValid(s.owner, entity)) {
                return true;
            }
        }
        return false;
    }

    /** Шаг по земле; упёрся в стену — отскок. */
    private void move(Shroom s) {
        World world = s.pos.getWorld();
        Location next = s.pos.clone().add(s.dir.clone().multiply(speed));
        double groundNext = Displays.groundY(world, next.getX(), s.pos.getY() - 0.3, next.getZ());
        if (groundNext - (s.pos.getY() - 0.3) > 1.01) {
            // стена: отражаем по оси, в которую упёрлись
            boolean blockX = Displays.groundY(world, next.getX(), s.pos.getY() - 0.3, s.pos.getZ()) - (s.pos.getY() - 0.3) > 1.01;
            if (blockX) {
                s.dir.setX(-s.dir.getX());
            } else {
                s.dir.setZ(-s.dir.getZ());
            }
            return;
        }
        next.setY(groundNext + 0.3);
        s.pos.setX(next.getX());
        s.pos.setY(next.getY());
        s.pos.setZ(next.getZ());
        s.roll += (float) rollSpeed;
        Vector3f axis = new Vector3f((float) s.dir.getZ(), 0, (float) -s.dir.getX());
        if (axis.lengthSquared() > 1.0E-6f) {
            axis.normalize();
            s.display.setTransformation(Displays.transform(new Quaternionf().rotateAxis(s.roll, axis), scale));
        }
        s.display.teleport(s.pos);
        ParticleEffect.playAll(trailParticles, s.pos);
    }

    private void explode(Shroom s) {
        Location at = s.pos.clone();
        s.display.remove();
        ParticleEffect.playAll(explosionParticles, at);
        SoundEffect.playAll(explosionSounds, at);
        for (LivingEntity entity : at.getNearbyLivingEntities(explosionRadius)) {
            if (!Targets.isValid(s.owner, entity) || (respectProtection && !Targets.canHarm(s.owner, entity))) {
                continue;
            }
            Targets.damage(s.owner, entity, damage);
            if (!entity.isDead()) {
                PotionSpec.applyAll(effects, entity);
            }
        }
    }

    @Override
    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        shrooms.forEach(s -> s.display.remove());
        shrooms.clear();
    }
}
