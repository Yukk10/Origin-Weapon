package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Displays;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Тотем регенерации (ItemsAdder: totem_of_regeneration).
 * <p>
 * ПКМ — игрок бросает тотем себе под ноги (летит модель самого предмета), тотем
 * создаёт поле: стоящие в нём игроки периодически получают регенерацию.
 * Красные частицы и сердца, звуки броска, действия и окончания.
 */
public final class RegenTotem extends AbilityItem {

    public static final String ID = "totem_of_regeneration";

    private final class Field {
        final UUID owner;
        final ItemDisplay display;
        final Location from;
        final Location center;
        final int endTick;
        int age;
        BukkitTask task;

        Field(UUID owner, ItemDisplay display, Location from, Location center, int endTick) {
            this.owner = owner;
            this.display = display;
            this.from = from;
            this.center = center;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey displayKey;
    private final List<Field> fields = new ArrayList<>();

    private int throwTicks;
    private float scale;
    private String fallbackMaterial = "TOTEM_OF_UNDYING";
    private List<SoundEffect> throwSounds = List.of();

    private int duration;
    private double radius;
    private int interval;
    private boolean ownerOnly;
    private boolean affectMobs;
    private List<PotionSpec> effects = List.of();
    private double spinSpeed;
    private int particleInterval;
    private List<ParticleEffect> ringParticles = List.of();
    private List<ParticleEffect> fieldParticles = List.of();
    private List<ParticleEffect> healParticles = List.of();
    private List<SoundEffect> landSounds = List.of();
    private int loopSoundInterval;
    private List<SoundEffect> loopSounds = List.of();
    private List<SoundEffect> endSounds = List.of();
    private List<ParticleEffect> endParticles = List.of();

    public RegenTotem(OriginWeapon plugin) {
        super(plugin, ID);
        this.displayKey = new NamespacedKey(plugin, "regen_totem");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        throwTicks = Math.max(1, section.getInt("throw.flight-ticks", 10));
        scale = (float) Math.max(0.1, section.getDouble("throw.display-scale", 0.8));
        fallbackMaterial = section.getString("throw.fallback-display", "TOTEM_OF_UNDYING");
        throwSounds = readSounds(section, "throw.sounds");

        duration = Math.max(1, section.getInt("field.duration-ticks", 200));
        radius = Math.max(0.5, section.getDouble("field.radius", 4));
        interval = Math.max(1, section.getInt("field.interval-ticks", 20));
        ownerOnly = section.getBoolean("field.owner-only", false);
        affectMobs = section.getBoolean("field.affect-mobs", false);
        effects = readEffects(section, "field.effects");
        spinSpeed = section.getDouble("field.spin-speed", 0.08);
        particleInterval = Math.max(1, section.getInt("field.particle-interval-ticks", 4));
        ringParticles = readParticles(section, "field.ring-particles");
        fieldParticles = readParticles(section, "field.particles");
        healParticles = readParticles(section, "field.heal-particles");
        landSounds = readSounds(section, "field.start-sounds");
        loopSoundInterval = Math.max(1, section.getInt("field.loop-sound-interval-ticks", 40));
        loopSounds = readSounds(section, "field.loop-sounds");
        endSounds = readSounds(section, "field.end-sounds");
        endParticles = readParticles(section, "field.end-particles");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        ItemStack model = Displays.displayStack(stack, fallbackMaterial);
        Location eye = player.getEyeLocation();
        Location from = eye.clone().subtract(0, 0.4, 0).add(eye.getDirection().setY(0).normalize().multiply(0.5));
        Location ground = player.getLocation().add(player.getLocation().getDirection().setY(0).normalize().multiply(0.8));
        ground.setY(Displays.groundY(ground.getWorld(), ground.getX(), player.getLocation().getY(), ground.getZ()));
        ItemDisplay display = Displays.spawnItem(from, model, scale, displayKey);
        Field field = new Field(player.getUniqueId(), display, from, ground.add(0, 0.5 * scale, 0),
                Bukkit.getCurrentTick() + throwTicks + duration);
        fields.add(field);
        SoundEffect.playAll(throwSounds, player.getLocation());
        field.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(field), 1L, 1L);
        return true;
    }

    private void tick(Field f) {
        if (!f.display.isValid() || !isEnabled() || !f.center.isWorldLoaded()
                || Bukkit.getCurrentTick() >= f.endTick || Bukkit.getPlayer(f.owner) == null) {
            stop(f, true);
            return;
        }
        int age = ++f.age;
        if (age <= throwTicks) {
            // полёт к земле по дуге
            double t = (double) age / throwTicks;
            Vector delta = f.center.toVector().subtract(f.from.toVector());
            Location pos = f.from.clone().add(delta.multiply(t)).add(0, Math.sin(Math.PI * t) * 0.6, 0);
            f.display.teleport(pos);
            if (age == throwTicks) {
                SoundEffect.playAll(landSounds, f.center);
            }
            return;
        }
        int fieldAge = age - throwTicks;
        f.display.setTransformation(Displays.transform(new Quaternionf().rotateY((float) (fieldAge * spinSpeed)), scale));
        if (fieldAge % particleInterval == 0) {
            Location ground = f.center.clone().subtract(0, 0.4, 0);
            for (ParticleEffect effect : ringParticles) {
                effect.ring(ground, radius);
            }
            ParticleEffect.playAll(fieldParticles, ground);
        }
        if (fieldAge % loopSoundInterval == 0) {
            SoundEffect.playAll(loopSounds, f.center);
        }
        if ((fieldAge - 1) % interval != 0) {
            return;
        }
        for (LivingEntity entity : f.center.getNearbyLivingEntities(radius, 2.0, radius)) {
            boolean isOwner = entity.getUniqueId().equals(f.owner);
            if (ownerOnly ? !isOwner : !(entity instanceof Player || affectMobs)) {
                continue;
            }
            if (entity.isDead()) {
                continue;
            }
            PotionSpec.applyAll(effects, entity);
            ParticleEffect.playAll(healParticles, entity.getLocation().add(0, entity.getHeight() + 0.2, 0));
        }
    }

    private void stop(Field f, boolean effects) {
        if (f.task != null) {
            f.task.cancel();
        }
        fields.remove(f);
        if (effects && f.center.isWorldLoaded()) {
            ParticleEffect.playAll(endParticles, f.center);
            SoundEffect.playAll(endSounds, f.center);
        }
        f.display.remove();
    }

    @Override
    public void shutdown() {
        for (Field f : List.copyOf(fields)) {
            stop(f, false);
        }
    }
}
