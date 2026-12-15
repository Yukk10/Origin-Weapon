package dev.yukio.originweapon.item.artifact;

import dev.yukio.originweapon.OriginWeapon;
import dev.yukio.originweapon.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class DolphinHorn extends VeilItem {
    private final NamespacedKey ownerKey;
    private final Map<UUID, Dolphin> models = new HashMap<>();
    private double speed;
    private double sprint;
    private double offset;

    public DolphinHorn(OriginWeapon plugin, VeilRecovery recovery) {
        super(plugin, "dolphin_horn", recovery);
        ownerKey = new NamespacedKey(plugin, "dolphin_owner");
    }

    @Override
    protected void loadVeilSettings(ConfigurationSection section) {
        speed = Math.clamp(section.getDouble("swim-speed", 0.65), 0, 3);
        sprint = Math.clamp(section.getDouble("sprint-multiplier", 1.3), 0, 3);
        offset = section.getDouble("model-y-offset", 0.15);
    }

    @Override
    protected boolean beginForm(Player player) {
        if (player.isInsideVehicle() || player.isFlying() || player.isGliding()
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        Dolphin model = player.getWorld().spawn(player.getLocation().add(0, offset, 0), Dolphin.class, d -> {
            d.setPersistent(false);
            d.setAI(false);
            d.setGravity(false);
            d.setSilent(true);
            d.setCollidable(false);
            d.setCanPickupItems(false);
            d.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, player.getUniqueId().toString());
        });
        if (!model.isValid()) {
            model.remove();
            return false;
        }
        models.put(player.getUniqueId(), model);
        player.hideEntity(plugin, model);
        player.sendEquipmentChange(player, EMPTY);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer != player) {
                viewer.hideEntity(plugin, player);
            }
        }
        return true;
    }

    @Override
    protected boolean tickForm(Player player) {
        Dolphin model = models.get(player.getUniqueId());
        var loc = player.getLocation();
        if (model == null || !model.isValid() || model.getWorld() != player.getWorld()
                || player.isInsideVehicle() || player.isFlying() || player.isGliding()
                || !model.teleport(loc.clone().add(0, offset, 0))) {
            return false;
        }
        player.sendEquipmentChange(player, EMPTY);
        if (!player.isInWater()) {
            return true;
        }
        var input = player.getCurrentInput();
        Vector forward = loc.getDirection();
        double yaw = Math.toRadians(loc.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector dir = new Vector();
        if (input.isForward()) dir.add(forward);
        if (input.isBackward()) dir.subtract(forward);
        if (input.isRight()) dir.add(right);
        if (input.isLeft()) dir.subtract(right);
        if (input.isJump()) dir.setY(dir.getY() + 1);
        if (input.isSneak()) dir.setY(dir.getY() - 1);
        if (dir.lengthSquared() > 1.0E-6) {
            player.setVelocity(dir.normalize().multiply(speed * (input.isSprint() ? sprint : 1)));
        }
        return true;
    }

    @Override
    protected void endForm(Player player) {
        Dolphin model = models.remove(player.getUniqueId());
        if (model != null) {
            model.remove();
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer != player) {
                viewer.showEntity(plugin, player);
            }
        }
        if (player.isOnline()) {
            player.updateInventory();
        }
    }

    @EventHandler
    public void onViewerJoin(PlayerJoinEvent event) {
        for (UUID id : models.keySet()) {
            Player owner = Bukkit.getPlayer(id);
            if (owner != null && owner != event.getPlayer()) {
                event.getPlayer().hideEntity(plugin, owner);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMode(PlayerGameModeChangeEvent event) {
        Veil current = veil(event.getPlayer());
        if (current != null) {
            stop(current, false);
        }
    }

    // Сохраняем поворот камеры и падение, не даём идти и прыгать по суше.
    @EventHandler(ignoreCancelled = true)
    public void onLand(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (veil(player) == null || player.isInWater() || !event.hasChangedPosition()) {
            return;
        }
        var from = event.getFrom();
        var to = event.getTo().clone();
        to.setX(from.getX());
        to.setZ(from.getZ());
        to.setY(Math.min(from.getY(), to.getY()));
        event.setTo(to);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onModelDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Dolphin model)) {
            return;
        }
        String id = model.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (id == null) {
            return;
        }
        event.setCancelled(true);
        Player owner = Bukkit.getPlayer(UUID.fromString(id));
        if (owner != null && models.get(owner.getUniqueId()) == model && !Targets.isSynthetic()
                && event instanceof EntityDamageByEntityEvent hit && Targets.attacker(hit.getDamager()) != owner) {
            owner.damage(event.getDamage(), event.getDamageSource());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (Targets.attacker(event.getDamager()) instanceof Player player && veil(player) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent event) {
        if (veil(event.getPlayer()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onEntityUse(PlayerInteractEntityEvent event) {
        if (veil(event.getPlayer()) != null || event.getRightClicked().getPersistentDataContainer().has(ownerKey)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent event) {
        if (veil(event.getPlayer()) != null) event.setCancelled(true);
    }
}
