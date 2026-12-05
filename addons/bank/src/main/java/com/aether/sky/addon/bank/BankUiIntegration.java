package com.aether.sky.addon.bank;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class BankUiIntegration {
    private final UiMountService ui;
    private final AddonContext ctx;

    private BankUiIntegration(UiMountService ui, AddonContext ctx) {
        this.ui = ui;
        this.ctx = ctx;
    }

    static BankUiIntegration mount(AddonContext ctx, BankCommands commands, MessageBundle messages) {
        UiMountService ui = ctx.api().services().find(UiMountService.class).orElse(null);
        if (ui == null) return null;
        var integration = new BankUiIntegration(ui, ctx);
        ctx.onCleanup(ui.mountMenus("as_bank", ctx.dataFolder().resolve("menus"), ctx.configManager(),
                ctx.resources(), List.of("menus/bank.yml", "menus/bank-ledger.yml"), messages));
        ctx.api().services().find(MenuExtensionRegistry.class).ifPresent(menu -> ctx.onCleanup(menu.registerButton("main",
                PanelButton.of("as_bank:bank", "as_bank", 120,
                        session -> PanelIcon.builder(Material.GOLD_INGOT)
                                .name(messages.render(session.viewer() == null ? messages.defaultLocale() : session.viewer().locale(),
                                        "bank.title")).build(),
                        action -> {
                            if (commands.allowed(action.viewer(), action.island(), BankFlags.ACCESS)) {
                                integration.open(action.viewer(), action.island(), action.gameMode());
                            }
                        }))));
        ctx.onCleanup(ui.registerAction("bank:back", action -> integration.open(action.viewer(), action.island(), action.gameMode())));
        ctx.onCleanup(ui.registerAction("bank:main", UiActionContext::reopenMainPanel));
        ctx.onCleanup(ui.registerAction("bank:deposit", action -> integration.input(action, commands, messages, true)));
        ctx.onCleanup(ui.registerAction("bank:withdraw", action -> integration.input(action, commands, messages, false)));
        ctx.onCleanup(ui.registerAction("bank:open-ledger", action -> {
            Player viewer = action.viewer();
            Island island = action.island();
            if (!commands.allowed(viewer, island, BankFlags.LOG)) return;
            ctx.api().bank().queryLedger(island.id(), 1, 100).whenComplete((rows, ex) -> action.runOnViewer(() -> {
                if (!viewer.isOnline() || !commands.allowed(viewer, island, BankFlags.LOG)) return;
                if (ex != null) {
                    messages.send(viewer, "bank.storage-error");
                    return;
                }
                List<UiEntry> entries = rows.stream().map(entry -> UiEntry.builder()
                        .var("amount", commands.format(entry.deltaScaled())).var("source", entry.source().name())
                        .var("plugin", entry.pluginTag()).var("note", entry.note())
                        .var("time", Instant.ofEpochMilli(entry.timestampMs()).toString()).build()).toList();
                var attrs = attrs(island, action.gameMode());
                attrs.put("bankLedger", entries);
                ui.openMenu("bank-ledger", viewer, attrs, Map.of());
            }));
        }));
        ctx.onCleanup(ui.registerDataSource("bank:ledger", (viewer, session) -> {
            if (!commands.allowed(viewer, session.island(), BankFlags.LOG)) return List.of();
            Object value = session.attr("bankLedger", List.class);
            if (!(value instanceof List<?> list)) return List.of();
            return list.stream().filter(UiEntry.class::isInstance).map(UiEntry.class::cast).toList();
        }));
        return integration;
    }

    boolean open(Player player, Island island, GameModeAddon mode) {
        if (!player.hasPermission(SkyPermissions.PLAYER_BANK_USE)) return false;
        if (player == null || island == null) return false;
        var bank = ctx.api().bank();
        var eco = ctx.api().economy();
        return ui.openMenu("bank", player, attrs(island, mode), Map.of(
                "balance", eco.formatScaled(bank.cachedBalanceScaled(island.id())),
                "capacity", eco.formatScaled(bank.capacityScaled(island))));
    }

    private void input(UiActionContext action, BankCommands commands, MessageBundle messages, boolean deposit) {
        Player viewer = action.viewer();
        Island island = action.island();
        if (!commands.allowed(viewer, island, deposit ? BankFlags.DEPOSIT : BankFlags.WITHDRAW)) return;
        var locale = viewer.locale();
        ui.openTextInput(viewer, messages.render(locale, deposit ? "bank.deposit" : "bank.withdraw"),
                messages.render(locale, "bank.prompt"), "", value -> action.runOnViewer(() -> {
                    if (value == null || value.isBlank()) return;
                    if (commands.transfer(viewer, island, value.trim(), deposit) == 1) open(viewer, island, action.gameMode());
                }));
    }

    private static Map<String, Object> attrs(Island island, GameModeAddon mode) {
        Map<String, Object> result = new HashMap<>();
        result.put("island", island);
        if (mode != null) result.put("gameMode", mode);
        return result;
    }
}
