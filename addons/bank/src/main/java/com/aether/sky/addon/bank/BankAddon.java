package com.aether.sky.addon.bank;

import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.extension.ServicePriority;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.spi.IslandBankService;
import org.bukkit.Bukkit;
import com.aether.text.placeholder.registry.CachePolicy;
import org.jetbrains.annotations.Nullable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class BankAddon extends AetherAddon implements Listener {
    private AddonContext context;
    private volatile BankConfig config;
    private IslandBankServiceImpl bank;
    private BankGovernanceAndUpgrades governance;
    private BankPlayerMode islands;
    private SkyIslandRoutingPolicyProvider routingPolicy;
    private MessageBundle messages;
    private BankCommands commands;

    @Override public void onLoad(AddonContext ctx) {
        context = ctx;
        BankFlags.register(ctx);
        config = loadConfig();
        messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override public void onEnable(AddonContext ctx) {
        var api = ctx.api();
        EconomyService wallet = api.economy();
        try {
            bank = new IslandBankServiceImpl(api, () -> config);
            governance = new BankGovernanceAndUpgrades(api, bank, () -> config);
            bank.attachGovernance(governance);
        } catch (java.sql.SQLException ex) {
            throw new IllegalStateException("Could not initialize island bank ledger", ex);
        }
        ctx.onCleanup(bank);
        ctx.registerService(IslandBankService.class, bank, ServicePriority.HIGH);
        ctx.registerService(com.aether.sky.api.spi.IslandValuationSPI.class, governance, ServicePriority.NORMAL);
        islands = new BankPlayerMode(api);
        routingPolicy = new SkyIslandRoutingPolicyProvider(api, bank, governance, islands, () -> config);
        attachRoutingPolicy();
        ctx.onCleanup(this::detachRoutingPolicy);
        ctx.registerService(EconomyService.class, new BankAwareEconomyService(wallet, bank::isAvailable),
                ServicePriority.HIGH);
        ctx.onCleanup(api.messages().mountNamespace("as_bank", messages));
        ctx.registerListener(this);
        ctx.subscribeSync(IslandBankServiceImpl.SYNC, message -> bank.invalidate(message.islandId()));
        commands = new BankCommands(ctx, bank, governance, islands, messages, () -> config);
        commands.register();
        registerPlaceholders(ctx);
        if (Bukkit.getServer() == null) return;
        var maintenance = new BankInterestAndUpkeepTask(ctx, bank, () -> config);
        ctx.trackTask(Bukkit.getAsyncScheduler().runAtFixedRate(api.plugin(), task -> {
            try {
                bank.flush();
            } catch (java.sql.SQLException ex) {
                ctx.logger().error("Bank flush failed. Pending entries will be retried.", ex);
            }
        }, 2, 2, TimeUnit.SECONDS));
        ctx.trackTask(Bukkit.getAsyncScheduler().runAtFixedRate(api.plugin(), task -> bank.refreshRanking(),
                1, 30, TimeUnit.SECONDS));
        ctx.trackTask(Bukkit.getAsyncScheduler().runAtFixedRate(api.plugin(), task -> maintenance.run(),
                0, 5, TimeUnit.MINUTES));
    }

    @Override public void onReady() {
        if (commands != null) commands.ensureUiMounted();
    }

    @Override public void onReload() {
        BankConfig next = loadConfig();
        config = next;
        if (bank != null) bank.invalidateAllCapacities();
        messages.reload();
        context.api().placeholders().invalidateGlobal("bank");
        context.api().placeholders().invalidateGlobal("bank_top");
    }

    private BankConfig loadConfig() {
        try {
            BankConfig next = BankConfig.load(context);
            next.capacity();
            next.minimum();
            next.coalesceAmount();
            return next;
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Could not load AS-Bank configuration", ex);
        }
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == EconomyLedgerService.class
                && event.getProvider().getProvider() instanceof EconomyLedgerService ledger
                && routingPolicy != null) {
            ledger.registerRoutingPolicy(routingPolicy);
        }
    }

    private void attachRoutingPolicy() {
        if (Bukkit.getServer() == null || routingPolicy == null) return;
        EconomyLedgerService ledger = com.aether.runtime.hub.AetherServices.find(EconomyLedgerService.class);
        if (ledger != null) {
            ledger.registerRoutingPolicy(routingPolicy);
        }
    }

    private void detachRoutingPolicy() {
        if (Bukkit.getServer() == null || routingPolicy == null) return;
        EconomyLedgerService ledger = com.aether.runtime.hub.AetherServices.find(EconomyLedgerService.class);
        if (ledger != null && ledger.routingPolicy() == routingPolicy) {
            ledger.registerRoutingPolicy(null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void deleted(IslandPostDeleteEvent event) {
        var island = event.island();
        Runnable liquidation = () -> {
            try {
                boolean destroy = config.settings().treasury().onIslandDelete() == BankConfig.Deletion.DESTROY;
                var debit = bank.liquidateIsland(island.id(), island.owner(), destroy);
                if (!debit.success()) {
                    context.logger().error("Island bank liquidation retained its balance for {}: {}", island.id(), debit.errorCode());
                }
            } catch (IllegalStateException ex) {
                context.logger().error("Could not liquidate island bank " + island.id(), ex);
            }
        };
        if (Bukkit.getServer() != null) Bukkit.getGlobalRegionScheduler().run(context.api().plugin(), task -> liquidation.run());
        else liquidation.run();
    }

    private void registerPlaceholders(AddonContext ctx) {
        var keys = ctx.api().placeholders().contextKeys();
        var group = CachePolicy.group(3_000);
        var personal = CachePolicy.player(1_000);
        var ranking = CachePolicy.global(5_000);
        ctx.placeholders("bank")
                .player("player_mode", CachePolicy.none(),
                        c -> c.player() == null ? "AUTO" : islands.mode(c.player().getUniqueId()).name())
                .player("player_wallet", personal, c -> {
                    var economy = context.api().economy();
                    return c.player() == null ? "0" : economy.formatScaled(economy.balanceScaled(c.player().getUniqueId()));
                })
                .player("player_spendable", keys.ISLAND_ID, personal, c -> {
                    if (c.player() == null) return "0";
                    var economy = context.api().economy();
                    var player = c.player().getUniqueId();
                    var island = c.get(keys.ISLAND);
                    long accessible = island != null && BankPlayerMode.member(island, player)
                            && island.permissions().hasPermission(player, BankFlags.USE) ? bank.cachedBalanceScaled(island.id()) : 0L;
                    return economy.formatScaled(MoneyMath.addClamped(economy.balanceScaled(player), accessible));
                })
                .player("player_daily_budget_left", keys.ISLAND_ID, personal,
                        c -> remainingBudget(c.get(keys.ISLAND), c.player(), false))
                .player("player_daily_withdraw_left", keys.ISLAND_ID, personal,
                        c -> remainingBudget(c.get(keys.ISLAND), c.player(), true))
                .player("player_contribution", keys.ISLAND_ID, personal, c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null || c.player() == null ? "0"
                            : context.api().economy().formatScaled(governance.memberNetContribution(id, c.player().getUniqueId()));
                })
                .scoped("island_balance", keys.ISLAND_ID, group,
                        c -> MoneyMath.decimal(cachedBalance(c.get(keys.ISLAND_ID))).toPlainString())
                .scoped("island_formatted", keys.ISLAND_ID, group,
                        c -> context.api().economy().formatScaled(cachedBalance(c.get(keys.ISLAND_ID))))
                .scoped("island_cap", keys.ISLAND_ID, group, c -> {
                    var island = c.get(keys.ISLAND);
                    return island == null ? "0" : context.api().economy().formatScaled(bank.capacityScaled(island));
                })
                .scoped("island_cap_percent", keys.ISLAND_ID, group, c -> {
                    var island = c.get(keys.ISLAND);
                    if (island == null) return "0%";
                    long cap = bank.capacityScaled(island);
                    if (cap <= 0L || cap == Long.MAX_VALUE) return "0%";
                    return Math.min(100L, Math.round(100.0d * bank.cachedBalanceScaled(island.id()) / cap)) + "%";
                })
                .scoped("island_tier", keys.ISLAND_ID, group, c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "1" : Integer.toString(governance.capacityTier(id));
                })
                .player("island_rank", CachePolicy.none(), c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : Integer.toString(bank.rankOf(id));
                })
                .scoped("island_tax_rate", keys.ISLAND_ID, group, c -> {
                    var island = c.get(keys.ISLAND);
                    return island == null ? "0%" : Math.round(config.taxRate(island) * 100.0d) + "%";
                })
                .scoped("island_tenant_rent_rate", keys.ISLAND_ID, group, c -> {
                    var island = c.get(keys.ISLAND);
                    double rate = island == null ? -1d : island.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1d);
                    return rate < 0 ? "off" : Math.round(rate * 100.0d) + "%";
                })
                .pattern("island_upgrade_{key}_level", keys.ISLAND_ID, group, "bank", (c, args) -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : Integer.toString(governance.upgradeLevel(id, args.stringAt(0)));
                })
                .pattern("island_upgrade_{key}_active", keys.ISLAND_ID, group, "bank", (c, args) -> {
                    var id = c.get(keys.ISLAND_ID);
                    return String.valueOf(id != null && governance.isUpgradeActive(id, args.stringAt(0)));
                })
                .pattern("top_{rank:int}_name", null, ranking, "bank_top", (c, args) -> {
                    var entry = topEntry(args.intAt(0));
                    if (entry == null) return "";
                    return context.api().spatial().getIslandById(entry.islandId())
                            .map(island -> island.identity().name()).orElse(entry.islandName());
                })
                .pattern("top_{rank:int}_balance", null, ranking, "bank_top", (c, args) -> {
                    var entry = topEntry(args.intAt(0));
                    return entry == null ? "" : context.api().economy().formatScaled(entry.balanceScaled());
                })
                .relational("can_spend", keys.ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    var island = c.get(keys.ISLAND);
                    if (island == null) return null;
                    var viewer = c.viewer().getUniqueId();
                    return String.valueOf(BankPlayerMode.member(island, viewer)
                            && island.permissions().hasPermission(viewer, BankFlags.USE));
                })
                .relational("tenant_allowed", keys.ISLAND_ID, CachePolicy.relational(3_000), c -> {
                    var island = c.get(keys.ISLAND);
                    if (island == null) return null;
                    var rent = config.settings().machines().tenantRent();
                    double rate = island.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1d);
                    return String.valueOf(rent.enabled() && rate >= rent.minRate() && rate <= rent.maxRate()
                            && island.permissions().hasPermission(c.viewer().getUniqueId(), BankFlags.TENANT_MACHINE));
                })
                .register();
    }

    private long cachedBalance(@Nullable java.util.UUID id) {
        return id == null ? 0L : bank.cachedBalanceScaled(id);
    }

    private String remainingBudget(com.aether.sky.api.island.Island island, org.bukkit.OfflinePlayer player, boolean withdrawal) {
        if (island == null || player == null) return "0";
        long remaining = governance.remainingDailyBudget(island, player.getUniqueId(), withdrawal);
        return remaining < 0 ? "unlimited" : context.api().economy().formatScaled(remaining);
    }

    private @Nullable com.aether.sky.api.spi.IslandBankService.TopBankEntry topEntry(int rank) {
        var top = bank.topBalancesSnapshot();
        return rank < 1 || rank > top.size() ? null : top.get(rank - 1);
    }
}
