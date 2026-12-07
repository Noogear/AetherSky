package com.aether.sky.addon.warps;

import com.aether.text.placeholder.registry.CachePolicy;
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
            var preview = ctx.api().economy().preview(WarpService.chargeRequest(
                    ac.island(), viewer, viewer.hasPermission(WarpService.ADMIN_BYPASS), cost));
            if (preview.status() == EconomyService.ChargeStatus.FREE) return null;
            String formatted = preview.formattedRequired();
            String key = switch (preview.status()) {
                case ECONOMY_UNAVAILABLE -> "error.economy-unavailable";
                case BANK_NO_PERMISSION -> "error.bank-no-permission";
                case INSUFFICIENT_FUNDS -> "error.insufficient-funds";
                default -> "error.internal-error";
            };
            Component status = preview.isOk() ? null : ctx.api().messages().render(
                    viewer.locale(), key, Placeholder.unparsed("cost", formatted));
            return new ActionHintRegistry.ActionHint(ctx.description().id(), cost, formatted, null, status, !preview.isOk());
        });

        var keys = ctx.api().placeholders().contextKeys();
        ctx.placeholders("warps")
                .scoped("island_count", keys.ISLAND_ID, CachePolicy.group(1_000), c -> {
                    var island = c.get(keys.ISLAND_ID);
                    return island == null ? "0" : String.valueOf(warpService.countWarps(island));
                })
                .scoped("island_public_count", keys.ISLAND_ID, CachePolicy.group(1_000), c -> {
                    var island = c.get(keys.ISLAND_ID);
                    return island == null ? "0" : String.valueOf(warpService.countPublicWarps(island));
                })
                .player("island_max", keys.ISLAND_ID, CachePolicy.player(1_000), c -> {
                    var island = c.get(keys.ISLAND);
                    int base = effectiveConfig().maxWarpsPerIsland();
                    return String.valueOf(island == null ? base
                            : ctx.api().quotas().resolveQuota(c.onlinePlayer(), island, "warps", "count", base));
                })
                .register();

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
