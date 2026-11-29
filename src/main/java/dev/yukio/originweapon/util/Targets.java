package dev.yukio.originweapon.util;

import com.google.common.base.Function;
import com.google.common.base.Functions;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

/** Выбор целей для способностей и проверка защиты (PvP-флаги регионов и т.п.). */
public final class Targets {

    private static final double PROBE_DAMAGE = 0.01;
    private static boolean probing;
    private static boolean dealing;

    private Targets() {
    }

    /**
     * true, пока идёт пробное событие или урон, нанесённый самим плагином: обработчики
     * «ударов игрока» должны их пропускать, иначе способности сработают от своего же урона.
     */
    public static boolean isSynthetic() {
        return probing || dealing;
    }

    /** Кто на самом деле атакует: стрелок для снаряда, иначе сам damager. */
    public static @Nullable LivingEntity attacker(@Nullable Entity damager) {
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof LivingEntity shooter) {
            return shooter;
        }
        return damager instanceof LivingEntity living ? living : null;
    }

    /** true, пока идёт пробное событие урона из {@link #canHarm} (его не надо обрабатывать как настоящую атаку). */
    public static boolean isProbing() {
        return probing;
    }

    /** Подходит ли сущность как цель способности игрока source (без проверки регионов). */
    public static boolean isValid(Player source, Entity entity) {
        if (!(entity instanceof LivingEntity living) || living == source || living.isDead() || !living.isValid()) {
            return false;
        }
        if (living instanceof ArmorStand || living.hasMetadata("NPC")) {
            return false;
        }
        if (living instanceof Player player) {
            GameMode mode = player.getGameMode();
            return mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE;
        }
        return true;
    }

    /**
     * Можно ли игроку «атаковать» цель: вызывается пробное событие урона, которое
     * отменяют WorldGuard (pvp deny, mob-damage) и другие плагины защиты.
     */
    @SuppressWarnings("deprecation") // DamageModifier устарел, но обязателен для этого конструктора
    public static boolean canHarm(Player source, LivingEntity target) {
        DamageSource damageSource = DamageSource.builder(DamageType.PLAYER_ATTACK)
                .withCausingEntity(source)
                .withDirectEntity(source)
                .build();
        Map<EntityDamageEvent.DamageModifier, Double> modifiers =
                new EnumMap<>(Map.of(EntityDamageEvent.DamageModifier.BASE, PROBE_DAMAGE));
        Map<EntityDamageEvent.DamageModifier, Function<? super Double, Double>> functions =
                new EnumMap<>(Map.of(EntityDamageEvent.DamageModifier.BASE, Functions.constant(-0.0)));
        EntityDamageByEntityEvent probe = new EntityDamageByEntityEvent(source, target,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, damageSource, modifiers, functions, false);
        probing = true;
        try {
            Bukkit.getPluginManager().callEvent(probe);
        } finally {
            probing = false;
        }
        return !probe.isCancelled();
    }

    /** Нанести урон от лица игрока (события урона и защита регионов срабатывают как обычно). */
    public static void damage(Player source, LivingEntity target, double amount) {
        if (amount <= 0) {
            return;
        }
        dealing = true;
        try {
            target.damage(amount, DamageSource.builder(DamageType.PLAYER_ATTACK)
                    .withCausingEntity(source)
                    .withDirectEntity(source)
                    .build());
        } finally {
            dealing = false;
        }
    }
}
