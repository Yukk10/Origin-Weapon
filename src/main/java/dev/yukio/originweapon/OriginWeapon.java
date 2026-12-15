package dev.yukio.originweapon;

import dev.yukio.originweapon.command.OriginWeaponCommand;
import dev.yukio.originweapon.config.ConfigUpdater;
import dev.yukio.originweapon.cooldown.CooldownManager;
import dev.yukio.originweapon.effect.FreezeController;
import dev.yukio.originweapon.hook.CosmeticsHook;
import dev.yukio.originweapon.hook.ItemsAdderHook;
import dev.yukio.originweapon.item.ItemRegistry;
import dev.yukio.originweapon.item.arachnid.SpiderWeapon;
import dev.yukio.originweapon.item.artifact.BlastFungus;
import dev.yukio.originweapon.item.artifact.CorruptedBeacon;
import dev.yukio.originweapon.item.artifact.DeathCap;
import dev.yukio.originweapon.item.artifact.ExperienceBook;
import dev.yukio.originweapon.item.artifact.GhastFlute;
import dev.yukio.originweapon.item.artifact.DolphinHorn;
import dev.yukio.originweapon.item.artifact.ButcherKnife;
import dev.yukio.originweapon.item.artifact.LumberAxe;
import dev.yukio.originweapon.item.artifact.EnderFog;
import dev.yukio.originweapon.item.artifact.MagicMirror;
import dev.yukio.originweapon.item.artifact.VeilRecovery;
import dev.yukio.originweapon.item.artifact.MelonGun;
import dev.yukio.originweapon.item.artifact.RegenTotem;
import dev.yukio.originweapon.item.artifact.SculkHorn;
import dev.yukio.originweapon.item.artifact.WeakeningGong;
import dev.yukio.originweapon.item.bee.BeeStaff;
import dev.yukio.originweapon.item.cow.CowBucket;
import dev.yukio.originweapon.item.creaking.CreakingScythe;
import dev.yukio.originweapon.item.elf.ElfQuiver;
import dev.yukio.originweapon.item.elytra.SkyFirework;
import dev.yukio.originweapon.item.ender.DragonEye;
import dev.yukio.originweapon.item.evoker.EvokerCloak;
import dev.yukio.originweapon.item.flame.FlameTorch;
import dev.yukio.originweapon.item.merlin.MerlinFan;
import dev.yukio.originweapon.item.reptile.ReptileShield;
import dev.yukio.originweapon.item.vampire.BloodStaff;
import dev.yukio.originweapon.item.avian.AvianWeapon;
import dev.yukio.originweapon.item.giant.GiantWeapon;
import dev.yukio.originweapon.item.winter.WinterWeapon;
import dev.yukio.originweapon.util.MeleeHits;
import dev.yukio.originweapon.item.witch.WitchBook;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class OriginWeapon extends JavaPlugin {

    private NamespacedKey itemIdKey;
    private ItemRegistry registry;
    private CooldownManager cooldowns;
    private FreezeController freeze;
    private MeleeHits melee;
    private boolean debug;

    @Override
    public void onEnable() {
        itemIdKey = new NamespacedKey(this, "item_id");

        ConfigUpdater.update(this);
        reloadConfig();
        debug = getConfig().getBoolean("debug", false);

        ItemsAdderHook.init(getLogger());
        CosmeticsHook.init(getLogger());

        cooldowns = new CooldownManager(this);
        cooldowns.start();
        getServer().getPluginManager().registerEvents(cooldowns, this);
        freeze = new FreezeController(this);
        getServer().getPluginManager().registerEvents(freeze, this);
        melee = new MeleeHits();
        getServer().getPluginManager().registerEvents(melee, this);

        registry = new ItemRegistry(this);
        // ── предметы ─────────────────────────────────────────
        registry.register(new AvianWeapon(this));
        registry.register(new SpiderWeapon(this));
        registry.register(new WitchBook(this));
        registry.register(new GiantWeapon(this));
        registry.register(new WinterWeapon(this));
        registry.register(new EvokerCloak(this));
        registry.register(new MerlinFan(this));
        registry.register(new BeeStaff(this));
        registry.register(new DragonEye(this));
        registry.register(new FlameTorch(this));
        registry.register(new ElfQuiver(this));
        registry.register(new ReptileShield(this));
        registry.register(new CowBucket(this));
        registry.register(new SkyFirework(this));
        registry.register(new BloodStaff(this));
        registry.register(new CreakingScythe(this));
        registry.register(new BlastFungus(this));
        registry.register(new CorruptedBeacon(this));
        registry.register(new DeathCap(this));
        registry.register(new WeakeningGong(this));
        VeilRecovery activeVeils = new VeilRecovery(this);
        getServer().getPluginManager().registerEvents(activeVeils, this);
        registry.register(new MagicMirror(this, activeVeils));
        registry.register(new MelonGun(this));
        registry.register(new SculkHorn(this));
        registry.register(new RegenTotem(this));
        registry.register(new ExperienceBook(this));
        registry.register(new GhastFlute(this));
        registry.register(new EnderFog(this, activeVeils));
        registry.register(new DolphinHorn(this, activeVeils));
        registry.register(new ButcherKnife(this));
        registry.register(new LumberAxe(this));
        // ─────────────────────────────────────────────────────
        registry.loadAll();

        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(OriginWeaponCommand.build(this),
                        "Origin-Weapon: выдача предметов и перезагрузка", List.of("ow")));
    }

    @Override
    public void onDisable() {
        if (registry != null) {
            registry.shutdown();
        }
        if (freeze != null) {
            freeze.releaseAll();
        }
        if (cooldowns != null) {
            cooldowns.stop();
        }
    }

    /** Перечитать config.yml (с дописыванием новых ключей) и настройки всех предметов. */
    public void reload() {
        ConfigUpdater.update(this);
        reloadConfig();
        debug = getConfig().getBoolean("debug", false);
        registry.loadAll();
    }

    public ItemRegistry registry() {
        return registry;
    }

    public CooldownManager cooldowns() {
        return cooldowns;
    }

    public FreezeController freeze() {
        return freeze;
    }

    public MeleeHits melee() {
        return melee;
    }

    /** PDC-ключ originweapon:item_id. */
    public NamespacedKey itemIdKey() {
        return itemIdKey;
    }

    public void debug(String message) {
        if (debug) {
            getLogger().info("[debug] " + message);
        }
    }

    /** Отправить сообщение из секции messages (MiniMessage, с префиксом). */
    public void send(CommandSender to, String key, TagResolver... placeholders) {
        String raw = getConfig().getString("messages." + key, "");
        if (raw.isEmpty()) {
            return;
        }
        TagResolver resolver = TagResolver.resolver(
                TagResolver.resolver(placeholders),
                Placeholder.parsed("prefix", getConfig().getString("messages.prefix", "")));
        to.sendMessage(MiniMessage.miniMessage().deserialize(raw, resolver));
    }
}
