package com.aether.sky.addon.bank;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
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

    @Header({
            "AetherSky AS-Bank 岛屿金库配置文件",
            "提供岛屿共享金库、成员预算治理、外部商店资金路由、利息维护与岛屿公费升级"
    })
    @Version(value = 4, key = "config-version")
    public record Settings(
            @Comment({"预设运行模式：COOP_SHARED（共享互助）、COMMERCIAL_TAX（商业税收）或 ECOSYSTEM_ONLY（仅生态联动）。"})
            @Default("COMMERCIAL_TAX") Profile profile,
            @Comment({"岛屿金库核心容量、交易门槛、流水清理与高频合并配置。"})
            Treasury treasury,
            @Comment({"第三方商店插件资金路由桥接与多岛归属仲裁配置。"})
            ExternalShopBridge externalShopBridge,
            @Comment({"金库存款定时利息配置。"})
            Interest interest,
            @Comment({"岛屿定时维护费与余额不足处理策略配置。"})
            Upkeep upkeep,
            @Comment({"仆从/自动售卖箱收益结算与场地分成租金配置。"})
            Machines machines,
            @Comment({"岛税上下限、个人模式豁免及身份组每日预算治理配置。"})
            Governance governance,
            @Comment({"岛屿金库公费升级树（容量、边长、仆从栏位、售卖箱与周期增益）。"})
            Upgrades upgrades
    ) {}

    public record Treasury(
            @Comment({"是否启用岛屿金库功能。"})
            @Default("true") boolean enabled,
            @Comment({"初始默认金库容量上限（与 1 级阶梯对齐，0 表示无限制）。"})
            @Default("100000.0") double defaultCapacity,
            @Comment({"单笔存取款最小金额限制。"})
            @Default("0.01") double minTransaction,
            @Comment({"空岛删除时金库余额处理方式：REFUND_OWNER（退还岛主）或 DESTROY（清空销毁）。"})
            @Default("REFUND_OWNER") Deletion onIslandDelete,
            @Comment({"金库流水自动清理前的保留天数。"})
            @Default("30") int ledgerRetentionDays,
            @Comment({"每座空岛最多保留的流水条数。"})
            @Default("500") int ledgerMaxEntriesPerIsland,
            @Comment({"每日预算重置使用的 IANA 时区名（例如 Asia/Shanghai、UTC）。"})
            @Default("Asia/Shanghai") String dailyBudgetResetTimezone,
            @Comment({"未完成挂起结算记录的超时告警时间（分钟）。"})
            @Default("10") int stalePendingMinutes,
            @Comment({"高频自动入账流水合并配置。"})
            Coalescing ledgerCoalescing
    ) {}

    public record Coalescing(
            @Comment({"是否开启高频小额自动入账流水合并。"})
            @Default("true") boolean enabled,
            @Comment({"合并时间窗口（秒）。"})
            @Default("5") int windowSeconds,
            @Comment({"单笔超过此金额的交易不参与合并，直接独立记账。"})
            @Default("10000") double maxCoalesceAmount
    ) {}

    public record ExternalShopBridge(
            @Comment({"显式开启或关闭外部商店桥接（留空则跟随 profile 预设）。"})
            Boolean enabled,
            @Comment({"是否跟随核心 config.yml 的 Vault 联动总开关。"})
            @Default("true") boolean followCoreVaultToggle,
            @Comment({"是否向第三方插件开放 Vault 原生银行接口。"})
            @Default("true") boolean exposeVaultBankApi,
            @Comment({"是否输出拦截到的调用方插件调试日志，便于配置黑白名单。"})
            @Default("false") boolean debugCallerTrace,
            @Comment({"离线玩家查岛时使用的默认玩法 ID（留空使用核心默认玩法）。"})
            @Default("") String defaultGamemode,
            @Comment({"低于最小精度金额（0.01）的处理策略：PASS_THROUGH / ROUND_UP_MIN_CENT / REJECT。"})
            @Default("PASS_THROUGH") SubCentPolicy subCentPolicy,
            @Comment({"异步经济调用安全调度配置（一般保持默认 AUTO）。"})
            WalletMarshalling asyncWalletMarshalling,
            @Comment({"多岛、离线与协作者归属仲裁策略。"})
            MultiIsland multiIsland,
            @Comment({"外部商店收入自动路由配置。"})
            Channel income,
            @Comment({"外部商店支出自动路由配置。"})
            Channel expense
    ) {}

    public record WalletMarshalling(
            @Comment({"异步调度模式：AUTO / ROUTED_WRITES / ECOSYSTEM_ASYNC_ONLY / OFF。"})
            @Default("AUTO") AsyncMarshalMode mode,
            @Comment({"是否将未路由到金库的异步写入也切换回主线程执行。"})
            @Default("false") boolean marshalUnroutedAsyncWrites,
            @Comment({"等待主线程同步结算的超时时间（毫秒）。"})
            @Default("2500") long syncTimeoutMs,
            @Comment({"受信任支持异步写入的经济插件名列表。"})
            Set<String> threadSafeProviders
    ) {}

    public record MultiIsland(
            @Comment({"是否允许临时协助者（Coop）在他人空岛上走该岛金库（建议 false）。"})
            @Default("false") boolean allowCoopRouting,
            @Comment({"多岛时是否优先选择玩家手动绑定的主结算岛（/is bank primary）。"})
            @Default("true") boolean preferExplicitPrimary,
            @Comment({"未绑定主岛时是否优先选择玩家担任岛主的空岛。"})
            @Default("true") boolean preferOwnerOverMember,
            @Comment({"仍存在多岛歧义时的兜底策略：FALLBACK_PERSONAL 或 MOST_RECENT_VISITED。"})
            @Default("FALLBACK_PERSONAL") AmbiguousFallback ambiguousFallback,
            @Comment({"是否开启箱子商店坐标归属识别（QuickShop-Hikari / ChestShop 离线精准入账）。"})
            @Default("true") boolean shopLocationContextHooks
    ) {}

    public record Channel(
            @Comment({"是否启用当前收支路由通道。"})
            @Default("true") boolean enabled,
            @Comment({"黑白名单过滤模式：WHITELIST（仅拦截白名单）或 BLACKLIST（拦截黑名单以外）。"})
            @Default("WHITELIST") Filter filterMode,
            @Comment({"允许路由的插件名白名单。"})
            List<String> whitelistPlugins,
            @Comment({"排除路由的插件名黑名单。"})
            List<String> blacklistPlugins,
            @Comment({"生效范围：CURRENT_ISLAND_ONLY / OWN_ISLAND_ALWAYS / CURRENT_OR_OFFLINE_OWN。"})
            CallerPolicyResolver.Scope scope,
            @Comment({"支出资金路由策略：WALLET_ONLY / TREASURY_ONLY / TREASURY_FIRST / WALLET_FIRST。"})
            FundingPolicy fundingPolicy,
            @Comment({"收入进入金库的默认比例（0.0 ~ 1.0）。"})
            Double defaultBankShare,
            @Comment({"是否尊重玩家 /is bank mode 个人偏好。"})
            Boolean respectPlayerMode,
            @Comment({"支出时是否校验成员的商店消费权限。"})
            Boolean requireSpendPermission,
            @Comment({"金库满额时的处理方式：OVERFLOW_TO_PERSONAL 或 REJECT_OVERFLOW。"})
            MachineOverflow onBankFull,
            @Comment({"是否禁止个人账户被扣成负数。"})
            Boolean preventPersonalOverdraft,
            @Comment({"按插件名单独覆写的路由策略。"})
            Map<String, Override> pluginOverrides
    ) {}

    public enum Filter { WHITELIST, BLACKLIST }

    public record Override(CallerPolicyResolver.Scope scope, FundingPolicy fundingPolicy,
                           Double bankShare, Boolean respectPlayerMode, Boolean requireSpendPermission,
                           MachineOverflow onBankFull, Boolean preventPersonalOverdraft) {}

    public record Interest(
            @Comment({"是否启用金库存款定时利息。"})
            @Default("false") boolean enabled,
            @Comment({"利息结算周期（小时）。"})
            @Default("24") int intervalHours,
            @Comment({"领取利息所需的岛屿近期活跃天数。"})
            @Default("7") int activityDays,
            @Comment({"首档基础利率覆盖的本金上限。"})
            @Default("100000") double firstTierLimit,
            @Comment({"首档利率（0.01 = 1%）。"})
            @Default("0.01") double firstTierRate,
            @Comment({"超额本金部分利率（0.002 = 0.2%）。"})
            @Default("0.002") double excessRate,
            @Comment({"单周期最高利息上限。"})
            @Default("5000") double maxInterest
    ) {}

    public record Upkeep(
            @Comment({"是否开启岛屿周期维护费。"})
            @Default("false") boolean enabled,
            @Comment({"每区块边长收取的周期维护费。"})
            @Default("0") double perSizeChunk,
            @Comment({"每点岛屿估值收取的周期维护费。"})
            @Default("0") double perValuationPoint,
            @Comment({"余额不足时的处理方式：WARN（仅警告）、DEBT（记入欠款）或 SUSPEND_BUFFS（暂停周期增益）。"})
            @Default("SUSPEND_BUFFS") InsufficientFunds insufficientFunds
    ) {}

    public record Machines(
            @Comment({"自动机器收益遇金库满额时的处理：OVERFLOW_TO_PERSONAL 或 REJECT_OVERFLOW。"})
            @Default("OVERFLOW_TO_PERSONAL") MachineOverflow onBankFull,
            @Comment({"不受金库自动机器分账约束的世界名列表。"})
            Set<String> freeWorlds,
            @Comment({"成员放置自动机器的场地分成租金配置。"})
            TenantRent tenantRent
    ) {}

    public record TenantRent(
            @Comment({"是否启用自动机器场地分成租金。"})
            @Default("true") boolean enabled,
            @Comment({"允许设置的最低分成比例（0.0 ~ 1.0）。"})
            @Default("0.05") double minRate,
            @Comment({"允许设置的最高分成比例（0.0 ~ 1.0）。"})
            @Default("0.50") double maxRate,
            @Comment({"空岛默认分成比例（0.0 ~ 1.0）。"})
            @Default("0.15") double defaultRate
    ) {}

    public record RoleBudgetSpec(
            @Comment({"每日金库消费限额（-1.0 = 无限制，0.0 = 禁止）。"})
            @Default("5000.0") double dailySpendLimit,
            @Comment({"每日金库提现限额（-1.0 = 无限制，0.0 = 禁止）。"})
            @Default("0.0") double dailyWithdrawLimit
    ) {}

    public record Governance(
            @Comment({"可选：覆写预设模式的默认岛税比例（0.0 ~ 1.0）。"})
            Double defaultTaxRate,
            @Comment({"岛主可设置的岛税比例下限（0.0 ~ 1.0）。"})
            @Default("0") double minTaxRate,
            @Comment({"岛主可设置的岛税比例上限（0.0 ~ 1.0）。"})
            @Default("1") double maxTaxRate,
            @Comment({"是否允许成员开启个人模式跳过强制岛税。"})
            @Default("false") boolean allowPlayerPersonalBypass,
            @Comment({"各身份组默认的每日消费与提现预算限额。"})
            Map<String, RoleBudgetSpec> defaultRoleBudgets
    ) {}

    public record CapacityTier(
            @Comment({"阶梯等级编号。"})
            @Default("1") int tier,
            @Comment({"该等级对应的金库容量上限（0 = 无限制）。"})
            @Default("100000.0") double capacity,
            @Comment({"升级到此等级所需的金库费用。"})
            @Default("0.0") double cost
    ) {}

    public record StepUpgradeSpec(
            @Comment({"最高可升等级。"})
            @Default("5") int maxLevel,
            @Comment({"每升一级增加的数值奖励。"})
            @Default("5") int bonusPerLevel,
            @Comment({"1 级基础升级费用。"})
            @Default("25000.0") double baseCost,
            @Comment({"每级费用递增倍率。"})
            @Default("2.0") double costMultiplier
    ) {}

    public record BuffUpkeepSpec(
            @Comment({"全岛飞行增益每维护周期的续费金额。"})
            @Default("2500.0") double islandFlyCostPerCycle,
            @Comment({"机器加速增益每维护周期的续费金额。"})
            @Default("5000.0") double machineBoostCostPerCycle,
            @Comment({"机器加速增益倍率（例如 0.10 = +10%）。"})
            @Default("0.10") double machineBoostFactor
    ) {}

    public record Upgrades(
            @Comment({"金库容量升级阶梯列表。"})
            List<CapacityTier> capacityTiers,
            @Comment({"空岛保护边长公费升级配置。"})
            StepUpgradeSpec size,
            @Comment({"空岛仆从数量上限公费升级配置。"})
            StepUpgradeSpec minionSlots,
            @Comment({"空岛自动售卖箱上限公费升级配置。"})
            StepUpgradeSpec sellChestSlots,
            @Comment({"岛屿周期增益 Buff 续费与倍率配置。"})
            BuffUpkeepSpec buffUpkeep
    ) {
        public static final Upgrades DEFAULTS = new Upgrades(
                List.of(
                        new CapacityTier(1, 100_000.0, 0.0),
                        new CapacityTier(2, 1_000_000.0, 50_000.0),
                        new CapacityTier(3, 10_000_000.0, 500_000.0),
                        new CapacityTier(4, 100_000_000.0, 5_000_000.0)
                ),
                new StepUpgradeSpec(5, 1, 25_000.0, 2.0),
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
                (rawUp != null && rawUp.size() != null) ? rawUp.size() : Upgrades.DEFAULTS.size(),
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
