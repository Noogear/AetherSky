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
        } catch (java.sql.SQLException ex) {
            throw new IllegalStateException("Could not initialize island bank ledger", ex);
        }
        ctx.onCleanup(bank);
        ctx.registerService(IslandBankService.class, bank, ServicePriority.HIGH);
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
        commands = new BankCommands(ctx, bank, islands, proxy, messages, () -> config);
        commands.register();
        ctx.registerPlaceholder("bank", this::placeholder);
        if (Bukkit.getServer() == null) return;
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
        messages.reload();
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
                boolean destroy = "DESTROY".equalsIgnoreCase(config.yaml().getString("bank.on-island-delete", "REFUND_OWNER"));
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
        return switch (name) {
            case "balance" -> MoneyMath.decimal(balance).toPlainString();
            case "formatted" -> economy.formatScaled(balance);
            case "cap" -> island == null ? "0" : economy.formatScaled(bank.capacityScaled(island));
            case "rank" -> island == null ? "0" : Integer.toString(bank.rankOf(island.id()));
            default -> null;
        };
    }
}
