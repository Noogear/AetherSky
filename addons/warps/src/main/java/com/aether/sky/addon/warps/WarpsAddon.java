package com.aether.sky.addon.warps;

import com.aether.command.RegistrationHandle;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.sql.SQLException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

public final class WarpsAddon extends AetherAddon {
    private ConfigHandle<WarpsConfig> configuration;
    private MessageBundle messages;
    private WarpService service;
    private AddonContext context;
    private ScheduledTask maintenance;
    private RegistrationHandle shortcut = RegistrationHandle.NOOP;

    @Override
    public void onLoad(AddonContext ctx) {
        context = ctx;
        configuration = loadConfiguration(ctx);
        ctx.reportConfigDiagnostics(configuration.lastDiagnostics());
        messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale()).parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    static ConfigHandle<WarpsConfig> loadConfiguration(AddonContext ctx) {
        Path data = ctx.dataFolder();
        Path file = data.resolve("config.yml");
        if (Files.isRegularFile(file)) {
            var diagnostics = new ConfigDiagnostics();
            var current = ctx.configManager().loadSection(file, null, null, diagnostics);
            if (!diagnostics.hasErrors() && current.getInt("config-version", 0) < 2) {
                try {
                    Path backup = Files.createTempDirectory(data, "warps-v1-backup-");
                    for (String menu : java.util.List.of("warps.yml", "public-warps.yml")) {
                        Path old = data.resolve("menus").resolve(menu);
                        if (Files.isRegularFile(old)) Files.move(old, backup.resolve(menu));
                    }
                    Files.move(file, backup.resolve("config.yml"));
                } catch (IOException error) {
                    throw new IllegalStateException("Could not archive legacy AS-Warps configuration", error);
                }
            }
        }
        return ctx.configManager().load(WarpsConfig.class, file, ctx.resources(), "config.yml");
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_warps", messages));
        var scheduler = new AetherScheduler(ctx.api().plugin());
        service = new WarpService(ctx.api(), configuration::get, messages, scheduler);
        service.dialogs(WarpDialogs.mount(service, ctx));
        try {
            ctx.onCleanup(service.initialize());
        } catch (SQLException error) {
            throw new IllegalStateException("Failed to initialize AS-Warps database", error);
        }

        ctx.registerService(WarpService.class, service, ServicePriority.NORMAL);
        ctx.registerListener(service);
        ctx.registerListener(new WarpSignListener(service));
        WarpsCommands.registerAll(ctx.description().id(), ctx.api(), messages, service);
        shortcut = WarpsCommands.shortcut(ctx, service);
        ctx.onCleanup(() -> shortcut.close());
        WarpsPlaceholders.register(ctx, service);
        ctx.registerActionHint(ActionHintRegistry.SET_WARP, ac -> {
            double cost = service.config().economy().createWarpCost();
            if (cost <= 0) return null;
            var player = ac.player();
            var preview = ctx.api().economy().preview(service.chargeRequest(ac.island(), player, "create", cost));
            if (preview.status() == EconomyService.ChargeStatus.FREE) return null;
            String key = switch (preview.status()) {
                case ECONOMY_UNAVAILABLE -> "error.economy-unavailable";
                case BANK_NO_PERMISSION -> "error.bank-no-permission";
                case INSUFFICIENT_FUNDS -> "error.insufficient-funds";
                default -> "error.internal-error";
            };
            var status = preview.isOk() ? null : ctx.api().messages().render(player.locale(), key,
                    Placeholder.unparsed("cost", preview.formattedRequired()));
            return new ActionHintRegistry.ActionHint(ctx.description().id(), cost, preview.formattedRequired(),
                    null, status, !preview.isOk());
        });
        if (ctx.api().addons().getAddon("as_ui").isPresent()) WarpsUiIntegration.register(ctx, service);
        maintenance = scheduler.runAsyncTimer(_ -> service.tick(), 30, 30, TimeUnit.SECONDS);
        ctx.onCleanup(maintenance::cancel);
    }

    @Override
    public void onReload() {
        var oldShortcut = configuration.get().globalShortcut();
        configuration.reload();
        context.reportConfigDiagnostics(configuration.lastDiagnostics());
        messages.reload();
        if (service != null) {
            WarpDialogs.reload(service.dialogs(), context);
            service.reload();
            if (!oldShortcut.equals(configuration.get().globalShortcut())) {
                shortcut.close();
                shortcut = WarpsCommands.shortcut(context, service);
            }
        }
    }

    @Override
    public void onDisable() {
        if (maintenance != null) maintenance.cancel();
        if (service != null) service.close();
    }
}
