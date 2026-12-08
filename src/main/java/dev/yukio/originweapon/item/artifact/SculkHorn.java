package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Скалковый рог (ItemsAdder: sculk_horn).
 * <p>
 * ПКМ — гудок рога: игроки (или все существа — настраивается) в радиусе получают тьму,
 * на них частицы тьмы; в каждого летит звуковой удар варда (частицы) и наносит урон.
 * Только по тем, кого можно атаковать (PvP / регионы).
 */
public final class SculkHorn extends AbilityItem {

    public static final String ID = "sculk_horn";

    private double radius;
    private boolean playersOnly;
    private boolean lineOfSight;
    private boolean respectProtection;
    private double damage;
    private List<PotionSpec> effects = List.of();
    private List<SoundEffect> hornSounds = List.of();
    private List<ParticleEffect> hornParticles = List.of();
    private List<ParticleEffect> darkParticles = List.of();
    private double boomSpacing;
    private List<ParticleEffect> boomParticles = List.of();
    private List<SoundEffect> boomSounds = List.of();

    public SculkHorn(OriginWeapon plugin) {
        super(plugin, ID);
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        radius = Math.max(1, section.getDouble("horn.radius", 12));
        playersOnly = section.getBoolean("horn.players-only", true);
        lineOfSight = section.getBoolean("horn.line-of-sight", false);
        respectProtection = section.getBoolean("horn.respect-protection", true);
        damage = Math.max(0, section.getDouble("horn.damage", 4.0));
        effects = readEffects(section, "horn.effects");
        hornSounds = readSounds(section, "horn.sounds");
        hornParticles = readParticles(section, "horn.particles");
        darkParticles = readParticles(section, "horn.target-particles");
        boomSpacing = Math.max(0.3, section.getDouble("sonic-boom.particle-spacing", 1.2));
        boomParticles = readParticles(section, "sonic-boom.particles");
        boomSounds = readSounds(section, "sonic-boom.sounds");
    }

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Location eye = player.getEyeLocation();
        SoundEffect.playAll(hornSounds, player.getLocation());
        ParticleEffect.playAll(hornParticles, eye);
        boolean any = false;
        for (LivingEntity entity : player.getLocation().getNearbyLivingEntities(radius)) {
            if ((playersOnly && !(entity instanceof Player)) || !Targets.isValid(player, entity)) {
                continue;
            }
            if (lineOfSight && !player.hasLineOfSight(entity)) {
                continue;
            }
            if (respectProtection && !Targets.canHarm(player, entity)) {
                continue;
            }
            Location body = entity.getLocation().add(0, entity.getHeight() / 2, 0);
            for (ParticleEffect effect : boomParticles) {
                effect.line(eye.clone().add(eye.getDirection().multiply(0.8)), body, boomSpacing);
            }
            Targets.damage(player, entity, damage);
            if (!entity.isDead()) {
                PotionSpec.applyAll(effects, entity);
                ParticleEffect.playAll(darkParticles, body);
            }
            any = true;
        }
        if (any) {
            SoundEffect.playAll(boomSounds, player.getLocation());
        }
        return true;
    }
}
