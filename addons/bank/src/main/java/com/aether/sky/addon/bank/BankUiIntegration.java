package com.aether.sky.addon.bank;

import com.aether.common.MoneyParser;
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
import com.aether.sky.api.permission.SkyPermissions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 100% declarative YAML-backed 4-Tab financial center bridge for {@code AS-Bank}
 * ({@code menus/bank.yml} + {@code lang/*.yml}), powered by Sparrow {@code Tab.lazy},
 * {@code Page.async}, {@code Window.frozenAt}, and Scheme B inline/modal confirmations.
 */
final class BankUiIntegration {
    private final UiMountService ui;
    private final AddonContext ctx;
    private final BankCommands commands;
    private final MessageBundle messages;

    private BankUiIntegration(UiMountService ui, AddonContext ctx, BankCommands commands, MessageBundle messages) {
        this.ui = ui;
        this.ctx = ctx;
        this.commands = commands;
        this.messages = messages;
    }

    static BankUiIntegration mount(AddonContext ctx, BankCommands commands, MessageBundle messages) {
        UiMountService ui = ctx.api().services().find(UiMountService.class).orElse(null);
        if (ui == null) return null;
        var integration = new BankUiIntegration(ui, ctx, commands, messages);
        ctx.api().services().find(MenuExtensionRegistry.class).ifPresent(menu -> onCleanup(ctx, menu.registerButton("main",
                PanelButton.of("as_bank:bank", "as_bank", 120,
                        session -> PanelIcon.builder(Material.GOLD_INGOT)
                                .name(messages.render(session.viewer() == null ? messages.defaultLocale() : session.viewer().locale(),
                                        "bank.title")).build(),
                        action -> {
                            if (commands.allowed(action.viewer(), action.island(), BankFlags.ACCESS)) {
                                integration.open(action.viewer(), action.island(), action.gameMode());
                            }
                        }))));

        onCleanup(ctx, ui.registerAction("bank:back", UiActionContext::backOrClose));
        onCleanup(ctx, ui.registerAction("bank:main", UiActionContext::backOrClose));
        onCleanup(ctx, ui.registerAction("bank:deposit", action -> integration.input(action, true)));
        onCleanup(ctx, ui.registerAction("bank:withdraw", action -> integration.input(action, false)));
        onCleanup(ctx, ui.registerAction("bank:preset", action -> {
            String value = action.arg(1, "");
            boolean deposit = "deposit".equals(action.arg(0));
            action.runSlotGuarded(() -> CompletableFuture.supplyAsync(() ->
                    commands.transfer(action.viewer(), action.island(), value, deposit) == 1))
                    .thenAccept(ok -> action.runOnViewer(() -> {
                        if (Boolean.TRUE.equals(ok)) {
                            action.playSuccessRipple();
                            integration.openTab(action.viewer(), action.island(), action.gameMode(), "overview");
                        }
                    }));
        }));
        onCleanup(ctx, ui.registerAction("bank:tax", action -> integration.rate(action, false)));
        onCleanup(ctx, ui.registerAction("bank:rent", action -> integration.rate(action, true)));
        onCleanup(ctx, ui.registerAction("bank:mode", action -> {
            if (!action.viewer().hasPermission(BankPermissions.ROUTING)) return;
            commands.cycleRoutingMode(action.viewer());
            integration.openTab(action.viewer(), action.island(), action.gameMode(), "overview");
        }));
        onCleanup(ctx, ui.registerAction("bank:dividend", integration::dividend));
        onCleanup(ctx, ui.registerAction("bank:pay-dividend", integration::payDividend));
        onCleanup(ctx, ui.registerAction("bank:upgrade", integration::upgrade));
        onCleanup(ctx, ui.registerAction("bank:open-ledger", action -> {
            Player viewer = action.viewer();
            Island island = action.island();
            if (!commands.allowed(viewer, island, BankFlags.LOG)) return;
            IslandBankServiceImpl.LedgerFilter filter;
            try {
                filter = IslandBankServiceImpl.LedgerFilter.valueOf(action.arg(0, "ALL"));
            } catch (IllegalArgumentException invalid) {
                return;
            }
            commands.ledgerRows(viewer, island, 1, 100, filter).whenComplete((rows, ex) -> action.runOnViewer(() -> {
                if (!viewer.isOnline() || !commands.allowed(viewer, island, BankFlags.LOG)) return;
                if (ex != null) {
                    messages.send(viewer, "bank.storage-error");
                    return;
                }
                List<UiEntry> entries = rows.stream().map(entry -> UiEntry.builder()
                        .var("amount", commands.format(entry.deltaScaled()))
                        .var("source", commands.sourceLabel(viewer, entry))
                        .var("actor", commands.actorLabel(entry))
                        .var("plugin", entry.pluginTag())
                        .var("note", entry.note())
                        .var("time", commands.relativeTime(viewer, entry))
                        .var("exact_time", commands.exactTime(viewer, entry))
                        .build()).toList();
                var attrs = attrs(island, action.gameMode());
                attrs.put("bankLedger", entries);
                ui.openMenu("bank-ledger", viewer, attrs, Map.of());
            }));
        }));

        onCleanup(ctx, ui.registerDataSource("bank:ledger", (viewer, session) -> {
            if (!commands.allowed(viewer, session.island(), BankFlags.LOG)) return List.of();
            Object value = session.attr("bankLedger", List.class);
            if (!(value instanceof List<?> list)) return List.of();
            return list.stream().filter(UiEntry.class::isInstance).map(UiEntry.class::cast).toList();
        }));
        onCleanup(ctx, ui.registerAsyncDataSource(
                "bank:ledger-async",
                (viewer, session, pageIndex, pageSize) -> {
                    Island island = session.island();
                    if (island == null || !commands.allowed(viewer, island, BankFlags.LOG)) return List.of();
                    var rows = commands.bank().queryLedger(
                            island.id(), pageIndex + 1, pageSize,
                            IslandBankServiceImpl.LedgerFilter.ALL, viewer.getUniqueId()
                    ).join();
                    return rows.stream().map(row -> UiEntry.builder()
                            .var("delta_positive", row.deltaScaled() >= 0)
                            .var("amount", commands.format(row.deltaScaled()))
                            .var("source", commands.sourceLabel(viewer, row))
                            .var("actor", commands.actorLabel(row))
                            .var("plugin", row.pluginTag())
                            .var("note", row.note())
                            .var("time", commands.relativeTime(viewer, row))
                            .var("exact_time", commands.exactTime(viewer, row))
                            .build()).toList();
                },
                (viewer, session) -> {
                    Island island = session.island();
                    if (island == null || !commands.allowed(viewer, island, BankFlags.LOG)) return 0;
                    return 5;
                }
        ));
        onCleanup(ctx, ui.registerDataSource("bank:contributions", (viewer, session) -> {
            Island island = session.island();
            var gov = commands.governance();
            if (island == null || gov == null) return List.of();
            var eco = ctx.api().economy();
            List<UiEntry> entries = new ArrayList<>();
            int rank = 1;
            for (var entry : gov.memberContributions(island.id())) {
                String memberName = ctx.api().players().resolveName(entry.playerId());
                UiEntry.Builder b = UiEntry.builder()
                        .var("rank", rank++)
                        .var("member", memberName)
                        .var("net", eco.formatScaled(entry.netContributionScaled()))
                        .var("deposited", eco.formatScaled(entry.manualDepositedScaled()))
                        .var("machine", eco.formatScaled(entry.machineRevenueScaled()))
                        .var("spent", eco.formatScaled(entry.publicSpentScaled()))
                        .var("withdrawn", eco.formatScaled(entry.manualWithdrawnScaled()));
                if (Bukkit.getServer() != null) {
                    b.skullOwner(com.aether.runtime.PlayerIdentityCache.cachedOfflinePlayer(ctx.api().plugin(), entry.playerId()));
                }
                entries.add(b.build());
            }
            return entries;
        }));
        onCleanup(ctx, ui.registerDataSource("bank:upgrades", (viewer, session) -> {
            Island island = session.island();
            var gov = commands.governance();
            if (island == null || gov == null) return List.of();
            var eco = ctx.api().economy();
            Locale locale = viewer != null ? viewer.locale() : messages.defaultLocale();
            List<UiEntry> entries = new ArrayList<>();
            for (var st : gov.listUpgrades(island.id())) {
                long nextCost = gov.nextUpgradeCostScaled(island.id(), st.upgradeKey());
                boolean purchasable = nextCost >= 0;
                String localizedName = integration.upgradeLabel(locale, st.upgradeKey());
                Component statusComp = messages.render(locale,
                        st.active() ? "bank.upgrade-status-active" : "bank.upgrade-status-inactive");
                Component costComp = purchasable
                        ? messages.render(locale, "bank.upgrade-cost-line", Placeholder.unparsed("cost", eco.formatScaled(nextCost)))
                        : messages.render(locale, "bank.upgrade-maxed-line");
                entries.add(UiEntry.builder()
                        .attr("upgradeKey", st.upgradeKey())
                        .attr("canPurchase", purchasable)
                        .var("upgrade_key", st.upgradeKey())
                        .var("upgrade_material", upgradeMaterial(st.upgradeKey()))
                        .var("upgrade_name", localizedName)
                        .var("level", st.level())
                        .var("upgrade_active", st.active())
                        .var("can_purchase", purchasable)
                        .componentVar("status", statusComp)
                        .componentVar("cost_line", costComp)
                        .build());
            }
            return entries;
        }));

        onCleanup(ctx, ui.mountMenus("as_bank", ctx.dataFolder().resolve("menus"), ctx.configManager(),
                ctx.resources(), List.of("menus/bank.yml", "menus/bank-ledger.yml"), messages));
        return integration;
    }

    boolean open(Player player, Island island, GameModeAddon mode) {
        return openTab(player, island, mode, "overview");
    }

    boolean openTab(Player player, Island island, GameModeAddon mode, String initialTab) {
        if (player == null || island == null) return false;
        if (!player.hasPermission(BankPermissions.USE)) return false;
        var bank = commands.bank();
        var gov = commands.governance();
        var eco = ctx.api().economy();
        commands.dailyNet(island).whenComplete((net, error) -> player.getScheduler().run(ctx.api().plugin(), task -> {
            if (!player.isOnline() || !commands.allowed(player, island, BankFlags.ACCESS)) return;
            long balance = bank.cachedBalanceScaled(island.id());
            long capacity = bank.capacityScaled(island);
            int used = capacity == 0 ? 0 : Math.clamp((int) Math.round(10.0 * balance / capacity), 0, 10);
            String bar = "■".repeat(used) + "□".repeat(10 - used);
            int tier = gov != null ? gov.capacityTier(island.id()) : 1;
            boolean canDividend = gov != null && island.membership().isOwner(player.getUniqueId());

            Map<String, Object> sessionAttrs = attrs(island, mode);
            if (initialTab != null && !initialTab.isBlank()) {
                sessionAttrs.put("initialLayout", initialTab.trim().toLowerCase(Locale.ROOT));
            }
            Map<String, Object> vars = new HashMap<>();
            vars.put("balance", eco.formatScaled(balance));
            vars.put("usage", bar);
            vars.put("capacity", eco.formatScaled(capacity));
            vars.put("tier", tier);
            vars.put("wallet", eco.formatScaled(eco.balanceScaled(player.getUniqueId())));
            vars.put("net_today", error == null ? eco.formatScaled(net) : "—");
            vars.put("routing", commands.routingMode(player));
            vars.put("can_dividend", canDividend);

            ui.openMenu("bank", player, sessionAttrs, vars);
        }, null));
        return true;
    }

    private void dividend(UiActionContext action) {
        Player viewer = action.viewer();
        Island island = action.island();
        var gov = commands.governance();
        if (viewer == null || island == null || gov == null || !island.membership().isOwner(viewer.getUniqueId())) {
            return;
        }
        Locale locale = viewer.locale();
        ui.openTextInput(
                viewer,
                messages.render(locale, "bank.dividend-prompt-title"),
                messages.render(locale, "bank.dividend-prompt-body"),
                "",
                raw -> action.runOnViewer(() -> {
                    if (raw == null || raw.isBlank()) return;
                    long maxBal = commands.bank().cachedBalanceScaled(island.id());
                    var parsed = MoneyParser.parse(raw.trim(), maxBal, 1L, maxBal);
                    if (!parsed.valid()) {
                        messages.send(viewer, "bank.invalid-amount");
                        return;
                    }
                    String formatted = ctx.api().economy().formatScaled(parsed.amount());
                    action.openConfirm("bank:pay-dividend " + parsed.amount(),
                            messages.render(locale, "bank.dividend-confirm-title"),
                            messages.render(locale, "bank.dividend-confirm-body", Placeholder.unparsed("amount", formatted)),
                            true);
                })
        );
    }

    private void payDividend(UiActionContext action) {
        Player viewer = action.viewer();
        Island island = action.island();
        var governance = commands.governance();
        if (viewer == null || island == null || governance == null
                || !island.membership().isOwner(viewer.getUniqueId())) return;
        long amount;
        try {
            amount = Long.parseLong(action.arg(0, ""));
        } catch (NumberFormatException ignored) {
            return;
        }
        if (amount <= 0) return;
        var result = governance.distributeDividend(island, viewer.getUniqueId(), amount, true);
        if (result.success()) {
            messages.send(viewer, "bank.dividend-paid",
                    Placeholder.unparsed("amount", ctx.api().economy().formatScaled(amount)));
            openTab(viewer, island, action.gameMode(), "contributions");
        }
    }

    private void upgrade(UiActionContext action) {
        Player viewer = action.viewer();
        Island island = action.island();
        var gov = commands.governance();
        String upgradeKey = action.attr("upgradeKey", String.class);
        Boolean canPurchase = action.attr("canPurchase", Boolean.class);
        if (viewer == null || island == null || gov == null || upgradeKey == null || !Boolean.TRUE.equals(canPurchase)) {
            return;
        }
        Locale locale = viewer.locale();
        String upgradeName = upgradeLabel(locale, upgradeKey);
        action.runSlotGuarded(() -> CompletableFuture.supplyAsync(() ->
                gov.purchaseUpgrade(island, viewer.getUniqueId(), upgradeKey)))
                .thenAccept(res -> action.runOnViewer(() -> {
                    if (res != null && res.success()) {
                        action.playSuccessRipple();
                        messages.send(viewer, "bank.upgrade-purchased", Placeholder.unparsed("upgrade", upgradeName));
                        openTab(viewer, island, action.gameMode(), "upgrades");
                    }
                }));
    }

    private void rate(UiActionContext action, boolean rent) {
        Player viewer = action.viewer();
        Island island = action.island();
        if (!commands.canSetRate(viewer, island, rent)) return;
        String key = rent ? "bank.rent" : "bank.tax";
        Locale locale = viewer.locale();
        ui.openTextInput(viewer, messages.render(locale, key), messages.render(locale, key + "-prompt"), "",
                value -> action.runOnViewer(() -> {
                    if (value != null && !value.isBlank() && commands.setRate(viewer, island, value, rent) == 1) {
                        openTab(viewer, island, action.gameMode(), "overview");
                    }
                }));
    }

    private void input(UiActionContext action, boolean deposit) {
        Player viewer = action.viewer();
        Island island = action.island();
        if (!commands.allowed(viewer, island, deposit ? BankFlags.DEPOSIT : BankFlags.WITHDRAW)) return;
        Locale locale = viewer.locale();
        ui.openTextInput(viewer, messages.render(locale, deposit ? "bank.deposit" : "bank.withdraw"),
                messages.render(locale, "bank.prompt"), "", value -> action.runOnViewer(() -> {
                    if (value == null || value.isBlank()) return;
                    if (commands.transfer(viewer, island, value.trim(), deposit) == 1) {
                        openTab(viewer, island, action.gameMode(), "overview");
                    }
                }));
    }

    private String upgradeLabel(Locale locale, String upgradeKey) {
        String key = "bank.upgrade-names." + upgradeKey;
        return messages.hasKey(locale, key) ? messages.raw(locale, key) : upgradeKey;
    }

    private static String upgradeMaterial(String upgradeKey) {
        return switch (upgradeKey) {
            case BankGovernanceAndUpgrades.UPGRADE_CAPACITY -> "ENDER_CHEST";
            case BankGovernanceAndUpgrades.UPGRADE_SIZE -> "BEACON";
            case BankGovernanceAndUpgrades.UPGRADE_MINION_SLOTS -> "ARMOR_STAND";
            case BankGovernanceAndUpgrades.UPGRADE_SELL_CHEST_SLOTS -> "CHEST";
            case BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY -> "FEATHER";
            case BankGovernanceAndUpgrades.UPGRADE_BUFF_MACHINE -> "BLAZE_POWDER";
            default -> "NETHER_STAR";
        };
    }

    private static void onCleanup(AddonContext ctx, AutoCloseable handle) {
        if (handle != null) {
            ctx.onCleanup(handle);
        }
    }

    private static Map<String, Object> attrs(Island island, GameModeAddon mode) {
        Map<String, Object> result = new HashMap<>();
        result.put("island", island);
        if (mode != null) result.put("gameMode", mode);
        return result;
    }
}
