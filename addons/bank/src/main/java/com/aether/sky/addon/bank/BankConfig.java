package com.aether.sky.addon.bank;

import com.aether.config.annotation.Default;
import com.aether.config.annotation.Version;
import com.aether.config.bind.UnknownKeyPolicy;
import com.aether.config.core.ConfigManager;
import com.aether.config.bind.SyncMode;
import com.aether.config.yaml.YamlFormat;
import com.aether.economy.AetherEconomySPI.FundingPolicy;
import com.aether.sky.addon.bank.proxy.CallerPolicyResolver;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.economy.MoneyMath;

import java.io.IOException;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public final class BankConfig {
    public enum Profile { COOP_SHARED, COMMERCIAL_TAX, ECOSYSTEM_ONLY }
    public enum MachineOverflow { OVERFLOW_TO_PERSONAL, REJECT_OVERFLOW }
    public enum SubCentPolicy { PASS_THROUGH, ROUND_UP_MIN_CENT, REJECT }
    public enum AsyncMarshalMode { AUTO, ROUTED_WRITES, ECOSYSTEM_ASYNC_ONLY, OFF }
    public enum AmbiguousFallback { FALLBACK_PERSONAL, MOST_RECENT_VISITED }
    public enum Deletion { REFUND_OWNER, DESTROY }
    public enum InsufficientFunds { WARN, DEBT, SUSPEND_BUFFS }

    @Version(value = 4, key = "config-version")
    public record Settings(
            @Default("COMMERCIAL_TAX") Profile profile,
            Treasury treasury,
            ExternalShopBridge externalShopBridge,
            Interest interest,
            Upkeep upkeep,
            Machines machines,
            Governance governance,
            Upgrades upgrades
    ) {}

    public record Treasury(
            @Default("true") boolean enabled,
            @Default("10000000") double defaultCapacity,
            @Default("0.01") double minTransaction,
            @Default("REFUND_OWNER") Deletion onIslandDelete,
            @Default("30") int ledgerRetentionDays,
            @Default("500") int ledgerMaxEntriesPerIsland,
            @Default("Asia/Shanghai") String dailyBudgetResetTimezone,
            @Default("10") int stalePendingMinutes,
            Coalescing ledgerCoalescing
    ) {}

    public record Coalescing(@Default("true") boolean enabled, @Default("5") int windowSeconds,
                             @Default("10000") double maxCoalesceAmount) {}

    public record ExternalShopBridge(
            Boolean enabled,
            @Default("true") boolean followCoreVaultToggle,
            @Default("true") boolean exposeVaultBankApi,
            @Default("false") boolean debugCallerTrace,
            @Default("") String defaultGamemode,
            @Default("PASS_THROUGH") SubCentPolicy subCentPolicy,
            WalletMarshalling asyncWalletMarshalling,
            MultiIsland multiIsland,
            Channel income,
            Channel expense
    ) {}

    public record WalletMarshalling(@Default("AUTO") AsyncMarshalMode mode,
                                    @Default("false") boolean marshalUnroutedAsyncWrites,
                                    @Default("2500") long syncTimeoutMs,
                                    Set<String> threadSafeProviders) {}

    public record MultiIsland(@Default("false") boolean allowCoopRouting,
                              @Default("true") boolean preferExplicitPrimary,
                              @Default("true") boolean preferOwnerOverMember,
                              @Default("FALLBACK_PERSONAL") AmbiguousFallback ambiguousFallback,
                              @Default("true") boolean shopLocationContextHooks) {}

    public record Channel(@Default("true") boolean enabled,
                          @Default("WHITELIST") Filter filterMode,
                          List<String> whitelistPlugins,
                          List<String> blacklistPlugins,
                          CallerPolicyResolver.Scope scope,
                          FundingPolicy fundingPolicy,
                          Double defaultBankShare,
                          Boolean respectPlayerMode,
                          Boolean requireSpendPermission,
                          MachineOverflow onBankFull,
                          Boolean preventPersonalOverdraft,
                          Map<String, Override> pluginOverrides) {}

    public enum Filter { WHITELIST, BLACKLIST }

    public record Override(CallerPolicyResolver.Scope scope, FundingPolicy fundingPolicy,
                           Double bankShare, Boolean respectPlayerMode, Boolean requireSpendPermission,
                           MachineOverflow onBankFull, Boolean preventPersonalOverdraft) {}

    public record Interest(@Default("false") boolean enabled, @Default("24") int intervalHours,
                           @Default("7") int activityDays, @Default("100000") double firstTierLimit,
                           @Default("0.01") double firstTierRate, @Default("0.002") double excessRate,
                           @Default("5000") double maxInterest) {}

    public record Upkeep(@Default("false") boolean enabled, @Default("0") double perRadiusBlock,
                         @Default("0") double perValuationPoint,
                         @Default("SUSPEND_BUFFS") InsufficientFunds insufficientFunds) {}

    public record Machines(@Default("OVERFLOW_TO_PERSONAL") MachineOverflow onBankFull, Set<String> freeWorlds,
                           TenantRent tenantRent) {}

    public record TenantRent(@Default("true") boolean enabled, @Default("0.05") double minRate,
                             @Default("0.50") double maxRate, @Default("0.15") double defaultRate) {}

    public record RoleBudgetSpec(
            @Default("5000.0") double dailySpendLimit,
            @Default("0.0") double dailyWithdrawLimit
    ) {}

    public record Governance(
            Double defaultTaxRate,
            @Default("0") double minTaxRate,
            @Default("1") double maxTaxRate,
            @Default("false") boolean allowPlayerPersonalBypass,
            Map<String, RoleBudgetSpec> defaultRoleBudgets
    ) {}

    public record CapacityTier(
            @Default("1") int tier,
            @Default("100000.0") double capacity,
            @Default("0.0") double cost
    ) {}

    public record StepUpgradeSpec(
            @Default("5") int maxLevel,
            @Default("5") int bonusPerLevel,
            @Default("25000.0") double baseCost,
            @Default("2.0") double costMultiplier
    ) {}

    public record BuffUpkeepSpec(
            @Default("2500.0") double islandFlyCostPerCycle,
            @Default("5000.0") double machineBoostCostPerCycle,
            @Default("0.10") double machineBoostFactor
    ) {}

    public record Upgrades(
            List<CapacityTier> capacityTiers,
            StepUpgradeSpec radius,
            StepUpgradeSpec minionSlots,
            StepUpgradeSpec sellChestSlots,
            BuffUpkeepSpec buffUpkeep
    ) {
        public static final Upgrades DEFAULTS = new Upgrades(
                List.of(
                        new CapacityTier(1, 100_000.0, 0.0),
                        new CapacityTier(2, 1_000_000.0, 50_000.0),
                        new CapacityTier(3, 10_000_000.0, 500_000.0),
                        new CapacityTier(4, 100_000_000.0, 5_000_000.0)
                ),
                new StepUpgradeSpec(5, 10, 25_000.0, 2.0),
                new StepUpgradeSpec(5, 2, 50_000.0, 2.0),
                new StepUpgradeSpec(5, 2, 40_000.0, 2.0),
                new BuffUpkeepSpec(2_500.0, 5_000.0, 0.10)
        );
    }

    public record ProxySettings(boolean enabled, boolean followCoreVaultToggle, boolean exposeVaultBankApi,
                                boolean debugCallerTrace, boolean preventPersonalOverdraft, String defaultGameMode,
                                SubCentPolicy subCentPolicy, AsyncMarshalMode asyncMarshalMode, boolean marshalUnroutedAsyncWrites,
                                long syncMarshalTimeoutMs, Set<String> threadSafeProviders,
                                boolean allowCoopRouting, boolean preferExplicitPrimary, boolean preferOwnerOverMember,
                                AmbiguousFallback ambiguousFallback, boolean shopLocationContextHooks,
                                CallerPolicyResolver.Policy income, CallerPolicyResolver.Policy expense) {}

    private final Settings settings;
    private final long capacity;
    private final long minimum;
    private final long coalesceMillis;
    private final long coalesceAmount;
    private final long stalePendingMillis;
    private final ProxySettings proxy;
    private final Set<String> freeWorlds;
    private final double taxRate;
    private final ZoneId budgetTimezone;
    private final Upgrades upgrades;

    BankConfig(Settings settings) {
        this.settings = settings;
        var treasury = settings.treasury();
        ZoneId tz;
        try {
            tz = ZoneId.of(treasury.dailyBudgetResetTimezone() == null || treasury.dailyBudgetResetTimezone().isBlank()
                    ? "Asia/Shanghai" : treasury.dailyBudgetResetTimezone().trim());
        } catch (Exception ignored) {
            tz = ZoneId.systemDefault();
        }
        this.budgetTimezone = tz;
        Upgrades rawUp = settings.upgrades();
        this.upgrades = new Upgrades(
                (rawUp != null && rawUp.capacityTiers() != null && !rawUp.capacityTiers().isEmpty())
                        ? List.copyOf(rawUp.capacityTiers()) : Upgrades.DEFAULTS.capacityTiers(),
                (rawUp != null && rawUp.radius() != null) ? rawUp.radius() : Upgrades.DEFAULTS.radius(),
                (rawUp != null && rawUp.minionSlots() != null) ? rawUp.minionSlots() : Upgrades.DEFAULTS.minionSlots(),
                (rawUp != null && rawUp.sellChestSlots() != null) ? rawUp.sellChestSlots() : Upgrades.DEFAULTS.sellChestSlots(),
                (rawUp != null && rawUp.buffUpkeep() != null) ? rawUp.buffUpkeep() : Upgrades.DEFAULTS.buffUpkeep()
        );
        var coalescing = treasury.ledgerCoalescing();
        long cap = money("treasury.default-capacity", treasury.defaultCapacity());
        capacity = cap == 0 ? Long.MAX_VALUE : cap;
        minimum = Math.max(1, money("treasury.min-transaction", treasury.minTransaction()));
        coalesceMillis = coalescing.enabled() ? 1000L * Math.clamp(coalescing.windowSeconds(), 1, 300) : 0;
        coalesceAmount = money("treasury.ledger-coalescing.max-coalesce-amount", coalescing.maxCoalesceAmount());
        stalePendingMillis = TimeUnit.MINUTES.toMillis(Math.max(1, treasury.stalePendingMinutes()));
        freeWorlds = lower(settings.machines().freeWorlds());
        var rent = settings.machines().tenantRent();
        if (!Double.isFinite(rent.minRate()) || !Double.isFinite(rent.maxRate()) || !Double.isFinite(rent.defaultRate())
                || rent.minRate() < 0 || rent.maxRate() > 1 || rent.defaultRate() < rent.minRate() || rent.defaultRate() > rent.maxRate()) {
            throw new IllegalArgumentException("Invalid machines.tenant-rent rate bounds.");
        }
        var governance = settings.governance();
        taxRate = governance.defaultTaxRate() != null ? governance.defaultTaxRate()
                : settings.profile() == Profile.COOP_SHARED ? 0 : 0.20;
        if (!Double.isFinite(taxRate) || !Double.isFinite(governance.minTaxRate()) || !Double.isFinite(governance.maxTaxRate())
                || governance.minTaxRate() < 0 || governance.maxTaxRate() > 1
                || taxRate < governance.minTaxRate() || taxRate > governance.maxTaxRate()) {
            throw new IllegalArgumentException("Invalid governance tax rates. Require 0 <= min-tax-rate <= default-tax-rate <= max-tax-rate <= 1");
        }
        var bridge = settings.externalShopBridge();
        var wallet = bridge.asyncWalletMarshalling();
        var islands = bridge.multiIsland();
        boolean bridgeEnabled = bridge.enabled() != null ? bridge.enabled() : settings.profile() != Profile.ECOSYSTEM_ONLY;
        var expenses = CallerPolicyResolver.compile(bridge.expense(), false);
        proxy = new ProxySettings(bridgeEnabled, bridge.followCoreVaultToggle(), bridge.exposeVaultBankApi(),
                bridge.debugCallerTrace(), expenses.defaults() == null || expenses.defaults().preventOverdraft(),
                bridge.defaultGamemode(), bridge.subCentPolicy(), wallet.mode(), wallet.marshalUnroutedAsyncWrites(),
                Math.clamp(wallet.syncTimeoutMs(), 1, 60_000), lower(wallet.threadSafeProviders()),
                islands.allowCoopRouting(), islands.preferExplicitPrimary(), islands.preferOwnerOverMember(),
                islands.ambiguousFallback(), islands.shopLocationContextHooks(),
                CallerPolicyResolver.compile(bridge.income(), true), expenses);
    }

    private static Set<String> lower(Set<String> values) {
        return values == null ? Set.of() : values.stream().map(value -> value.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public static BankConfig load(AddonContext context) throws IOException {
        var manager = ConfigManager.builder().format(YamlFormat.create()).unknownKeys(UnknownKeyPolicy.ERROR)
                .strictMode(true).syncMode(SyncMode.CREATE_IF_MISSING).build();
        var handle = manager.load(Settings.class, context.dataFolder().resolve("config.yml"), context.resources(), "config.yml");
        return new BankConfig(handle.get());
    }

    Settings settings() { return settings; }
    public boolean enabled() { return settings.treasury().enabled(); }
    public long capacity() { return capacity; }
    public long minimum() { return minimum; }
    public long coalesceMillis() { return coalesceMillis; }
    public long coalesceAmount() { return coalesceAmount; }
    public long stalePendingMillis() { return stalePendingMillis; }
    double taxRate(com.aether.sky.api.island.Island island) {
        var governance = settings.governance();
        var rate = island.meta().get(BankFlags.CUSTOM_TAX_RATE).orElse(taxRate);
        return Math.clamp(rate, governance.minTaxRate(), governance.maxTaxRate());
    }
    public MachineOverflow machineOverflow() { return settings.machines().onBankFull(); }
    public boolean isFreeWorld(String world) { return freeWorlds.contains(world.toLowerCase(Locale.ROOT)); }
    public ProxySettings proxy() { return proxy; }
    public ZoneId budgetTimezone() { return budgetTimezone; }
    public Upgrades upgrades() { return upgrades; }

    public long capacityForTier(int tier) {
        if (tier <= 1) {
            return capacity;
        }
        List<CapacityTier> tiers = upgrades.capacityTiers();
        CapacityTier matched = null;
        for (CapacityTier ct : tiers) {
            if (ct.tier() <= tier && (matched == null || ct.tier() > matched.tier())) {
                matched = ct;
            }
        }
        if (matched == null) {
            return capacity;
        }
        long tierCap = money("upgrades.capacity-tiers", matched.capacity());
        return tierCap == 0 ? Long.MAX_VALUE : Math.max(capacity, tierCap);
    }

    public @org.jetbrains.annotations.Nullable CapacityTier nextCapacityTier(int currentTier) {
        CapacityTier best = null;
        for (CapacityTier ct : upgrades.capacityTiers()) {
            if (ct.tier() > currentTier && (best == null || ct.tier() < best.tier())) {
                best = ct;
            }
        }
        return best;
    }

    public long defaultRoleSpendLimitScaled(String roleId) {
        if (roleId == null) return -1L;
        if ("owner".equalsIgnoreCase(roleId)) return -1L;
        Map<String, RoleBudgetSpec> map = settings.governance() != null ? settings.governance().defaultRoleBudgets() : null;
        if (map == null || map.isEmpty()) return -1L;
        RoleBudgetSpec spec = map.get(roleId.toLowerCase(Locale.ROOT));
        if (spec == null) spec = map.get(roleId);
        if (spec == null || spec.dailySpendLimit() < 0) return -1L;
        return MoneyMath.toScaled(spec.dailySpendLimit());
    }

    public long defaultRoleWithdrawLimitScaled(String roleId) {
        if (roleId == null) return -1L;
        if ("owner".equalsIgnoreCase(roleId)) return -1L;
        Map<String, RoleBudgetSpec> map = settings.governance() != null ? settings.governance().defaultRoleBudgets() : null;
        if (map == null || map.isEmpty()) return -1L;
        RoleBudgetSpec spec = map.get(roleId.toLowerCase(Locale.ROOT));
        if (spec == null) spec = map.get(roleId);
        if (spec == null || spec.dailyWithdrawLimit() < 0) return -1L;
        return MoneyMath.toScaled(spec.dailyWithdrawLimit());
    }

    static long money(String path, double value) {
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("Invalid amount at " + path);
        return MoneyMath.toScaled(value);
    }
}
