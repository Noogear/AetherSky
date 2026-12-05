package com.aether.sky.addon.bank;

import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.sky.addon.bank.proxy.CallerPolicyResolver;
import com.aether.sky.addon.bank.proxy.VaultProxyHost;
import com.aether.sky.addon.bank.proxy.ShopLocationContextHook;
import com.aether.sky.addon.bank.proxy.TargetIslandResolver;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.event.IslandBanEvent;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class BankAddon extends AetherAddon implements Listener {
    private AddonContext context;
    private volatile BankConfig config;
    private IslandBankServiceImpl bank;
    private BankGovernanceAndUpgrades governance;
    private CallerPolicyResolver policies;
    private VaultProxyHost proxy;
    private TargetIslandResolver islands;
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
        policies = new CallerPolicyResolver(config);
        islands = new TargetIslandResolver(api, () -> config);
        proxy = new VaultProxyHost(api, bank, () -> config, policies, islands);
        ctx.onCleanup(proxy);
        ctx.registerService(EconomyService.class, new BankAwareEconomyService(wallet, bank::isAvailable, proxy::isRegistered),
                ServicePriority.HIGH);
        ctx.onCleanup(api.messages().mountNamespace("as_bank", messages));
        ctx.registerListener(this);
        ctx.registerListener(proxy);
        ctx.subscribeSync(IslandBankServiceImpl.SYNC, message -> bank.invalidate(message.islandId()));
        commands = new BankCommands(ctx, bank, governance, islands, proxy, messages, () -> config);
        commands.register();
        ctx.registerPlaceholder("bank", this::placeholder);
        ctx.registerPlaceholder("upgrade", this::upgradePlaceholder);
        ctx.registerPlaceholder("wallet", (player, island, name) ->
                player != null && "balance".equals(name)
                        ? MoneyMath.decimal(wallet.balanceScaled(player.getUniqueId())).toPlainString() : null);
        ctx.registerPlaceholder("spendable", (player, island, name) -> {
            if (player == null || !"balance".equals(name)) return null;
            UUID actor = player.getUniqueId();
            long personal = wallet.balanceScaled(actor);
            long accessible = island != null && TargetIslandResolver.member(island, actor)
                    && island.permissions().hasPermission(actor, BankFlags.USE) ? bank.cachedBalanceScaled(island.id()) : 0;
            return MoneyMath.decimal(MoneyMath.addClamped(personal, accessible)).toPlainString();
        });
        ctx.onCleanup(api.placeholders().registerRelational("bank", "as_bank", (viewer, target, targetIsland, subKey) -> {
            if (targetIsland == null || subKey == null) return null;
            String k = subKey.toLowerCase(Locale.ROOT);
            if ("can_spend".equals(k)) {
                boolean ok = TargetIslandResolver.member(targetIsland, viewer.getUniqueId())
                        && targetIsland.permissions().hasPermission(viewer.getUniqueId(), BankFlags.USE);
                return String.valueOf(ok);
            }
            return null;
        }));
        ctx.onCleanup(api.placeholders().registerRelational("tenant", "as_bank", (viewer, target, targetIsland, subKey) -> {
            if (targetIsland == null || !"allowed".equalsIgnoreCase(subKey)) return null;
            var rent = config.settings().machines().tenantRent();
            double rate = targetIsland.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1d);
            boolean ok = rent.enabled() && rate >= rent.minRate() && rate <= rent.maxRate()
                    && targetIsland.permissions().hasPermission(viewer.getUniqueId(), BankFlags.TENANT_MACHINE);
            return String.valueOf(ok);
        }));
        api.placeholders().registerDocs(java.util.List.of(
                "%aethersky_bank_wallet%",
                "%aethersky_bank_balance%",
                "%aethersky_bank_formatted%",
                "%aethersky_bank_spendable%",
                "%aethersky_bank_cap%",
                "%aethersky_bank_cap_percent%",
                "%aethersky_bank_tier%",
                "%aethersky_bank_rank%",
                "%aethersky_bank_toggle%",
                "%aethersky_bank_tax_rate%",
                "%aethersky_bank_tenant_rent_rate%",
                "%aethersky_bank_daily_budget_left%",
                "%aethersky_bank_daily_withdraw_left%",
                "%aethersky_bank_contribution%",
                "%aethersky_bank_top_<1-10>_name%",
                "%aethersky_bank_top_<1-10>_balance%",
                "%aethersky_upgrade_<key>_level%",
                "%rel_aethersky_bank_can_spend%",
                "%rel_aethersky_tenant_allowed%"
        ));
        if (Bukkit.getServer() == null) return;
        var economySpi = new BankMachineEconomy(api, wallet, bank, () -> config);
        var services = Bukkit.getServicesManager();
        services.register(com.aether.economy.AetherEconomySPI.class, economySpi, api.plugin(),
                org.bukkit.plugin.ServicePriority.Normal);
        ctx.onCleanup(() -> {
            services.unregister(com.aether.economy.AetherEconomySPI.class, economySpi);
            economySpi.close();
        });
        proxy.refresh();
        var shops = new ShopLocationContextHook(api, () -> config.proxy().shopLocationContextHooks());
        ctx.onCleanup(shops);
        ctx.registerListener(shops);
        shops.attach();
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
        policies.reload(next);
        config = next;
        if (bank != null) bank.invalidateAllCapacities();
        messages.reload();
        context.api().placeholders().invalidateGlobal("bank");
        context.api().placeholders().invalidateGlobal("upgrade");
        if (Bukkit.getServer() != null) Bukkit.getGlobalRegionScheduler().run(context.api().plugin(), task -> proxy.refresh());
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

    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(org.bukkit.event.player.PlayerJoinEvent event) {
        var meta = context.api().players().meta(event.getPlayer().getUniqueId());
        if (meta.getOrDefault(TargetIslandResolver.AMBIGUOUS, false)) {
            meta.remove(TargetIslandResolver.AMBIGUOUS);
            messages.send(event.getPlayer(), "bank.choose-primary");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entered(IslandEnterEvent event) {
        UUID player = event.player().getUniqueId();
        if (TargetIslandResolver.member(event.island(), player)) {
            context.api().players().meta(player).set(TargetIslandResolver.LAST_VISITED, event.island().id().toString());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void left(IslandMemberLeaveEvent event) { clearBinding(event.playerId(), event.island().id()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void banned(IslandBanEvent event) { clearBinding(event.targetId(), event.island().id()); }

    private void clearBinding(UUID player, UUID island) {
        var meta = context.api().players().meta(player);
        String id = island.toString();
        if (meta.get(TargetIslandResolver.PRIMARY).filter(id::equals).isPresent()) meta.remove(TargetIslandResolver.PRIMARY);
        if (meta.get(TargetIslandResolver.LAST_VISITED).filter(id::equals).isPresent()) meta.remove(TargetIslandResolver.LAST_VISITED);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void deleted(IslandPostDeleteEvent event) {
        var island = event.island();
        clearBinding(island.owner(), island.id());
        island.membership().members().forEach(member -> clearBinding(member.playerId(), island.id()));
        Runnable liquidation = () -> {
            try {
                long amount = bank.transactionBalanceScaled(island.id());
                if (amount == 0) return;
                boolean destroy = config.settings().treasury().onIslandDelete() == BankConfig.Deletion.DESTROY;
                var wallet = context.api().economy();
                var debit = destroy ? bank.withdrawAtomic(island.id(), island.owner(), amount,
                        TxSource.ISLAND_DELETE_LIQUIDATE, "AetherSky", "delete")
                        : bank.withdrawSplit(island.id(), island.owner(), amount, TxSource.ISLAND_DELETE_LIQUIDATE, "AetherSky",
                        candidate -> wallet.depositScaled(island.owner(), amount));
                if (debit.success()) {
                    bank.cleanEmptyAccount(island.id());
                } else {
                    context.logger().error("Island bank liquidation retained its balance for {}: {}", island.id(), debit.errorCode());
                }
            } catch (IllegalStateException ex) {
                context.logger().error("Could not liquidate island bank " + island.id(), ex);
            }
        };
        if (Bukkit.getServer() != null) Bukkit.getGlobalRegionScheduler().run(context.api().plugin(), task -> liquidation.run());
        else liquidation.run();
    }

    private String placeholder(org.bukkit.OfflinePlayer player, com.aether.sky.api.island.Island island, String key) {
        String name = key.toLowerCase(Locale.ROOT);
        var economy = context.api().economy();
        if (name.equals("toggle")) return player == null ? "AUTO" : islands.mode(player.getUniqueId()).name();
        if (name.startsWith("top_")) {
            String[] parts = name.split("_");
            if (parts.length != 3) return null;
            try {
                int index = Integer.parseInt(parts[1]) - 1;
                var top = bank.topBalancesSnapshot();
                if (index < 0 || index >= top.size()) return "";
                return switch (parts[2]) {
                    case "name" -> top.get(index).islandName();
                    case "balance" -> economy.formatScaled(top.get(index).balanceScaled());
                    default -> null;
                };
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        long balance = island == null ? 0 : bank.cachedBalanceScaled(island.id());
        long cap = island == null ? 0 : bank.capacityScaled(island);
        return switch (name) {
            case "wallet" -> player == null ? "0" : economy.formatScaled(economy.balanceScaled(player.getUniqueId()));
            case "balance" -> MoneyMath.decimal(balance).toPlainString();
            case "formatted" -> economy.formatScaled(balance);
            case "spendable" -> {
                if (player == null) yield "0";
                long personal = economy.balanceScaled(player.getUniqueId());
                long accessible = island != null && TargetIslandResolver.member(island, player.getUniqueId())
                        && island.permissions().hasPermission(player.getUniqueId(), BankFlags.USE) ? balance : 0L;
                yield economy.formatScaled(MoneyMath.addClamped(personal, accessible));
            }
            case "cap" -> island == null ? "0" : economy.formatScaled(cap);
            case "cap_percent" -> {
                if (island == null || cap <= 0L || cap == Long.MAX_VALUE) yield "0%";
                int pct = (int) Math.min(100L, Math.round(100.0d * balance / cap));
                yield pct + "%";
            }
            case "tier" -> island == null || governance == null ? "1" : Integer.toString(governance.capacityTier(island.id()));
            case "rank" -> island == null ? "0" : Integer.toString(bank.rankOf(island.id()));
            case "tax_rate" -> island == null ? "0%" : String.format(Locale.ROOT, "%.0f%%", config.taxRate(island) * 100.0d);
            case "tenant_rent_rate" -> {
                if (island == null) yield "off";
                double r = island.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1d);
                yield r < 0 ? "off" : String.format(Locale.ROOT, "%.0f%%", r * 100.0d);
            }
            case "daily_budget_left" -> {
                if (island == null || player == null || governance == null) yield "0";
                long rem = governance.remainingDailyBudget(island, player.getUniqueId(), false);
                yield rem < 0 ? "unlimited" : economy.formatScaled(rem);
            }
            case "daily_withdraw_left" -> {
                if (island == null || player == null || governance == null) yield "0";
                long rem = governance.remainingDailyBudget(island, player.getUniqueId(), true);
                yield rem < 0 ? "unlimited" : economy.formatScaled(rem);
            }
            case "contribution" -> (island == null || player == null || governance == null)
                    ? "0"
                    : economy.formatScaled(governance.memberNetContribution(island.id(), player.getUniqueId()));
            default -> null;
        };
    }

    private String upgradePlaceholder(org.bukkit.OfflinePlayer player, com.aether.sky.api.island.Island island, String key) {
        if (island == null || governance == null || key == null) return null;
        String lower = key.toLowerCase(Locale.ROOT);
        if (lower.endsWith("_level")) {
            String upKey = lower.substring(0, lower.length() - 6);
            return Integer.toString(governance.upgradeLevel(island.id(), upKey));
        }
        if (lower.endsWith("_active")) {
            String upKey = lower.substring(0, lower.length() - 7);
            return String.valueOf(governance.isUpgradeActive(island.id(), upKey));
        }
        return null;
    }
}
