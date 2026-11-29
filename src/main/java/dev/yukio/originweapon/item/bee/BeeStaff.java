package dev.yukio.originweapon.item.bee;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import dev.yukio.originweapon.util.MeleeHits;
import dev.yukio.originweapon.util.Targets;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Bee;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Пчелиный посох (ItemsAdder: bee_weapon).
 * <p>
 * Удар (ЛКМ, с КД): цель покрывается мёдом (сильное замедление и др. эффекты), на неё
 * налетают пчёлы — жалят один раз и исчезают. Владельца окружают маленькие пчёлки
 * и лечат его (регенерация). Срабатывает только при разрешённом ударе (PvP/регионы).
 */
public final class BeeStaff extends AbstractOriginItem implements Listener {

    public static final String ID = "bee_weapon";

    private final NamespacedKey attackBeeKey;
    private final NamespacedKey guardBeeKey;

    /** Пчёлы-атакующие: пчела → цель. */
    private final Map<UUID, UUID> beeTargets = new HashMap<>();
    private final Map<UUID, Bee> attackBees = new HashMap<>();
    private final Map<UUID, Guard> guards = new HashMap<>();
    private final List<BukkitTask> tasks = new ArrayList<>();

    private final class Guard {
        final Player owner;
        final List<Bee> bees;
        final int endTick;
        double angle;
        BukkitTask task;

        Guard(Player owner, List<Bee> bees, int endTick) {
            this.owner = owner;
            this.bees = bees;
            this.endTick = endTick;
        }
    }

    // --- настройки ---
    private int cooldownTicks;
    private boolean cooldownOnItem;
    private String cooldownMessage = "";
    private float minCharge;

    private List<PotionSpec> targetEffects = List.of();
    private int honeyTicks;
    private int honeyInterval;
    private List<ParticleEffect> honeyParticles = List.of();
    private List<SoundEffect> hitSounds = List.of();

    private int attackCount;
    private double attackSpawnRadius;
    private double attackDamage;
    private int attackLifetime;
    private boolean dieAfterSting;
    private List<ParticleEffect> beeVanishParticles = List.of();

    private boolean guardEnabled;
    private int guardCount;
    private int guardDuration;
    private double guardRadius;
    private double guardHeight;
    private double guardSpeed;
    private List<PotionSpec> ownerEffects = List.of();
    private int guardParticleInterval;
    private List<ParticleEffect> guardParticles = List.of();
    private List<SoundEffect> guardSounds = List.of();

    public BeeStaff(OriginWeapon plugin) {
        super(plugin, ID);
        this.attackBeeKey = new NamespacedKey(plugin, "staff_attack_bee");
        this.guardBeeKey = new NamespacedKey(plugin, "staff_guard_bee");
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        cooldownTicks = Math.max(0, section.getInt("hit.cooldown-ticks", 300));
        cooldownOnItem = section.getBoolean("hit.cooldown-on-item", true);
        cooldownMessage = section.getString("hit.cooldown-message", "");
        minCharge = (float) Math.clamp(section.getDouble("hit.min-attack-charge", 0.0), 0.0, 1.0);
        targetEffects = readEffects(section, "hit.target-effects");
        honeyTicks = Math.max(0, section.getInt("hit.honey-ticks", 80));
        honeyInterval = Math.max(1, section.getInt("hit.honey-interval-ticks", 5));
        honeyParticles = readParticles(section, "hit.honey-particles");
        hitSounds = readSounds(section, "hit.sounds");

        attackCount = Math.max(0, section.getInt("attack-bees.count", 3));
        attackSpawnRadius = Math.max(0, section.getDouble("attack-bees.spawn-radius", 1.5));
        attackDamage = Math.max(0, section.getDouble("attack-bees.damage", 2.0));
        attackLifetime = Math.max(20, section.getInt("attack-bees.lifetime-ticks", 200));
        dieAfterSting = section.getBoolean("attack-bees.die-after-sting", true);
        beeVanishParticles = readParticles(section, "attack-bees.vanish-particles");

        guardEnabled = section.getBoolean("guard-bees.enabled", true);
        guardCount = Math.max(0, section.getInt("guard-bees.count", 3));
        guardDuration = Math.max(1, section.getInt("guard-bees.duration-ticks", 100));
        guardRadius = Math.max(0.3, section.getDouble("guard-bees.radius", 1.2));
        guardHeight = section.getDouble("guard-bees.height", 1.0);
        guardSpeed = section.getDouble("guard-bees.speed", 0.15);
        ownerEffects = readEffects(section, "guard-bees.owner-effects");
        guardParticleInterval = Math.max(1, section.getInt("guard-bees.particle-interval-ticks", 20));
        guardParticles = readParticles(section, "guard-bees.particles");
        guardSounds = readSounds(section, "guard-bees.sounds");
    }

    // ── удар ─────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!isEnabled()) {
            return;
        }
        Player player = MeleeHits.meleeAttacker(event);
        if (player == null || !(event.getEntity() instanceof LivingEntity target)
                || !matches(player.getInventory().getItemInMainHand()) || !hasPermission(player)
                || !Targets.isValid(player, target)) {
            return;
        }
        if (plugin.melee().charge(player) < minCharge) {
            return;
        }
        int left = plugin.cooldowns().remaining(player, ID);
        if (left > 0) {
            if (!cooldownMessage.isEmpty()) {
                player.sendActionBar(MiniMessage.miniMessage().deserialize(cooldownMessage,
                        Placeholder.unparsed("time", String.format(Locale.ROOT, "%.1f", left / 20.0))));
            }
            return;
        }
        plugin.cooldowns().start(player, ID, cooldownTicks, cooldownOnItem,
                player.getInventory().getItem(EquipmentSlot.HAND));

        // эффекты после урона (на следующем тике, чтобы не перебить ванильные)
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (target.isValid() && !target.isDead()) {
                PotionSpec.applyAll(targetEffects, target);
            }
        });
        SoundEffect.playAll(hitSounds, target.getLocation());
        startHoney(target);
        spawnAttackBees(player, target);
        if (guardEnabled) {
            startGuard(player);
        }
    }

    private void startHoney(LivingEntity target) {
        if (honeyTicks <= 0 || honeyParticles.isEmpty()) {
            return;
        }
        final int[] age = {0};
        final BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!target.isValid() || target.isDead() || age[0] > honeyTicks) {
                holder[0].cancel();
                tasks.remove(holder[0]);
                return;
            }
            ParticleEffect.playAll(honeyParticles, target.getLocation().add(0, target.getHeight() * 0.6, 0));
            age[0] += honeyInterval;
        }, 0L, honeyInterval);
        tasks.add(holder[0]);
    }

    // ── пчёлы-атакующие ──────────────────────────────────────────────

    private void spawnAttackBees(Player owner, LivingEntity target) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < attackCount; i++) {
            double angle = random.nextDouble(Math.PI * 2);
            Location at = target.getLocation().add(Math.cos(angle) * attackSpawnRadius,
                    target.getHeight() + 0.3, Math.sin(angle) * attackSpawnRadius);
            Bee bee = at.getWorld().spawn(at, Bee.class, b -> {
                b.setPersistent(false);
                b.setCannotEnterHiveTicks(Integer.MAX_VALUE);
                b.setAnger(attackLifetime);
                b.setTarget(target);
                b.getPersistentDataContainer().set(attackBeeKey, PersistentDataType.STRING, owner.getUniqueId().toString());
            });
            beeTargets.put(bee.getUniqueId(), target.getUniqueId());
            attackBees.put(bee.getUniqueId(), bee);
            BukkitTask expire = Bukkit.getScheduler().runTaskLater(plugin, () -> vanish(bee), attackLifetime);
            tasks.add(expire);
        }
    }

    private void vanish(Bee bee) {
        beeTargets.remove(bee.getUniqueId());
        attackBees.remove(bee.getUniqueId());
        if (bee.isValid()) {
            ParticleEffect.playAll(beeVanishParticles, bee.getLocation());
            bee.remove();
        }
    }

    /** Пчела посоха атакует только свою цель. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBeeTarget(EntityTargetEvent event) {
        UUID target = beeTargets.get(event.getEntity().getUniqueId());
        if (target == null) {
            if (event.getEntity().getPersistentDataContainer().has(guardBeeKey)) {
                event.setCancelled(true); // пчёлки-охранники никого не атакуют
            }
            return;
        }
        Entity newTarget = event.getTarget();
        if (newTarget == null || !newTarget.getUniqueId().equals(target)) {
            event.setCancelled(true);
        }
    }

    /** Урон пчелы посоха — из конфига; ужалив, пчела исчезает. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBeeSting(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Bee bee)) {
            return;
        }
        UUID target = beeTargets.get(bee.getUniqueId());
        if (target == null) {
            return;
        }
        if (!target.equals(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        event.setDamage(attackDamage);
        if (dieAfterSting) {
            Bukkit.getScheduler().runTask(plugin, () -> vanish(bee));
        }
    }

    /** Пчёлки-охранники неуязвимы. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGuardDamaged(EntityDamageEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(guardBeeKey)) {
            event.setCancelled(true);
        }
    }

    // ── пчёлки-охранники ─────────────────────────────────────────────

    private void startGuard(Player owner) {
        Guard old = guards.remove(owner.getUniqueId());
        if (old != null) {
            stopGuard(old);
        }
        PotionSpec.applyAll(ownerEffects, owner);
        SoundEffect.playAll(guardSounds, owner.getLocation());
        List<Bee> bees = new ArrayList<>();
        for (int i = 0; i < guardCount; i++) {
            Bee bee = owner.getWorld().spawn(owner.getLocation().add(0, guardHeight, 0), Bee.class, b -> {
                b.setBaby();
                b.setAgeLock(true);
                b.setAI(false);
                b.setGravity(false);
                b.setSilent(true);
                b.setInvulnerable(true);
                b.setCollidable(false);
                b.setPersistent(false);
                b.getPersistentDataContainer().set(guardBeeKey, PersistentDataType.BYTE, (byte) 1);
            });
            bees.add(bee);
        }
        Guard guard = new Guard(owner, bees, Bukkit.getCurrentTick() + guardDuration);
        guards.put(owner.getUniqueId(), guard);
        guard.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickGuard(guard), 0L, 1L);
    }

    private void tickGuard(Guard guard) {
        Player owner = guard.owner;
        int now = Bukkit.getCurrentTick();
        if (!owner.isOnline() || owner.isDead() || now >= guard.endTick || !isEnabled()) {
            guards.remove(owner.getUniqueId(), guard);
            stopGuard(guard);
            return;
        }
        guard.angle += guardSpeed;
        Location base = owner.getLocation();
        int n = guard.bees.size();
        for (int i = 0; i < n; i++) {
            Bee bee = guard.bees.get(i);
            if (!bee.isValid()) {
                continue;
            }
            double a = guard.angle + 2 * Math.PI * i / n;
            Location at = base.clone().add(Math.cos(a) * guardRadius, guardHeight + Math.sin(guard.angle * 2 + i) * 0.15,
                    Math.sin(a) * guardRadius);
            at.setYaw((float) Math.toDegrees(a) + 180f);
            if (!bee.getWorld().equals(at.getWorld())) {
                bee.remove();
                continue;
            }
            bee.teleport(at);
        }
        if ((guard.endTick - now) % guardParticleInterval == 0) {
            ParticleEffect.playAll(guardParticles, base.clone().add(0, guardHeight, 0));
        }
    }

    private void stopGuard(Guard guard) {
        if (guard.task != null) {
            guard.task.cancel();
        }
        for (Bee bee : guard.bees) {
            if (bee.isValid()) {
                ParticleEffect.playAll(beeVanishParticles, bee.getLocation());
                bee.remove();
            }
        }
    }

    private void stopGuard(UUID owner) {
        Guard guard = guards.remove(owner);
        if (guard != null) {
            stopGuard(guard);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stopGuard(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        stopGuard(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stopGuard(event.getPlayer().getUniqueId());
    }

    @Override
    public void shutdown() {
        for (UUID owner : List.copyOf(guards.keySet())) {
            stopGuard(owner);
        }
        for (Bee bee : List.copyOf(attackBees.values())) {
            vanish(bee);
        }
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }
}
