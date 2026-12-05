package com.aether.sky.addon.bank;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.addon.ui.api.UiMountService.TabItem;
import com.aether.sky.addon.ui.api.UiMountService.TabSection;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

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
        ctx.onCleanup(ui.registerAction("bank:back", UiActionContext::backOrClose));
        ctx.onCleanup(ui.registerAction("bank:main", UiActionContext::backOrClose));
        ctx.onCleanup(ui.registerAction("bank:deposit", action -> integration.input(action, commands, messages, true)));
        ctx.onCleanup(ui.registerAction("bank:withdraw", action -> integration.input(action, commands, messages, false)));
        ctx.onCleanup(ui.registerAction("bank:preset", action -> {
            String value = action.arg(1, "");
            action.runSlotGuarded(() -> CompletableFuture.supplyAsync(() ->
                    commands.transfer(action.viewer(), action.island(), value, "deposit".equals(action.arg(0))) == 1))
                    .thenAccept(ok -> action.runOnViewer(() -> {
                        if (Boolean.TRUE.equals(ok)) {
                            action.playSuccessRipple();
                            integration.open(action.viewer(), action.island(), action.gameMode());
                        }
                    }));
        }));
        ctx.onCleanup(ui.registerAction("bank:tax", action -> integration.rate(action, commands, messages, false)));
        ctx.onCleanup(ui.registerAction("bank:rent", action -> integration.rate(action, commands, messages, true)));
        ctx.onCleanup(ui.registerAction("bank:mode", action -> {
            if (!action.viewer().hasPermission(SkyPermissions.PLAYER_BANK_ROUTING)) return;
            commands.cycleRoutingMode(action.viewer());
            integration.open(action.viewer(), action.island(), action.gameMode());
        }));
        ctx.onCleanup(ui.registerAction("bank:open-ledger", action -> {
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
                        .var("amount", commands.format(entry.deltaScaled())).var("source", commands.sourceLabel(viewer, entry))
                        .var("actor", commands.actorLabel(entry))
                        .var("plugin", entry.pluginTag()).var("note", entry.note())
                        .var("time", commands.relativeTime(viewer, entry)).var("exact_time", commands.exactTime(viewer, entry)).build()).toList();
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
        ctx.onCleanup(ui.mountMenus("as_bank", ctx.dataFolder().resolve("menus"), ctx.configManager(),
                ctx.resources(), List.of("menus/bank.yml", "menus/bank-ledger.yml"), messages));
        return integration;
    }

    boolean open(Player player, Island island, GameModeAddon mode) {
        return openTab(player, island, mode, "overview");
    }

    /**
     * Plan 2 §2.2: Single flicker-free 6-row Sparrow {@code Tab.lazy} financial center
     * with 4 tabs (Overview &amp; Quick Transfers / Async Keyset Ledger / Member Contributions &amp; Dividend / Public Upgrade Tree).
     */
    boolean openTab(Player player, Island island, GameModeAddon mode, String initialTab) {
        if (player == null || island == null) return false;
        if (!player.hasPermission(SkyPermissions.PLAYER_BANK_USE)) return false;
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

            TabSection overviewTab = TabSection.ofSync(
                    "overview",
                    PanelIcon.builder(Material.GOLD_BLOCK)
                            .name(Component.text("Overview & Transfers", NamedTextColor.GOLD))
                            .lore(List.of(Component.text("Treasury: " + eco.formatScaled(balance), NamedTextColor.YELLOW)))
                            .build(),
                    () -> {
                        List<TabItem> items = new ArrayList<>();
                        items.add(TabItem.display(PanelIcon.builder(Material.GOLD_BLOCK)
                                .name(Component.text("Treasury: " + eco.formatScaled(balance), NamedTextColor.GOLD))
                                .lore(List.of(
                                        Component.text(bar + "  Cap: " + eco.formatScaled(capacity) + " (Tier " + tier + ")", NamedTextColor.GRAY),
                                        Component.text("Wallet: " + eco.formatScaled(eco.balanceScaled(player.getUniqueId())), NamedTextColor.GREEN),
                                        Component.text("Today Net: " + (error == null ? eco.formatScaled(net) : "—"), NamedTextColor.AQUA),
                                        Component.text("Routing Mode: " + commands.routingMode(player), NamedTextColor.YELLOW)
                                )).build()));
                        items.add(TabItem.guarded(
                                PanelIcon.builder(Material.GOLD_INGOT).name(Component.text("Deposit 25%", NamedTextColor.GREEN)).build(),
                                () -> CompletableFuture.supplyAsync(() -> commands.transfer(player, island, "25%", true) == 1)));
                        items.add(TabItem.guarded(
                                PanelIcon.builder(Material.GOLD_INGOT).name(Component.text("Deposit All", NamedTextColor.GREEN)).build(),
                                () -> CompletableFuture.supplyAsync(() -> commands.transfer(player, island, "all", true) == 1)));
                        items.add(TabItem.button(
                                PanelIcon.builder(Material.WRITABLE_BOOK).name(Component.text("Custom Deposit", NamedTextColor.AQUA)).build(),
                                () -> ui.openTextInput(player, Component.text("Deposit"), Component.text("Enter amount (e.g. 5k, 50%, all)"), "",
                                        v -> { if (v != null && !v.isBlank()) commands.transfer(player, island, v.trim(), true); })));
                        items.add(TabItem.guarded(
                                PanelIcon.builder(Material.GOLD_NUGGET).name(Component.text("Withdraw 25%", NamedTextColor.RED)).build(),
                                () -> CompletableFuture.supplyAsync(() -> commands.transfer(player, island, "25%", false) == 1)));
                        items.add(TabItem.guarded(
                                PanelIcon.builder(Material.GOLD_NUGGET).name(Component.text("Withdraw All", NamedTextColor.RED)).build(),
                                () -> CompletableFuture.supplyAsync(() -> commands.transfer(player, island, "all", false) == 1)));
                        items.add(TabItem.button(
                                PanelIcon.builder(Material.WRITABLE_BOOK).name(Component.text("Custom Withdraw", NamedTextColor.LIGHT_PURPLE)).build(),
                                () -> ui.openTextInput(player, Component.text("Withdraw"), Component.text("Enter amount (e.g. 5k, 25%, all)"), "",
                                        v -> { if (v != null && !v.isBlank()) commands.transfer(player, island, v.trim(), false); })));
                        items.add(TabItem.button(
                                PanelIcon.builder(Material.COMPARATOR).name(Component.text("Cycle Routing Mode", NamedTextColor.YELLOW))
                                        .lore(List.of(Component.text("Current: " + commands.routingMode(player), NamedTextColor.GRAY))).build(),
                                () -> {
                                    if (player.hasPermission(SkyPermissions.PLAYER_BANK_ROUTING)) {
                                        commands.cycleRoutingMode(player);
                                        openTab(player, island, mode, "overview");
                                    }
                                }));
                        items.add(TabItem.button(
                                PanelIcon.builder(Material.GOLDEN_CARROT).name(Component.text("Island Tax Rate", NamedTextColor.GOLD)).build(),
                                () -> {
                                    if (commands.canSetRate(player, island, false)) {
                                        ui.openTextInput(player, Component.text("Set Island Tax"), Component.text("Enter rate (e.g. 20%)"), "",
                                                v -> { if (v != null && !v.isBlank()) commands.setRate(player, island, v, false); });
                                    }
                                }));
                        items.add(TabItem.button(
                                PanelIcon.builder(Material.BRICK).name(Component.text("Tenant Rent Rate", NamedTextColor.AQUA)).build(),
                                () -> {
                                    if (commands.canSetRate(player, island, true)) {
                                        ui.openTextInput(player, Component.text("Set Tenant Rent"), Component.text("Enter rate (e.g. 15% or off)"), "",
                                                v -> { if (v != null && !v.isBlank()) commands.setRate(player, island, v, true); });
                                    }
                                }));
                        return items;
                    }
            );

            TabSection ledgerTab = TabSection.ofAsync(
                    "ledger",
                    PanelIcon.builder(Material.BOOK)
                            .name(Component.text("Transaction Ledger", NamedTextColor.AQUA))
                            .lore(List.of(Component.text("Async paginated audit log", NamedTextColor.GRAY)))
                            .build(),
                    (pageIndex, pageSize) -> bank.queryLedger(island.id(), pageIndex + 1, pageSize, IslandBankServiceImpl.LedgerFilter.ALL, player.getUniqueId())
                            .thenApply(rows -> rows.stream().map(row -> {
                                boolean pos = row.deltaScaled() >= 0;
                                return TabItem.display(PanelIcon.builder(pos ? Material.LIME_DYE : Material.RED_DYE)
                                        .name(Component.text((pos ? "+" : "") + eco.formatScaled(row.deltaScaled()),
                                                pos ? NamedTextColor.GREEN : NamedTextColor.RED))
                                        .lore(List.of(
                                                Component.text("Source: " + commands.sourceLabel(player, row), NamedTextColor.GRAY),
                                                Component.text("Actor: " + commands.actorLabel(row) + " [" + row.pluginTag() + "]", NamedTextColor.GRAY),
                                                Component.text("Time: " + commands.relativeTime(player, row), NamedTextColor.DARK_GRAY),
                                                Component.text(row.note(), NamedTextColor.WHITE)
                                        )).build());
                            }).toList()),
                    () -> 5
            );

            TabSection contribTab = TabSection.ofSync(
                    "contributions",
                    PanelIcon.builder(Material.PLAYER_HEAD)
                            .name(Component.text("Contributions & Dividend", NamedTextColor.GREEN))
                            .lore(List.of(Component.text("Member leaderboard & payouts", NamedTextColor.GRAY)))
                            .build(),
                    () -> {
                        List<TabItem> list = new ArrayList<>();
                        if (gov != null && island.membership().isOwner(player.getUniqueId())) {
                            list.add(TabItem.button(
                                    PanelIcon.builder(Material.EMERALD_BLOCK)
                                            .name(Component.text("Pay Dividend (Contribution-Weighted)", NamedTextColor.GREEN))
                                            .lore(List.of(Component.text("Click to distribute treasury share", NamedTextColor.GRAY))).build(),
                                    () -> ui.openTextInput(player, Component.text("Dividend Amount"), Component.text("Amount (e.g. 10k or 25%)"), "",
                                            v -> {
                                                if (v != null && !v.isBlank()) {
                                                    var p = com.aether.common.MoneyParser.parse(v, bank.cachedBalanceScaled(island.id()), 1L, bank.cachedBalanceScaled(island.id()));
                                                    if (p.valid()) {
                                                        gov.distributeDividend(island, player.getUniqueId(), p.amount(), true);
                                                        openTab(player, island, mode, "contributions");
                                                    }
                                                }
                                            })));
                        }
                        if (gov != null) {
                            int rank = 1;
                            for (var entry : gov.memberContributions(island.id())) {
                                String memberName = ctx.api().players().resolveName(entry.playerId());
                                list.add(TabItem.display(PanelIcon.builder(Material.PLAYER_HEAD)
                                        .skullOwnerId(entry.playerId())
                                        .skullOwnerName(memberName)
                                        .name(Component.text("#" + (rank++) + " " + memberName, NamedTextColor.GOLD))
                                        .lore(List.of(
                                                Component.text("Net Contribution: " + eco.formatScaled(entry.netContributionScaled()), NamedTextColor.GREEN),
                                                Component.text("Manual Deposits: " + eco.formatScaled(entry.manualDepositedScaled()), NamedTextColor.GRAY),
                                                Component.text("Machine Revenue: " + eco.formatScaled(entry.machineRevenueScaled()), NamedTextColor.AQUA),
                                                Component.text("Public Spent: " + eco.formatScaled(entry.publicSpentScaled()), NamedTextColor.YELLOW),
                                                Component.text("Withdrawn: " + eco.formatScaled(entry.manualWithdrawnScaled()), NamedTextColor.RED)
                                        )).build()));
                            }
                        }
                        return list;
                    }
            );

            TabSection upgradesTab = TabSection.ofSync(
                    "upgrades",
                    PanelIcon.builder(Material.NETHER_STAR)
                            .name(Component.text("Island Upgrade Tree", NamedTextColor.LIGHT_PURPLE))
                            .lore(List.of(Component.text("Treasury-funded public upgrades", NamedTextColor.GRAY)))
                            .build(),
                    () -> {
                        List<TabItem> list = new ArrayList<>();
                        if (gov != null) {
                            for (var st : gov.listUpgrades(island.id())) {
                                long nextCost = gov.nextUpgradeCostScaled(island.id(), st.upgradeKey());
                                Material mat = switch (st.upgradeKey()) {
                                    case BankGovernanceAndUpgrades.UPGRADE_CAPACITY -> Material.ENDER_CHEST;
                                    case BankGovernanceAndUpgrades.UPGRADE_RADIUS -> Material.BEACON;
                                    case BankGovernanceAndUpgrades.UPGRADE_MINION_SLOTS -> Material.ARMOR_STAND;
                                    case BankGovernanceAndUpgrades.UPGRADE_SELL_CHEST_SLOTS -> Material.CHEST;
                                    case BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY -> Material.FEATHER;
                                    default -> Material.BLAZE_POWDER;
                                };
                                Component costLine = nextCost < 0
                                        ? Component.text("MAXED / ACTIVE", NamedTextColor.GREEN)
                                        : Component.text("Upgrade Cost: " + eco.formatScaled(nextCost), NamedTextColor.GOLD);
                                PanelIcon icon = PanelIcon.builder(mat)
                                        .name(Component.text(st.upgradeKey() + " (Lv." + st.level() + ")", NamedTextColor.AQUA))
                                        .lore(List.of(
                                                Component.text("Status: " + (st.active() ? "ACTIVE" : "INACTIVE"),
                                                        st.active() ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                                                costLine
                                        ))
                                        .glow(st.active() && st.level() > 0)
                                        .build();
                                if (nextCost >= 0) {
                                    list.add(TabItem.guarded(icon, () -> CompletableFuture.supplyAsync(() -> {
                                        var res = gov.purchaseUpgrade(island, player.getUniqueId(), st.upgradeKey());
                                        if (res.success()) {
                                            player.getScheduler().run(ctx.api().plugin(), t -> openTab(player, island, mode, "upgrades"), null);
                                        }
                                        return res.success();
                                    })));
                                } else {
                                    list.add(TabItem.display(icon));
                                }
                            }
                        }
                        return list;
                    }
            );

            ui.openTabbedWindow(
                    player,
                    messages.render(player.locale(), "bank.title"),
                    List.of(overviewTab, ledgerTab, contribTab, upgradesTab),
                    initialTab,
                    null
            );
        }, null));
        return true;
    }

    private void rate(UiActionContext action, BankCommands commands, MessageBundle messages, boolean rent) {
        Player viewer = action.viewer();
        Island island = action.island();
        if (!commands.canSetRate(viewer, island, rent)) return;
        String key = rent ? "bank.rent" : "bank.tax";
        var locale = viewer.locale();
        ui.openTextInput(viewer, messages.render(locale, key), messages.render(locale, key + "-prompt"), "",
                value -> action.runOnViewer(() -> {
                    if (value != null && !value.isBlank() && commands.setRate(viewer, island, value, rent) == 1) {
                        open(viewer, island, action.gameMode());
                    }
                }));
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
