package com.aether.sky.addon.bank.proxy;

import com.aether.sky.addon.bank.BankConfig;
import com.aether.sky.addon.bank.IslandBankServiceImpl;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService.BankTxResult;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.aether.sky.addon.bank.proxy.CallerPolicyResolver.PaymentMode.*;
import static com.aether.sky.addon.bank.proxy.SmartEconomyRouter.*;
import static net.milkbowl.vault.economy.EconomyResponse.ResponseType.*;

public final class DirectVaultEconomyProxy implements Economy, VaultProxyHost.Binding {
    private static final String BANK_PREFIX = "aethersky:";
    private static final EconomyResponse UNAVAILABLE = failure("economy-unavailable");

    private record Backend(Economy raw, boolean active, boolean threadSafe) {}
    private record Destination(UUID actor, Island island, String caller, CallerPolicyResolver.Rule rule) {}
    private record CallerCounter(String displayName, LongAdder count) {}

    private static final Object[] WALLET_LOCKS = new Object[64];
    static {
        java.util.Arrays.setAll(WALLET_LOCKS, index -> new Object());
    }

    private final AetherSkyProvider api;
    private final IslandBankServiceImpl bank;
    private final Supplier<BankConfig> config;
    private final CallerPolicyResolver policy;
    private final SmartEconomyRouter router;
    private final GlobalWalletCalls calls;
    private final ThreadLocal<Boolean> activeWrite = new ThreadLocal<>();
    private final ConcurrentHashMap<String, CallerCounter> counts = new ConcurrentHashMap<>();
    private volatile Backend backend;
    private volatile Boolean debug;

    DirectVaultEconomyProxy(AetherSkyProvider api, IslandBankServiceImpl bank, Supplier<BankConfig> config,
                            CallerPolicyResolver policy, SmartEconomyRouter router, GlobalWalletCalls calls) {
        this.api = api;
        this.bank = bank;
        this.config = config;
        this.policy = policy;
        this.router = router;
        this.calls = calls;
    }

    @Override public void bind(Object delegate, boolean active, boolean providerThreadSafe) {
        Backend current = backend;
        if (delegate == null) backend = null;
        else if (current == null || current.raw() != delegate || current.active() != active || current.threadSafe() != providerThreadSafe) {
            backend = new Backend((Economy) delegate, active, providerThreadSafe);
        }
    }

    @Override public void debug(boolean enabled) { debug = enabled; }

    @Override public String status() {
        Backend current = backend;
        if (current == null) return "inactive";
        return (current.active() ? "active" : "inactive")
                + " (backend=" + current.raw().getName() + ", threadSafe=" + current.threadSafe()
                + ", preventOverdraft=" + config.get().proxy().preventPersonalOverdraft() + ") "
                + counts.values().stream()
                .sorted(Comparator.comparingLong((CallerCounter counter) -> counter.count().sum()).reversed()
                        .thenComparing(CallerCounter::displayName))
                .limit(10).map(counter -> counter.displayName() + "=" + counter.count().sum()).toList();
    }

    @Override public boolean isEnabled() { var b = backend; return b != null && b.raw().isEnabled(); }
    // EssentialsX uses the backend name to identify its own Vault adapter and avoid recursive routing.
    @Override public String getName() { var b = backend; return b == null ? "AS-Bank" : b.raw().getName(); }
    @Override public int fractionalDigits() { var b = backend; return b == null ? 2 : b.raw().fractionalDigits(); }
    @Override public String format(double amount) { var b = backend; return b == null ? Double.toString(amount) : b.raw().format(amount); }
    @Override public String currencyNamePlural() { var b = backend; return b == null ? "" : b.raw().currencyNamePlural(); }
    @Override public String currencyNameSingular() { var b = backend; return b == null ? "" : b.raw().currencyNameSingular(); }

    @Override public boolean hasAccount(OfflinePlayer player) { var b = backend; return b != null && b.raw().hasAccount(player); }
    @Override public boolean hasAccount(OfflinePlayer player, String world) { var b = backend; return b != null && b.raw().hasAccount(player, world); }
    @Override public boolean hasAccount(String name) { var b = backend; return b != null && b.raw().hasAccount(name); }
    @Override public boolean hasAccount(String name, String world) { var b = backend; return b != null && b.raw().hasAccount(name, world); }

    @Override public boolean createPlayerAccount(OfflinePlayer player) { var b = backend; return b != null && b.raw().createPlayerAccount(player); }
    @Override public boolean createPlayerAccount(OfflinePlayer player, String world) { var b = backend; return b != null && b.raw().createPlayerAccount(player, world); }
    @Override public boolean createPlayerAccount(String name) { var b = backend; return b != null && b.raw().createPlayerAccount(name); }
    @Override public boolean createPlayerAccount(String name, String world) { var b = backend; return b != null && b.raw().createPlayerAccount(name, world); }

    @Override public double getBalance(OfflinePlayer player) { return balance(player, null, null); }
    @Override public double getBalance(OfflinePlayer player, String world) { return balance(player, null, world); }
    @Override public double getBalance(String name) { return balance(null, name, null); }
    @Override public double getBalance(String name, String world) { return balance(null, name, world); }

    @Override public boolean has(OfflinePlayer player, double amount) { return has(player, null, null, amount); }
    @Override public boolean has(OfflinePlayer player, String world, double amount) { return has(player, null, world, amount); }
    @Override public boolean has(String name, double amount) { return has(null, name, null, amount); }
    @Override public boolean has(String name, String world, double amount) { return has(null, name, world, amount); }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, double amount) { return deposit(player, null, null, amount, null, null); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String world, double amount) { return deposit(player, null, world, amount, null, null); }
    @Override public EconomyResponse depositPlayer(String name, double amount) { return deposit(null, name, null, amount, null, null); }
    @Override public EconomyResponse depositPlayer(String name, String world, double amount) { return deposit(null, name, world, amount, null, null); }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) { return withdraw(player, null, null, amount); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String world, double amount) { return withdraw(player, null, world, amount); }
    @Override public EconomyResponse withdrawPlayer(String name, double amount) { return withdraw(null, name, null, amount); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double amount) { return withdraw(null, name, world, amount); }

    private double balance(OfflinePlayer player, String name, String world) {
        Backend b = backend;
        if (b == null) return 0;
        Destination to = destination(b, player, name, false, null, null);
        if (to == null) return rawBalance(b.raw(), player, name, world);
        if (to.rule().payment() == BANK_ONLY) return MoneyMath.fromScaled(bank.cachedBalanceScaled(to.island().id()));
        double personal = rawBalance(b.raw(), player, name, world);
        if (ServerThreadClassifier.classify(api.isFolia()) == ServerThreadClassifier.ThreadKind.ASYNC_WORKER) return personal;
        return personal + MoneyMath.fromScaled(bank.cachedBalanceScaled(to.island().id()));
    }

    private boolean has(OfflinePlayer player, String name, String world, double amount) {
        Backend b = backend;
        if (b == null || !valid(amount)) return false;
        if (amount == 0) return true;
        Destination to = destination(b, player, name, false, null, null);
        boolean preventOverdraft = to == null ? config.get().proxy().preventPersonalOverdraft() : to.rule().preventOverdraft();
        if (to == null) return walletHas(b.raw(), player, name, world, amount, preventOverdraft);
        long scaled = routedAmount(amount);
        if (scaled == 0) {
            return config.get().proxy().subCentPolicy() != BankConfig.SubCentPolicy.REJECT
                    && walletHas(b.raw(), player, name, world, amount, preventOverdraft);
        }
        long balance = bank.cachedBalanceScaled(to.island().id());
        if (balance >= scaled) return true;
        return to.rule().payment() != BANK_ONLY
                && walletHas(b.raw(), player, name, world, MoneyMath.fromScaled(scaled - balance), preventOverdraft);
    }

    private EconomyResponse deposit(OfflinePlayer player, String name, String world, double value, UUID anchor, String caller) {
        Backend b = backend;
        if (b == null) return UNAVAILABLE;
        if (!valid(value)) return failure("invalid-amount");
        Destination to = destination(b, player, name, true, anchor, caller);
        if (to == null) return rawWrite(b, player, name, world, true, value, false);
        long amount = routedAmount(value);
        if (amount == 0 && value > 0) {
            return config.get().proxy().subCentPolicy() == BankConfig.SubCentPolicy.REJECT ? failure("below-currency-precision")
                    : rawWrite(b, player, name, world, true, value, true);
        }
        TxSource source = caller == null ? TxSource.VAULT_PROXY_INCOME : TxSource.ECOSYSTEM_DIRECT;
        long share = MoneyMath.multiplyRate(amount, to.rule().share());
        long cap = bank.capacityScaled(to.island());
        BankTxResult pure = pureDeposit(to, amount, share, cap, source);
        if (pure != null) return response(pure, amount);
        if (marshal(b, true, false)) {
            return calls.await(() -> backend == b ? splitDeposit(b, to, amount, share, cap, source, player, name, world) : UNAVAILABLE,
                    UNAVAILABLE, config.get().proxy().syncMarshalTimeoutMs());
        }
        return splitDeposit(b, to, amount, share, cap, source, player, name, world);
    }

    private @Nullable BankTxResult pureDeposit(Destination to, long amount, long share, long cap, TxSource source) {
        if (share != amount) return null;
        BankTxResult result = bank.depositExact(to.island().id(), to.actor(), amount, cap, source, to.caller());
        return result.success() || to.rule().rejectOverflow() || !"bank-cap-reached".equals(result.errorCode()) ? result : null;
    }

    private EconomyResponse splitDeposit(Backend b, Destination to, long amount, long share, long cap,
                                         TxSource source, OfflinePlayer player, String name, String world) {
        activeWrite.set(true);
        try {
            return response(router.splitDeposit(to.island(), to.actor(), amount, share, cap, to.rule(), to.caller(),
                    source, b.raw(), player, name, world), amount);
        } finally {
            activeWrite.remove();
        }
    }

    private EconomyResponse withdraw(OfflinePlayer player, String name, String world, double value) {
        Backend b = backend;
        if (b == null) return UNAVAILABLE;
        if (!valid(value)) return failure("invalid-amount");
        Destination to = destination(b, player, name, false, null, null);
        if (to == null) return rawWrite(b, player, name, world, false, value, false);
        long amount = routedAmount(value);
        if (amount == 0 && value > 0) {
            return config.get().proxy().subCentPolicy() == BankConfig.SubCentPolicy.REJECT ? failure("below-currency-precision")
                    : rawWrite(b, player, name, world, false, value, true, to.rule().preventOverdraft(), true);
        }
        BankTxResult pure = pureWithdrawal(to, amount);
        if (pure != null) return response(pure, amount);
        if (marshal(b, true, false)) {
            return calls.await(() -> backend == b ? response(splitWithdrawal(b, to, amount, player, name, world).result(), amount)
                    : UNAVAILABLE, UNAVAILABLE, config.get().proxy().syncMarshalTimeoutMs());
        }
        return response(splitWithdrawal(b, to, amount, player, name, world).result(), amount);
    }

    private @Nullable BankTxResult pureWithdrawal(Destination to, long amount) {
        if (to.rule().payment() == PERSONAL_FIRST_THEN_BANK) return null;
        var debit = bank.withdrawAtomic(to.island().id(), to.actor(), amount, TxSource.VAULT_PROXY_EXPENSE, to.caller(), "");
        return debit.success() || to.rule().payment() == BANK_ONLY || !"insufficient-funds".equals(debit.errorCode()) ? debit : null;
    }

    private SmartEconomyRouter.Withdrawal splitWithdrawal(Backend b, Destination to, long amount, OfflinePlayer player,
                                                           String name, String world) {
        if (Boolean.TRUE.equals(activeWrite.get())) {
            return new SmartEconomyRouter.Withdrawal(new BankTxResult(false, 0, 0, 0, "wallet-busy"), 0, 0);
        }
        synchronized (walletLock(to.actor())) {
            activeWrite.set(true);
            try {
                return router.splitWithdrawal(to.island(), to.actor(), amount, to.rule(), to.caller(),
                        b.raw(), player, name, world);
            } finally {
                activeWrite.remove();
            }
        }
    }

    public boolean depositAt(OfflinePlayer player, double amount, String world, int x, int z, String plugin) {
        UUID anchor = api.spatial().getIslandAt(world, x, z).map(Island::id).orElse(null);
        return success(deposit(player, null, null, amount, anchor, plugin));
    }

    public CompletableFuture<Boolean> depositAtAsync(OfflinePlayer player, double value, String world, int x, int z, String plugin) {
        Backend b = backend;
        if (b == null || !valid(value) || !api.plugin().isEnabled()) return CompletableFuture.completedFuture(false);
        UUID anchor = api.spatial().getIslandAt(world, x, z).map(Island::id).orElse(null);
        Destination to = destination(b, player, null, true, anchor, plugin);
        long amount = routedAmount(value);
        if (to == null || amount == 0 && value > 0) {
            if (to != null && config.get().proxy().subCentPolicy() == BankConfig.SubCentPolicy.REJECT) {
                return CompletableFuture.completedFuture(false);
            }
            if (marshal(b, true, true)) {
                return calls.submit(() -> backend == b && success(writeWallet(b, player, null, null, true, value, false)),
                        false, config.get().proxy().syncMarshalTimeoutMs());
            }
            return CompletableFuture.completedFuture(success(writeWallet(b, player, null, null, true, value, false)));
        }
        long share = MoneyMath.multiplyRate(amount, to.rule().share());
        long cap = bank.capacityScaled(to.island());
        BankTxResult pure = pureDeposit(to, amount, share, cap, TxSource.ECOSYSTEM_DIRECT);
        if (pure != null) return CompletableFuture.completedFuture(pure.success());
        if (marshal(b, true, true)) {
            return calls.submit(() -> backend == b && success(splitDeposit(b, to, amount, share, cap,
                    TxSource.ECOSYSTEM_DIRECT, player, null, null)), false, config.get().proxy().syncMarshalTimeoutMs());
        }
        return CompletableFuture.completedFuture(success(splitDeposit(b, to, amount, share, cap,
                TxSource.ECOSYSTEM_DIRECT, player, null, null)));
    }

    public @Nullable BooleanSupplier withdrawRefundable(OfflinePlayer player, double value) {
        Backend b = backend;
        if (b == null || !valid(value)) return null;
        if (value == 0) return () -> true;
        Destination to = destination(b, player, null, false, null, null);
        long amount = routedAmount(value);
        if (to == null || amount == 0) {
            boolean preventOverdraft = to == null ? config.get().proxy().preventPersonalOverdraft() : to.rule().preventOverdraft();
            if (to != null && config.get().proxy().subCentPolicy() == BankConfig.SubCentPolicy.REJECT
                    || !success(rawWrite(b, player, null, null, false, value, to != null, preventOverdraft, true))) return null;
            return once(() -> success(rawWrite(b, player, null, null, true, value, true, false, false)));
        }
        BankTxResult pure = pureWithdrawal(to, amount);
        if (pure != null) {
            return pure.success() ? once(() -> router.refundBank(to.island(), to.actor(), amount, to.caller())) : null;
        }
        SmartEconomyRouter.Withdrawal withdrawal = marshal(b, true, false)
                ? calls.await(() -> backend == b ? splitWithdrawal(b, to, amount, player, null, null) : null,
                        null, config.get().proxy().syncMarshalTimeoutMs())
                : splitWithdrawal(b, to, amount, player, null, null);
        if (withdrawal == null || !withdrawal.result().success()) return null;
        return once(() -> {
            boolean bankRefund = router.refundBank(to.island(), to.actor(), withdrawal.bankPart(), to.caller());
            boolean walletRefund = withdrawal.personalPart() == 0 || success(rawWrite(b, player, null, null,
                    true, MoneyMath.fromScaled(withdrawal.personalPart()), true, false, false));
            return bankRefund && walletRefund;
        });
    }

    private static BooleanSupplier once(BooleanSupplier refund) {
        AtomicBoolean used = new AtomicBoolean();
        return () -> used.compareAndSet(false, true) && refund.getAsBoolean();
    }

    private EconomyResponse rawWrite(Backend b, OfflinePlayer player, String name, String world,
                                      boolean deposit, double value, boolean routed) {
        return rawWrite(b, player, name, world, deposit, value, routed, config.get().proxy().preventPersonalOverdraft(), true);
    }

    private EconomyResponse rawWrite(Backend b, OfflinePlayer player, String name, String world,
                                      boolean deposit, double value, boolean routed, boolean preventOverdraft,
                                      boolean requireCurrentBackend) {
        if (Boolean.TRUE.equals(activeWrite.get())) return failure("wallet-busy");
        boolean marshalWallet = requireCurrentBackend ? marshal(b, routed, false)
                : marshalWallet(b, config.get().proxy(), false);
        if (marshalWallet) {
            return calls.await(() -> !requireCurrentBackend || backend == b
                            ? writeWallet(b, player, name, world, deposit, value, preventOverdraft) : UNAVAILABLE,
                    UNAVAILABLE, config.get().proxy().syncMarshalTimeoutMs());
        }
        return writeWallet(b, player, name, world, deposit, value, preventOverdraft);
    }

    private EconomyResponse writeWallet(Backend b, OfflinePlayer player, String name, String world,
                                         boolean deposit, double amount, boolean preventOverdraft) {
        if (Boolean.TRUE.equals(activeWrite.get())) return failure("wallet-busy");
        activeWrite.set(true);
        try {
            if (deposit || !preventOverdraft) return rawTransfer(b.raw(), player, name, world, deposit, amount);
            UUID uuid = player == null ? playerId(name) : player.getUniqueId();
            Object key = uuid == null ? CallerPolicyResolver.normalize(name) : uuid;
            synchronized (walletLock(key)) {
                if (!walletHas(b.raw(), player, name, world, amount, true)) return failure("insufficient-funds");
                return rawTransfer(b.raw(), player, name, world, false, amount);
            }
        } finally {
            activeWrite.remove();
        }
    }

    private static Object walletLock(Object key) {
        return WALLET_LOCKS[key.hashCode() & (WALLET_LOCKS.length - 1)];
    }

    private boolean marshal(Backend b, boolean routed, boolean asyncApi) {
        var settings = config.get().proxy();
        if (!asyncApi && (!b.active() || !routed && !settings.marshalUnroutedAsyncWrites())) return false;
        return marshalWallet(b, settings, asyncApi);
    }

    private boolean marshalWallet(Backend b, BankConfig.ProxySettings settings, boolean asyncApi) {
        boolean applies = switch (settings.asyncMarshalMode()) {
            case OFF -> false;
            case AUTO -> !b.threadSafe();
            case ROUTED_WRITES -> true;
            case ECOSYSTEM_ASYNC_ONLY -> asyncApi;
        };
        if (!applies) return false;
        var thread = ServerThreadClassifier.classify(api.isFolia());
        return thread == ServerThreadClassifier.ThreadKind.ASYNC_WORKER
                || asyncApi && thread == ServerThreadClassifier.ThreadKind.FOLIA_REGION_TICK;
    }

    private @Nullable Destination destination(Backend b, OfflinePlayer player, String name, boolean income,
                                               UUID explicitAnchor, String explicitCaller) {
        if (!b.active() || !policy.hasActiveRules(income)) return null;
        UUID actor = player == null ? playerId(name) : player.getUniqueId();
        if (actor == null || explicitAnchor == null && !api.spatial().hasIslandContext(actor)
                && !ShopLocationContextHook.hasActiveContext()) return null;
        if (Boolean.TRUE.equals(activeWrite.get())) return null;
        CallerPolicyResolver.Match match = explicitCaller == null
                ? policy.resolveCaller(income) : policy.explicit(explicitCaller, income);
        String caller = match == null ? "" : match.displayName();
        CallerPolicyResolver.Rule rule = match == null ? null : match.rule();
        UUID anchor = explicitCaller == null ? ShopLocationContextHook.current(caller) : explicitAnchor;
        Island island = rule == null || explicitCaller != null && anchor == null
                && rule.scope() == CallerPolicyResolver.Scope.CURRENT_ISLAND_ONLY ? null
                : router.target(actor, Bukkit.getPlayer(actor) != null, anchor, rule, income);
        if (Boolean.TRUE.equals(debug) || debug == null && config.get().proxy().debugCallerTrace()) {
            api.plugin().getLogger().info("Vault channel=" + (income ? "income" : "expense") + " caller=" + caller
                    + " matched=" + (rule != null) + " reason=" + (rule == null ? "filter" : island == null ? "no-eligible-island" : "routed")
                    + " island=" + (island == null ? "-" : island.id()));
        }
        if (island == null) return null;
        counts.computeIfAbsent(match.key(), key -> new CallerCounter(caller, new LongAdder())).count().increment();
        return new Destination(actor, island, caller, rule);
    }

    private UUID playerId(String name) {
        if (name == null) return null;
        var known = api.players().resolveUuid(name);
        if (known.isPresent()) return known.get();
        var online = Bukkit.getPlayerExact(name);
        return online == null ? null : online.getUniqueId();
    }

    private long routedAmount(double value) {
        long amount = MoneyMath.toScaled(value);
        return amount == 0 && value > 0 && config.get().proxy().subCentPolicy() == BankConfig.SubCentPolicy.ROUND_UP_MIN_CENT
                ? 1 : amount;
    }

    private static boolean valid(double amount) {
        return Double.isFinite(amount) && amount >= 0 && amount < MoneyMath.fromScaled(Long.MAX_VALUE);
    }

    private static boolean success(EconomyResponse response) { return response != null && response.transactionSuccess(); }
    private static EconomyResponse failure(String reason) { return new EconomyResponse(0, 0, FAILURE, reason); }

    private static EconomyResponse response(BankTxResult result, long amount) {
        return new EconomyResponse(result.success() ? MoneyMath.fromScaled(amount) : 0,
                MoneyMath.fromScaled(result.newBalanceScaled()), result.success() ? SUCCESS : FAILURE,
                result.errorCode() == null ? "" : result.errorCode());
    }

    private boolean exposes(Backend b) { return b.active() && config.get().proxy().exposeVaultBankApi(); }

    private boolean managed(Backend b, String account) {
        return exposes(b) && account != null && account.startsWith(BANK_PREFIX);
    }

    private @Nullable Island bankIsland(String account) {
        try {
            return api.spatial().getIslandById(UUID.fromString(account.substring(BANK_PREFIX.length()))).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Override public boolean hasBankSupport() {
        Backend b = backend;
        return b != null && (exposes(b) || b.raw().hasBankSupport());
    }

    @Override public List<String> getBanks() {
        Backend b = backend;
        if (b == null) return List.of();
        List<String> raw = b.raw().getBanks();
        if (!exposes(b)) return raw;
        var names = raw == null ? new LinkedHashSet<String>() : new LinkedHashSet<>(raw);
        api.spatial().allActiveIslands().forEach(island -> names.add(BANK_PREFIX + island.id()));
        return List.copyOf(names);
    }

    @Override public EconomyResponse createBank(String name, OfflinePlayer player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? managedAccount() : b.raw().createBank(name, player);
    }

    @Override public EconomyResponse createBank(String name, String player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? managedAccount() : b.raw().createBank(name, player);
    }

    @Override public EconomyResponse deleteBank(String name) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? managedAccount() : b.raw().deleteBank(name);
    }

    private static EconomyResponse managedAccount() {
        return new EconomyResponse(0, 0, NOT_IMPLEMENTED, "Accounts are managed by AetherSky");
    }

    @Override public EconomyResponse bankBalance(String name) {
        Backend b = backend;
        if (b == null) return UNAVAILABLE;
        if (!managed(b, name)) return b.raw().bankBalance(name);
        Island island = bankIsland(name);
        return island == null ? failure("unknown-bank") : bankResponse(true, bank.cachedBalanceScaled(island.id()), "");
    }

    @Override public EconomyResponse bankHas(String name, double amount) {
        Backend b = backend;
        if (b == null) return UNAVAILABLE;
        if (!managed(b, name)) return b.raw().bankHas(name, amount);
        String error = bankAmountError(amount);
        if (error != null) return failure(error);
        Island island = bankIsland(name);
        if (island == null) return failure("unknown-bank");
        long balance = bank.cachedBalanceScaled(island.id());
        return bankResponse(balance >= MoneyMath.toScaled(amount), balance, "insufficient-funds");
    }

    @Override public EconomyResponse bankDeposit(String name, double amount) { return bankTransfer(name, amount, true); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return bankTransfer(name, amount, false); }

    private EconomyResponse bankTransfer(String name, double value, boolean income) {
        Backend b = backend;
        if (b == null) return UNAVAILABLE;
        if (!managed(b, name)) {
            if (marshal(b, false, false)) {
                return calls.await(() -> backend == b ? nativeWalletTransfer(b.raw(), name, value, income) : UNAVAILABLE,
                        UNAVAILABLE, config.get().proxy().syncMarshalTimeoutMs());
            }
            return nativeWalletTransfer(b.raw(), name, value, income);
        }
        String error = bankAmountError(value);
        if (error != null) return failure(error);
        Island island = bankIsland(name);
        if (island == null) return failure("unknown-bank");
        var match = policy.hasActiveRules(income) ? policy.resolveCaller(income) : null;
        if (match == null || match.rule() == null) return failure("caller-not-allowed");
        long amount = MoneyMath.toScaled(value);
        BankTxResult result = income
                ? bank.depositExact(island.id(), null, amount, bank.capacityScaled(island), TxSource.VAULT_BANK_API, match.displayName())
                : bank.withdrawAtomic(island.id(), null, amount, TxSource.VAULT_BANK_API, match.displayName(), "");
        return response(result, amount);
    }

    private static EconomyResponse nativeWalletTransfer(Economy raw, String name, double value, boolean income) {
        return income ? raw.bankDeposit(name, value) : raw.bankWithdraw(name, value);
    }

    private static @Nullable String bankAmountError(double value) {
        if (!valid(value)) return "invalid-amount";
        return value > 0 && MoneyMath.toScaled(value) == 0 ? "below-currency-precision" : null;
    }

    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? bankMembership(name, player.getUniqueId(), true) : b.raw().isBankOwner(name, player);
    }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? bankMembership(name, player.getUniqueId(), false) : b.raw().isBankMember(name, player);
    }
    @Override public EconomyResponse isBankOwner(String name, String player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? bankMembership(name, playerId(player), true) : b.raw().isBankOwner(name, player);
    }
    @Override public EconomyResponse isBankMember(String name, String player) {
        Backend b = backend;
        return b == null ? UNAVAILABLE : managed(b, name) ? bankMembership(name, playerId(player), false) : b.raw().isBankMember(name, player);
    }

    private EconomyResponse bankMembership(String name, UUID player, boolean ownerOnly) {
        Island island = bankIsland(name);
        if (island == null) return failure("unknown-bank");
        boolean allowed = player != null && (ownerOnly ? island.owner().equals(player) : TargetIslandResolver.member(island, player));
        return bankResponse(allowed, bank.cachedBalanceScaled(island.id()), "not-a-bank-member");
    }

    private static EconomyResponse bankResponse(boolean passed, long balance, String reason) {
        return new EconomyResponse(0, MoneyMath.fromScaled(balance), passed ? SUCCESS : FAILURE, passed ? "" : reason);
    }
}
