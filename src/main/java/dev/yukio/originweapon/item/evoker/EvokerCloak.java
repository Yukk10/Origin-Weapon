package dev.yukio.originweapon.item.evoker;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.effect.ParticleEffect;
import dev.yukio.originweapon.effect.PotionSpec;
import dev.yukio.originweapon.effect.SoundEffect;
import dev.yukio.originweapon.item.AbstractOriginItem;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Мантия невидимки (ItemsAdder: evoker_weapon).
 * <p>
 * Пока мантия надета — игроку выдаются эффекты (по умолчанию невидимость).
 * Эффекты выдаются короткими «порциями» и продлеваются, пока мантия на игроке:
 * снял мантию / вышел / плагин выключен — эффект сам закончится через пару секунд,
 * бесконечным он не останется. Частицы при надевании ограничены по частоте (анти-спам).
 * <p>
 * Когда игрока в мантии бьют, с шансом из мантии вылезают клыки заклинателя и
 * кусают атакующего (только его, с учётом защиты регионов).
 */
public final class EvokerCloak extends AbstractOriginItem implements Listener {

    public static final String ID = "evoker_weapon";

    private final NamespacedKey fangTargetKey;
    private final Set<UUID> wearing = new HashSet<>();
    private final Map<UUID, Integer> lastFxTick = new HashMap<>();
    private final Map<UUID, Integer> lastCounterTick = new HashMap<>();
    private @Nullable BukkitTask refreshTask;

    // --- настройки ---
    private EquipmentSlot slot = EquipmentSlot.HEAD;
    private List<PotionSpec> wearEffects = List.of();
    private int refreshInterval;
    private int fxCooldown;
    private List<ParticleEffect> equipParticles = List.of();
    private List<SoundEffect> equipSounds = List.of();
    private List<ParticleEffect> unequipParticles = List.of();
    private List<SoundEffect> unequipSounds = List.of();

    private boolean counterEnabled;
    private double counterChance;
    private int counterCooldown;
    private boolean counterRespectProtection;
    private int fangsCount;
    private double fangsSpread;
    private int fangsDelay;
    private double fangsDamage;
    private List<ParticleEffect> counterParticles = List.of();
    private List<SoundEffect> counterSounds = List.of();

    public EvokerCloak(OriginWeapon plugin) {
        super(plugin, ID);
        this.fangTargetKey = new NamespacedKey(plugin, "cloak_fang_target");
    }

    @Override
    protected void loadSettings(ConfigurationSection section) {
        String slotName = section.getString("slot", "HEAD").toUpperCase(Locale.ROOT);
        try {
            slot = EquipmentSlot.valueOf(slotName);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("items." + ID + ".slot: неизвестный слот '" + slotName + "', использую HEAD.");
            slot = EquipmentSlot.HEAD;
        }
        wearEffects = readEffects(section, "wear.effects");
        refreshInterval = Math.max(5, section.getInt("wear.refresh-interval-ticks", 40));
        fxCooldown = Math.max(0, section.getInt("wear.fx-cooldown-ticks", 60));
        equipParticles = readParticles(section, "wear.equip-particles");
        equipSounds = readSounds(section, "wear.equip-sounds");
        unequipParticles = readParticles(section, "wear.unequip-particles");
        unequipSounds = readSounds(section, "wear.unequip-sounds");

        counterEnabled = section.getBoolean("counter.enabled", true);
        counterChance = Math.clamp(section.getDouble("counter.chance", 0.30), 0.0, 1.0);
        counterCooldown = Math.max(0, section.getInt("counter.cooldown-ticks", 20));
        counterRespectProtection = section.getBoolean("counter.respect-protection", true);
        fangsCount = Math.max(1, section.getInt("counter.fangs.count", 1));
        fangsSpread = Math.max(0, section.getDouble("counter.fangs.spread", 0.6));
        fangsDelay = Math.max(0, section.getInt("counter.fangs.delay-ticks", 0));
        fangsDamage = Math.max(0, section.getDouble("counter.fangs.damage", 6.0));
        counterParticles = readParticles(section, "counter.particles");
        counterSounds = readSounds(section, "counter.sounds");

        restartRefreshTask();
        // применить новые настройки к тем, кто уже в мантии
        for (Player player : Bukkit.getOnlinePlayers()) {
            check(player, false);
        }
    }

    private void restartRefreshTask() {
        if (refreshTask != null) {
            refreshTask.cancel();
        }
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshAll, refreshInterval, refreshInterval);
    }

    /** Длительность «порции» эффекта: с запасом, чтобы не мигал между продлениями. */
    private int portionTicks() {
        return refreshInterval * 2 + 20;
    }

    // ── надевание / снятие ───────────────────────────────────────────

    private boolean shouldWear(Player player) {
        return isEnabled() && player.isOnline() && !player.isDead() && hasPermission(player)
                && matches(player.getInventory().getItem(slot));
    }

    /** Привести состояние игрока к тому, надета ли мантия. */
    private void check(Player player, boolean fx) {
        boolean wear = shouldWear(player);
        boolean was = wearing.contains(player.getUniqueId());
        if (wear && !was) {
            wearing.add(player.getUniqueId());
            applyEffects(player);
            if (fx) {
                playFx(player, equipParticles, equipSounds);
            }
        } else if (!wear && was) {
            wearing.remove(player.getUniqueId());
            removeEffects(player);
            if (fx) {
                playFx(player, unequipParticles, unequipSounds);
            }
        } else if (wear) {
            applyEffects(player); // обновить «порцию»
        }
    }

    private void applyEffects(Player player) {
        int portion = portionTicks();
        for (PotionSpec spec : wearEffects) {
            player.addPotionEffect(new PotionEffect(spec.type(), portion, spec.amplifier(), true, spec.particles(),
                    spec.icon()));
        }
    }

    /** Снять только «наши» эффекты (не трогая, например, выпитое зелье невидимости подольше). */
    private void removeEffects(Player player) {
        int portion = portionTicks();
        for (PotionSpec spec : wearEffects) {
            PotionEffect current = player.getPotionEffect(spec.type());
            if (current != null && current.getAmplifier() == spec.amplifier()
                    && !current.isInfinite() && current.getDuration() <= portion) {
                player.removePotionEffect(spec.type());
            }
        }
    }

    private void playFx(Player player, List<ParticleEffect> particles, List<SoundEffect> sounds) {
        int now = Bukkit.getCurrentTick();
        Integer last = lastFxTick.get(player.getUniqueId());
        if (last != null && now - last < fxCooldown) {
            return; // анти-спам: надел-снял-надел
        }
        lastFxTick.put(player.getUniqueId(), now);
        Location at = player.getLocation().add(0, 1, 0);
        ParticleEffect.playAll(particles, at);
        SoundEffect.playAll(sounds, at);
    }

    private void refreshAll() {
        for (UUID uuid : List.copyOf(wearing)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                wearing.remove(uuid);
                continue;
            }
            check(player, true);
        }
    }

    @Override
    public void shutdown() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        for (UUID uuid : List.copyOf(wearing)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                removeEffects(player);
            }
        }
        wearing.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onArmorChange(PlayerArmorChangeEvent event) {
        if (event.getSlot() == slot) {
            Player player = event.getPlayer();
            check(player, true);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> check(player, false));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> check(player, false));
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        check(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        if (wearing.remove(event.getPlayer().getUniqueId())) {
            removeEffects(event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (wearing.remove(uuid)) {
            removeEffects(event.getPlayer());
        }
        lastCounterTick.remove(uuid);
        lastFxTick.remove(uuid);
    }

    // ── контратака клыками ───────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWearerDamaged(EntityDamageByEntityEvent event) {
        if (!counterEnabled || Targets.isSynthetic() || !(event.getEntity() instanceof Player victim)
                || !wearing.contains(victim.getUniqueId())) {
            return;
        }
        LivingEntity attacker = Targets.attacker(event.getDamager());
        if (attacker == null || attacker == victim || event.getDamager() instanceof EvokerFangs) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        Integer last = lastCounterTick.get(victim.getUniqueId());
        if (last != null && now - last < counterCooldown) {
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() >= counterChance) {
            return;
        }
        if (!Targets.isValid(victim, attacker)
                || (counterRespectProtection && !Targets.canHarm(victim, attacker))) {
            return;
        }
        lastCounterTick.put(victim.getUniqueId(), now);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Location base = attacker.getLocation();
        String targetId = attacker.getUniqueId().toString();
        for (int i = 0; i < fangsCount; i++) {
            Location at = base.clone();
            if (i > 0 || fangsCount > 1) {
                at.add(random.nextDouble(-fangsSpread, fangsSpread), 0, random.nextDouble(-fangsSpread, fangsSpread));
            }
            at.getWorld().spawn(at, EvokerFangs.class, fangs -> {
                fangs.setOwner(victim);
                fangs.setAttackDelay(fangsDelay);
                fangs.setPersistent(false);
                fangs.getPersistentDataContainer().set(fangTargetKey, PersistentDataType.STRING, targetId);
            });
        }
        Location fx = base.clone().add(0, 0.5, 0);
        ParticleEffect.playAll(counterParticles, fx);
        SoundEffect.playAll(counterSounds, fx);
    }

    /** Клыки мантии кусают только атакующего и с уроном из конфига. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFangsDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof EvokerFangs fangs)) {
            return;
        }
        String target = fangs.getPersistentDataContainer().get(fangTargetKey, PersistentDataType.STRING);
        if (target == null) {
            return;
        }
        if (!target.equals(event.getEntity().getUniqueId().toString())) {
            event.setCancelled(true);
            return;
        }
        event.setDamage(fangsDamage);
    }
}
