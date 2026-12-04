package com.aether.sky.addon.warps;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.Locale;
import java.util.UUID;

/**
 * {@code AS-Warps} modular addon providing persistent SQL-backed island warps,
 * public warp directories, optional {@code AS-UI} menus &amp; main-panel integration,
 * and {@code %aethersky_warps_*%} placeholders.
 */
public final class WarpsAddon extends AetherAddon {

    private ConfigHandle<WarpsConfig> configHandle;
    private MessageBundle messages;
    private WarpService warpService;

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(WarpsConfig.class, ctx.dataFolder().resolve("config.yml"));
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
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_warps", messages));

        this.warpService = new WarpService(ctx.api(), this::effectiveConfig);
        try {
            this.warpService.initializeAndHydrate();
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to initialize AS-Warps database schema", ex);
        }

        ctx.registerService(WarpService.class, warpService, ServicePriority.NORMAL);
        ctx.registerListener(warpService);

        WarpsCommands.registerAll(ctx.description().id(), ctx.api(), messages, warpService);

        ctx.registerActionHint(ActionHintRegistry.SET_WARP, ac -> {
            WarpsConfig cfg = effectiveConfig();
            double cost = Math.max(0.0, cfg.createWarpCost());
            if (cost <= 0.0) {
                return null;
            }
            Player viewer = ac.player();
            if (viewer != null && (viewer.hasPermission(WarpService.ADMIN_BYPASS)
                    || viewer.hasPermission(cfg.effectiveBypassPermission()))) {
                return null;
            }
            EconomyService eco = ctx.api().economy();
            if (eco == null || !eco.isAvailable()) {
                return null;
            }
            UUID payer = ac.island() != null
                    ? WarpService.resolvePayer(ac.island(), viewer != null ? viewer.getUniqueId() : null, cfg)
                    : (viewer != null ? viewer.getUniqueId() : null);
            String formatted = eco.format(cost);
            boolean insufficient = payer != null && !eco.has(payer, cost);
            Component status = (insufficient && viewer != null)
                    ? messages.render(viewer.locale(), "warps.insufficient-funds", Placeholder.unparsed("cost", formatted))
                    : null;
            return new ActionHintRegistry.ActionHint(
                    ctx.description().id(), cost, formatted, null, status, insufficient);
        });

        ctx.registerPlaceholder("warps", (player, island, subKey) -> {
            if (island == null) {
                return switch (subKey.toLowerCase(Locale.ROOT)) {
                    case "count", "public_count" -> "0";
                    case "max" -> String.valueOf(effectiveConfig().maxWarpsPerIsland());
                    default -> null;
                };
            }
            return switch (subKey.toLowerCase(Locale.ROOT)) {
                case "count" -> String.valueOf(warpService.countWarps(island.id()));
                case "public_count" -> String.valueOf(warpService.countPublicWarps(island.id()));
                case "max" -> {
                    var online = player != null ? player.getPlayer() : null;
                    yield String.valueOf(ctx.api().quotas().resolveQuota(
                            online, island, "warps", effectiveConfig().maxWarpsPerIsland()));
                }
                default -> null;
            };
        });

        if (ctx.api().addons().getAddon("as_ui").isPresent()) {
            WarpsUiIntegration.register(ctx, messages, warpService);
        }
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (warpService != null) {
            try {
                warpService.reloadCacheSync();
            } catch (SQLException ignored) {
            }
        }
    }

    @Override
    public void onDisable() {
    }

    public WarpsConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : WarpsConfig.DEFAULTS;
    }
}
