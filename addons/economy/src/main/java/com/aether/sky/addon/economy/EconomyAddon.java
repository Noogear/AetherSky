package com.aether.sky.addon.economy;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * {@code AS-Economy} modular addon integrating Vault/VaultUnlocked economy charges,
 * void rescue fees, operation rollback refunds, and {@link ActionHintRegistry} cost previews.
 */
public final class EconomyAddon extends AetherAddon {

    private final VaultEconomyBridge bridge = new VaultEconomyBridge();

    private AddonContext context;
    private ConfigHandle<EconomyConfig> configHandle;
    private MessageBundle messages;
    private VaultEconomyService economyService;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(EconomyConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());

        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_economy", messages));

        this.economyService = new VaultEconomyService(bridge, this::effectiveConfig);
        if (ctx.api().plugin() != null && Bukkit.getServer() != null) {
            ctx.onCleanup(bridge.bindDynamic(ctx.api().plugin(), ctx.logger()));
        }

        ctx.registerService(EconomyService.class, economyService, ServicePriority.HIGH);
        ctx.registerListener(new EconomyBridgeListener(this::effectiveConfig, this::activeEconomy, messages));
        registerActionHints(ctx);
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (Bukkit.getServer() != null) {
            bridge.init(context != null ? context.logger() : null);
        }
    }

    @Override
    public void onDisable() {
        bridge.reset();
    }

    public EconomyConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : EconomyConfig.DEFAULTS;
    }

    private EconomyService activeEconomy() {
        if (context != null) {
            return context.api().economy();
        }
        return economyService != null ? economyService : EconomyService.NOOP;
    }

    private void registerActionHints(AddonContext ctx) {
        ctx.registerActionHint(ActionHintRegistry.CREATE_ISLAND, ac -> {
            double base = Math.max(0.0, effectiveConfig().createIslandCost());
            double bundleCost = numberParam(ac, "cost");
            UUID payer = ac.player() != null ? ac.player().getUniqueId() : null;
            return buildCostHint(ctx, ac.player(), payer, base + bundleCost);
        });
        ctx.registerActionHint(ActionHintRegistry.RESET_ISLAND, ac -> {
            double base = Math.max(0.0, effectiveConfig().resetIslandCost());
            double bundleCost = numberParam(ac, "cost");
            UUID payer = resolveHintPayer(ac.island(), ac.player());
            return buildCostHint(ctx, ac.player(), payer, base + bundleCost);
        });
        ctx.registerActionHint(ActionHintRegistry.EXPAND_RADIUS, ac -> {
            double delta = numberParam(ac, "delta");
            if (delta <= 0.0) {
                double current = numberParam(ac, "currentRadius");
                double target = numberParam(ac, "targetRadius");
                delta = Math.max(0.0, target - current);
            }
            if (delta <= 0.0) {
                return null;
            }
            double total = delta * Math.max(0.0, effectiveConfig().expandRadiusCostPerBlock());
            UUID payer = resolveHintPayer(ac.island(), ac.player());
            return buildCostHint(ctx, ac.player(), payer, total);
        });
        ctx.registerActionHint(ActionHintRegistry.SET_BIOME, ac -> {
            UUID payer = resolveHintPayer(ac.island(), ac.player());
            return buildCostHint(ctx, ac.player(), payer, Math.max(0.0, effectiveConfig().changeBiomeCost()));
        });
        ctx.registerActionHint(ActionHintRegistry.SET_HOME, ac -> {
            UUID payer = resolveHintPayer(ac.island(), ac.player());
            return buildCostHint(ctx, ac.player(), payer, Math.max(0.0, effectiveConfig().createHomeCost()));
        });
        ctx.registerActionHint(ActionHintRegistry.SET_WARP, ac -> {
            UUID payer = resolveHintPayer(ac.island(), ac.player());
            return buildCostHint(ctx, ac.player(), payer, Math.max(0.0, effectiveConfig().createWarpCost()));
        });
        ctx.registerActionHint(ActionHintRegistry.VOID_RESCUE, ac -> {
            UUID payer = ac.player() != null ? ac.player().getUniqueId() : null;
            return buildCostHint(ctx, ac.player(), payer, Math.max(0.0, effectiveConfig().voidRescueCost()));
        });
    }

    private @Nullable ActionHintRegistry.ActionHint buildCostHint(
            AddonContext ctx,
            @Nullable Player viewer,
            @Nullable UUID payerId,
            double amount
    ) {
        EconomyConfig cfg = effectiveConfig();
        if (!cfg.enabled() || amount <= 0.0) {
            return null;
        }
        if (viewer != null && viewer.hasPermission(cfg.effectiveBypassPermission())) {
            return null;
        }
        EconomyService eco = activeEconomy();
        String formatted = eco.format(amount);
        boolean insufficient = eco.isAvailable() && payerId != null && !eco.has(payerId, amount);
        Component statusLine = (insufficient && viewer != null)
                ? messages.render(viewer.locale(), "economy.hint-insufficient", Placeholder.unparsed("cost", formatted))
                : null;
        return new ActionHintRegistry.ActionHint(
                ctx.description().id(),
                amount,
                formatted,
                null,
                statusLine,
                insufficient
        );
    }

    private @Nullable UUID resolveHintPayer(@Nullable Island island, @Nullable Player viewer) {
        if (effectiveConfig().effectiveChargeTarget() == EconomyConfig.ChargeTarget.OWNER && island != null) {
            return island.owner();
        }
        return viewer != null ? viewer.getUniqueId() : (island != null ? island.owner() : null);
    }

    private static double numberParam(ActionHintRegistry.ActionContext ac, String key) {
        Object raw = ac.params().get(key);
        if (raw instanceof Number n) {
            return Math.max(0.0, n.doubleValue());
        }
        if (raw instanceof String s) {
            try {
                return Math.max(0.0, Double.parseDouble(s.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0.0;
    }
}
