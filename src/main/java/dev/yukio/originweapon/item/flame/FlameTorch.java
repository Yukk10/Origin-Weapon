package dev.yukio.originweapon.item.flame;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbilityItem;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.util.TriState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Факел пламени (ItemsAdder: flame_weapon).
 * <p>
 * ПКМ — бросок огненной бомбы по взгляду. При попадании: взрыв (частицы, блоки не
 * ломаются), осколки ранят всех рядом, на земле остаётся огненное поле (частицы, без
 * настоящего огня), которое поджигает стоящих в нём. При броске владельца окружает
 * огненная аура на самом теле (визуальный огонь и частицы): подошедших близко или
 * ударивших его отталкивает и поджигает.
 * Урон/поджог — только там, где PvP / урон мобам разрешён.
 */
public final class FlameTorch extends AbilityItem {

    public static final String ID = "flame_weapon";

    private final class FireField {
        final UUID owner;
        final Location center;
        final int endTick;
        BukkitTask task;

        FireField(UUID owner, Location center, int endTick) {
            this.owner = owner;
            this.center = center;
            this.endTick = endTick;
        }
    }

    private final class Aura {
        final Player owner;
        final int endTick;
        final Map<UUID, Integer> lastPush = new HashMap<>();
        int age;
        BukkitTask task;

        Aura(Player owner, int endTick) {
            this.owner = owner;
            this.endTick = endTick;
        }
    }

    private final NamespacedKey bombKey;
    private final NamespacedKey visualFireKey;
    private final Map<UUID, BukkitTask> bombTrails = new HashMap<>();
    private final List<FireField> fields = new ArrayList<>();
    private final Map<UUID, Aura> auras = new HashMap<>();

    // --- бомба ---
    private double bombSpeed;
    private Material bombItem = Material.FIRE_CHARGE;
    private int bombMaxTicks;
    private List<ParticleEffect> trailParticles = List.of();
    private List<SoundEffect> throwSounds = List.of();
    private List<ParticleEffect> impactParticles = List.of();
    private List<SoundEffect> impactSounds = List.of();

    // --- осколки ---
    private double shrapnelRadius;
    private double shrapnelDamage;
    private int shrapnelFireTicks;
    private boolean respectProtection;
    private double shrapnelSpacing;
    private List<ParticleEffect> shrapnelParticles = List.of();

    // --- огненное поле ---
    private boolean fieldEnabled;
    private int fieldDuration;
    private double fieldRadius;
    private double fieldHeight;
    private int fieldInterval;
    private int fieldFireTicks;
    private double fieldDamage;
    private boolean fieldAffectOwner;
    private List<ParticleEffect> fieldParticles = List.of();
    private int fieldSoundInterval;
    private List<SoundEffect> fieldSounds = List.of();

    // --- аура ---
    private boolean auraEnabled;
    private int auraDuration;
    private double auraRadius;
    private int auraCheckInterval;
    private double auraKnockH;
    private double auraKnockV;
    private int auraFireTicks;
    private int auraPushCooldown;
    private List<PotionSpec> auraSelfEffects = List.of();
    private boolean auraVisualFire;
    private int auraParticleInterval;
    private List<ParticleEffect> auraBodyParticles = List.of();
    private List<SoundEffect> auraStartSounds = List.of();
    private List<SoundEffect> auraPushSounds = List.of();

    public FlameTorch(OriginWeapon plugin) {
        super(plugin, ID);
        this.bombKey = new NamespacedKey(plugin, "flame_bomb");
        this.visualFireKey = new NamespacedKey(plugin, "flame_aura_visual_fire");
    }

    @Override
    protected void loadAbility(ConfigurationSection section) {
        bombSpeed = Math.max(0.1, section.getDouble("bomb.speed", 1.3));
        Material item = Material.matchMaterial(section.getString("bomb.item", "FIRE_CHARGE"));
        bombItem = item != null && item.isItem() ? item : Material.FIRE_CHARGE;
        bombMaxTicks = Math.max(10, section.getInt("bomb.max-flight-ticks", 100));
        trailParticles = readParticles(section, "bomb.trail-particles");
        throwSounds = readSounds(section, "bomb.throw-sounds");
        impactParticles = readParticles(section, "bomb.impact-particles");
        impactSounds = readSounds(section, "bomb.impact-sounds");

        shrapnelRadius = Math.max(0, section.getDouble("shrapnel.radius", 3.5));
        shrapnelDamage = Math.max(0, section.getDouble("shrapnel.damage", 5.0));
        shrapnelFireTicks = Math.max(0, section.getInt("shrapnel.fire-ticks", 40));
        respectProtection = section.getBoolean("shrapnel.respect-protection", true);
        shrapnelSpacing = Math.max(0.1, section.getDouble("shrapnel.particle-spacing", 0.3));
        shrapnelParticles = readParticles(section, "shrapnel.particles");

        fieldEnabled = section.getBoolean("fire-field.enabled", true);
        fieldDuration = Math.max(1, section.getInt("fire-field.duration-ticks", 100));
        fieldRadius = Math.max(0.5, section.getDouble("fire-field.radius", 2.5));
        fieldHeight = Math.max(0.5, section.getDouble("fire-field.height", 1.5));
        fieldInterval = Math.max(1, section.getInt("fire-field.check-interval-ticks", 5));
        fieldFireTicks = Math.max(0, section.getInt("fire-field.fire-ticks", 60));
        fieldDamage = Math.max(0, section.getDouble("fire-field.damage", 0.0));
        fieldAffectOwner = section.getBoolean("fire-field.affect-owner", false);
        fieldParticles = readParticles(section, "fire-field.particles");
        fieldSoundInterval = Math.max(1, section.getInt("fire-field.sound-interval-ticks", 20));
        fieldSounds = readSounds(section, "fire-field.sounds");

        auraEnabled = section.getBoolean("aura.enabled", true);
        auraDuration = Math.max(1, section.getInt("aura.duration-ticks", 100));
        auraRadius = Math.max(0.5, section.getDouble("aura.radius", 2.0));
        auraCheckInterval = Math.max(1, section.getInt("aura.check-interval-ticks", 2));
        auraKnockH = section.getDouble("aura.knockback.horizontal", 1.0);
        auraKnockV = section.getDouble("aura.knockback.vertical", 0.3);
        auraFireTicks = Math.max(0, section.getInt("aura.fire-ticks", 60));
        auraPushCooldown = Math.max(1, section.getInt("aura.push-cooldown-ticks", 10));
        auraSelfEffects = readEffects(section, "aura.self-effects");
        auraVisualFire = section.getBoolean("aura.visual-fire", true);
        auraParticleInterval = Math.max(1, section.getInt("aura.particle-interval-ticks", 2));
        auraBodyParticles = readParticles(section, "aura.body-particles");
        auraStartSounds = readSounds(section, "aura.start-sounds");
        auraPushSounds = readSounds(section, "aura.push-sounds");
    }

    // ── бросок ───────────────────────────────────────────────────────

    @Override
    protected boolean activate(Player player, ItemStack stack, EquipmentSlot hand) {
        Vector velocity = player.getEyeLocation().getDirection().multiply(bombSpeed);
        Snowball bomb = player.launchProjectile(Snowball.class, velocity, b -> {
            b.setItem(ItemStack.of(bombItem));
            b.setPersistent(false);
            b.getPersistentDataContainer().set(bombKey, PersistentDataType.STRING, player.getUniqueId().toString());
        });
        SoundEffect.playAll(throwSounds, player.getLocation());
        startTrail(bomb);
        if (auraEnabled) {
            startAura(player);
        }
        return true;
    }

    private void startTrail(Snowball bomb) {
        final int[] age = {0};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!bomb.isValid() || age[0]++ > bombMaxTicks) {
                BukkitTask t = bombTrails.remove(bomb.getUniqueId());
                if (t != null) {
                    t.cancel();
                }
                if (bomb.isValid()) {
                    bomb.remove(); // улетела слишком далеко
                }
                return;
            }
            ParticleEffect.playAll(trailParticles, bomb.getLocation());
        }, 1L, 1L);
        bombTrails.put(bomb.getUniqueId(), task);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBombHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball bomb)) {
            return;
        }
        String ownerId = bomb.getPersistentDataContainer().get(bombKey, PersistentDataType.STRING);
        if (ownerId == null) {
            return;
        }
        BukkitTask trail = bombTrails.remove(bomb.getUniqueId());
        if (trail != null) {
            trail.cancel();
        }
        Player owner = Bukkit.getPlayer(UUID.fromString(ownerId));
        Location at = bomb.getLocation();
        if (event.getHitBlock() != null && event.getHitBlockFace() != null) {
            at.add(event.getHitBlockFace().getDirection().multiply(0.3));
        }
        bomb.remove();
        if (owner == null || !isEnabled() || !owner.getWorld().equals(at.getWorld())) {
            return;
        }
        explode(owner, at);
    }

    private void explode(Player owner, Location at) {
        ParticleEffect.playAll(impactParticles, at);
        SoundEffect.playAll(impactSounds, at);
        if (shrapnelRadius > 0) {
            for (LivingEntity entity : at.getNearbyLivingEntities(shrapnelRadius)) {
                if (!Targets.isValid(owner, entity) || (respectProtection && !Targets.canHarm(owner, entity))) {
                    continue;
                }
                Location body = entity.getLocation().add(0, entity.getHeight() / 2, 0);
                for (ParticleEffect effect : shrapnelParticles) {
                    effect.line(at, body, shrapnelSpacing);
                }
                Targets.damage(owner, entity, shrapnelDamage);
                if (shrapnelFireTicks > 0 && !entity.isDead()) {
                    entity.setFireTicks(Math.max(entity.getFireTicks(), shrapnelFireTicks));
                }
            }
        }
        if (fieldEnabled) {
            startField(owner, at);
        }
    }

    // ── огненное поле ────────────────────────────────────────────────

    private void startField(Player owner, Location at) {
        FireField field = new FireField(owner.getUniqueId(), at.clone(), Bukkit.getCurrentTick() + fieldDuration);
        fields.add(field);
        final int[] age = {0};
        field.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Player p = Bukkit.getPlayer(field.owner);
            if (p == null || Bukkit.getCurrentTick() >= field.endTick || !isEnabled() || !field.center.isWorldLoaded()) {
                stopField(field);
                return;
            }
            ParticleEffect.playAll(fieldParticles, field.center);
            if (age[0] % fieldSoundInterval < fieldInterval) {
                SoundEffect.playAll(fieldSounds, field.center);
            }
            age[0] += fieldInterval;
            for (LivingEntity entity : field.center.getNearbyLivingEntities(fieldRadius, fieldHeight, fieldRadius)) {
                if (entity == p) {
                    if (fieldAffectOwner) {
                        burn(entity, fieldFireTicks);
                    }
                    continue;
                }
                if (!Targets.isValid(p, entity) || (respectProtection && !Targets.canHarm(p, entity))) {
                    continue;
                }
                burn(entity, fieldFireTicks);
                Targets.damage(p, entity, fieldDamage);
            }
        }, 0L, fieldInterval);
    }

    private static void burn(LivingEntity entity, int ticks) {
        if (ticks > 0) {
            entity.setFireTicks(Math.max(entity.getFireTicks(), ticks));
        }
    }

    private void stopField(FireField field) {
        if (field.task != null) {
            field.task.cancel();
        }
        fields.remove(field);
    }

    // ── огненная аура ────────────────────────────────────────────────

    private void startAura(Player owner) {
        Aura old = auras.remove(owner.getUniqueId());
        if (old != null && old.task != null) {
            old.task.cancel();
        }
        Aura aura = new Aura(owner, Bukkit.getCurrentTick() + auraDuration);
        auras.put(owner.getUniqueId(), aura);
        if (auraVisualFire) {
            // огонь на самом теле игрока (без урона); метка в PDC — снять после краша
            owner.setVisualFire(TriState.TRUE);
            owner.getPersistentDataContainer().set(visualFireKey, PersistentDataType.BYTE, (byte) 1);
        }
        PotionSpec.applyAll(auraSelfEffects, owner);
        SoundEffect.playAll(auraStartSounds, owner.getLocation());
        aura.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickAura(aura), 0L, 1L);
    }

    private void tickAura(Aura aura) {
        Player owner = aura.owner;
        if (!owner.isOnline() || owner.isDead() || Bukkit.getCurrentTick() >= aura.endTick || !isEnabled()) {
            stopAura(aura);
            return;
        }
        int age = aura.age++;
        Location center = owner.getLocation();
        if (age % auraParticleInterval == 0) {
            // огонь и дым на теле владельца
            ParticleEffect.playAll(auraBodyParticles, center.clone().add(0, owner.getHeight() / 2, 0));
        }
        if (age % auraCheckInterval != 0) {
            return;
        }
        for (LivingEntity entity : center.getNearbyLivingEntities(auraRadius, 2.0, auraRadius)) {
            push(aura, entity);
        }
    }

    /** Оттолкнуть и поджечь, если можно; не чаще раза в push-cooldown-ticks для одной цели. */
    private void push(Aura aura, LivingEntity entity) {
        Player owner = aura.owner;
        if (!Targets.isValid(owner, entity)) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        Integer last = aura.lastPush.get(entity.getUniqueId());
        if (last != null && now - last < auraPushCooldown) {
            return;
        }
        if (respectProtection && !Targets.canHarm(owner, entity)) {
            return;
        }
        aura.lastPush.put(entity.getUniqueId(), now);
        Vector dir = entity.getLocation().toVector().subtract(owner.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 1.0E-4) {
            dir = owner.getLocation().getDirection().setY(0);
        }
        if (dir.lengthSquared() > 1.0E-4) {
            entity.setVelocity(dir.normalize().multiply(auraKnockH).setY(auraKnockV));
        }
        burn(entity, auraFireTicks);
        SoundEffect.playAll(auraPushSounds, entity.getLocation());
    }

    /** Ударивший владельца с аурой — отлетает и загорается. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerHit(EntityDamageByEntityEvent event) {
        if (Targets.isSynthetic() || !(event.getEntity() instanceof Player owner)) {
            return;
        }
        Aura aura = auras.get(owner.getUniqueId());
        LivingEntity attacker = Targets.attacker(event.getDamager());
        if (aura == null || attacker == null || attacker == owner) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (auras.get(owner.getUniqueId()) == aura && attacker.isValid()) {
                aura.lastPush.remove(attacker.getUniqueId());
                push(aura, attacker);
            }
        });
    }

    private void stopAura(Aura aura) {
        if (aura.task != null) {
            aura.task.cancel();
        }
        auras.remove(aura.owner.getUniqueId(), aura);
        clearVisualFire(aura.owner);
    }

    private void clearVisualFire(Player player) {
        if (player.getPersistentDataContainer().has(visualFireKey)) {
            player.setVisualFire(TriState.NOT_SET);
            player.getPersistentDataContainer().remove(visualFireKey);
        }
    }

    /** Визуальный огонь остался после краша — снять при входе. */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!auras.containsKey(event.getPlayer().getUniqueId())) {
            clearVisualFire(event.getPlayer());
        }
    }

    private void stopAura(UUID owner) {
        Aura aura = auras.get(owner);
        if (aura != null) {
            stopAura(aura);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stopAura(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        stopAura(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stopAura(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        bombTrails.values().forEach(BukkitTask::cancel);
        bombTrails.clear();
        for (FireField field : List.copyOf(fields)) {
            stopField(field);
        }
        for (Aura aura : List.copyOf(auras.values())) {
            stopAura(aura);
        }
    }
}
