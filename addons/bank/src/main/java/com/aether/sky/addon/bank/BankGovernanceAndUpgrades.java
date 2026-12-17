package com.aether.sky.addon.bank;

import com.aether.database.SchemaMigration;
import com.aether.database.TableRepo;
import com.aether.registry.RegistrationHandle;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.TypeRegistry;
import com.aether.sky.addon.bank.BankTables.BankDailyUsageRow;
import com.aether.sky.addon.bank.BankTables.BankMemberStatRow;
import com.aether.sky.addon.bank.BankTables.BankRoleBudgetRow;
import com.aether.sky.addon.bank.BankTables.IslandUpgradeRow;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.spi.IslandBankService.MemberContribution;
import com.aether.sky.api.spi.IslandBankService.RoleBudget;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.api.spi.IslandBankService.UpgradeState;
import com.aether.sky.api.spi.IslandValuationSPI;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToLongBiFunction;
import java.util.function.ToLongFunction;

/**
 * Team fiscal governance (role daily budgets, member contribution ledger &amp; one-click dividend),
 * treasury-driven island public upgrade tree (capacity tiers, size, minion/chest quotas, periodic
 * upkeep buffs), and default {@link IslandValuationSPI} backed by AetherDatabase v2 tables.
 */
public final class BankGovernanceAndUpgrades implements IslandValuationSPI {

    public static final String UPGRADE_CAPACITY = "capacity_tier";
    public static final String UPGRADE_SIZE = "size_tier";
    public static final String UPGRADE_MINION_SLOTS = "minion_slots";
    public static final String UPGRADE_SELL_CHEST_SLOTS = "sell_chest_slots";
    public static final String UPGRADE_BUFF_FLY = "buff_fly";
    public static final String UPGRADE_BUFF_MACHINE = "buff_machine_boost";

    public static final List<String> ALL_UPGRADE_KEYS = List.of(
            UPGRADE_CAPACITY,
            UPGRADE_SIZE,
            UPGRADE_MINION_SLOTS,
            UPGRADE_SELL_CHEST_SLOTS,
            UPGRADE_BUFF_FLY,
            UPGRADE_BUFF_MACHINE
    );

    public static final IslandMetaKey<Integer> META_QUOTA_MINION_SLOTS =
            IslandMetaKey.ofInt(new NamespacedKey("as_bank", "quota_minion_slots"));
    public static final IslandMetaKey<Integer> META_QUOTA_SELL_CHEST_SLOTS =
            IslandMetaKey.ofInt(new NamespacedKey("as_bank", "quota_sell_chest_slots"));
    public static final IslandMetaKey<Boolean> META_BUFF_FLY_ACTIVE =
            IslandMetaKey.ofBoolean(new NamespacedKey("as_bank", "buff_fly_active"));
    public static final IslandMetaKey<Boolean> META_BUFF_MACHINE_ACTIVE =
            IslandMetaKey.ofBoolean(new NamespacedKey("as_bank", "buff_machine_boost_active"));

    public record UpgradeResult(boolean success, @Nullable String errorCode, int newLevel, long costScaled) {}

    public record DividendResult(boolean success, @Nullable String errorCode, int recipients, long distributedScaled, long refundedScaled) {}

    @FunctionalInterface
    public interface UpgradeSideEffect {
        void apply(Island island, @Nullable UUID actorId, int level, boolean active, BankConfig config);
    }

    public record BankUpgradeType(
            String id,
            String iconMaterial,
            int displayOrder,
            int defaultLevel,
            boolean defaultActive,
            ToLongBiFunction<UUID, BankConfig> nextCostScaled,
            ToIntBiFunction<UUID, BankConfig> nextLevel,
            UpgradeSideEffect sideEffect,
            ToLongFunction<BankConfig> upkeepCostScaled,
            SchemaDescriptor schema
    ) implements SchemaDescriptor.Described {
        public BankUpgradeType {
            id = TypeRegistry.normalizeKey(id);
            iconMaterial = (iconMaterial == null || iconMaterial.isBlank()) ? "NETHER_STAR" : iconMaterial.trim().toUpperCase(Locale.ROOT);
            schema = schema != null ? schema : SchemaDescriptor.builder(id)
                    .category("bank_upgrade")
                    .owner("as_bank")
                    .meta("iconMaterial", iconMaterial)
                    .meta("defaultLevel", defaultLevel)
                    .meta("defaultActive", defaultActive)
                    .build();
        }
    }

    private record DailyKey(UUID islandId, UUID playerId, String resetDay) {}

    private static final class DailyUsage {
        long spentScaled;
        long withdrawnScaled;
    }

    private static final class MutableContrib {
        long manualDeposited;
        long machineRevenue;
        long publicSpent;
        long manualWithdrawn;

        synchronized MemberContribution snapshot(UUID playerId) {
            return new MemberContribution(playerId, manualDeposited, machineRevenue, publicSpent, manualWithdrawn);
        }
    }

    private final AetherSkyProvider api;
    private final DatabaseService db;
    private final IslandBankServiceImpl bank;
    private final Supplier<BankConfig> config;

    private final TableRepo<BankRoleBudgetRow, BankRoleBudgetRowTable.Key> roleBudgetsRepo;
    private final TableRepo<BankDailyUsageRow, BankDailyUsageRowTable.Key> dailyUsageRepo;
    private final TableRepo<BankMemberStatRow, BankMemberStatRowTable.Key> memberStatsRepo;
    private final TableRepo<IslandUpgradeRow, IslandUpgradeRowTable.Key> upgradesRepo;

    private final ConcurrentHashMap<UUID, ConcurrentHashMap<String, RoleBudget>> roleBudgets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<DailyKey, DailyUsage> dailyUsage = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<UUID, MutableContrib>> memberStats = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<String, UpgradeState>> upgrades = new ConcurrentHashMap<>();
    private final TypeRegistry<BankUpgradeType> upgradeTypes = new TypeRegistry<>();

    public BankGovernanceAndUpgrades(
            AetherSkyProvider api,
            IslandBankServiceImpl bank,
            Supplier<BankConfig> config
    ) throws SQLException {
        this.api = api;
        this.db = api.database();
        this.bank = bank;
        this.config = config;
        this.roleBudgetsRepo = db.repo(BankRoleBudgetRowTable.INSTANCE);
        this.dailyUsageRepo = db.repo(BankDailyUsageRowTable.INSTANCE);
        this.memberStatsRepo = db.repo(BankMemberStatRowTable.INSTANCE);
        this.upgradesRepo = db.repo(IslandUpgradeRowTable.INSTANCE);

        registerBuiltinUpgrades();
        migrateTables();
        hydrateAll();
    }

    private void registerBuiltinUpgrades() {
        registerUpgrade(new BankUpgradeType(
                UPGRADE_CAPACITY, "ENDER_CHEST", 10, 1, true,
                (islandId, cfg) -> {
                    var next = cfg.nextCapacityTier(capacityTier(islandId));
                    return next != null ? MoneyMath.toScaled(next.cost()) : -1L;
                },
                (islandId, cfg) -> {
                    var next = cfg.nextCapacityTier(capacityTier(islandId));
                    return next != null ? next.tier() : capacityTier(islandId) + 1;
                },
                (island, actorId, level, active, cfg) -> bank.invalidateCapacity(island.id()),
                _ -> 0L, null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);

        registerUpgrade(new BankUpgradeType(
                UPGRADE_SIZE, "BEACON", 20, 0, false,
                (islandId, cfg) -> stepCost(upgradeLevel(islandId, UPGRADE_SIZE), cfg.upgrades().size()),
                (islandId, cfg) -> upgradeLevel(islandId, UPGRADE_SIZE) + 1,
                (island, actorId, level, active, cfg) -> {
                    int targetSize = island.geometry().sizeChunks() + cfg.upgrades().size().bonusPerLevel();
                    try {
                        api.geometry().setSizeChunks(island, targetSize, actorId, true);
                    } catch (Throwable ignored) {
                    }
                },
                _ -> 0L, null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);

        registerUpgrade(new BankUpgradeType(
                UPGRADE_MINION_SLOTS, "ARMOR_STAND", 30, 0, false,
                (islandId, cfg) -> stepCost(upgradeLevel(islandId, UPGRADE_MINION_SLOTS), cfg.upgrades().minionSlots()),
                (islandId, cfg) -> upgradeLevel(islandId, UPGRADE_MINION_SLOTS) + 1,
                (island, actorId, level, active, cfg) -> island.meta().set(META_QUOTA_MINION_SLOTS, level * cfg.upgrades().minionSlots().bonusPerLevel()),
                _ -> 0L, null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);

        registerUpgrade(new BankUpgradeType(
                UPGRADE_SELL_CHEST_SLOTS, "CHEST", 40, 0, false,
                (islandId, cfg) -> stepCost(upgradeLevel(islandId, UPGRADE_SELL_CHEST_SLOTS), cfg.upgrades().sellChestSlots()),
                (islandId, cfg) -> upgradeLevel(islandId, UPGRADE_SELL_CHEST_SLOTS) + 1,
                (island, actorId, level, active, cfg) -> island.meta().set(META_QUOTA_SELL_CHEST_SLOTS, level * cfg.upgrades().sellChestSlots().bonusPerLevel()),
                _ -> 0L, null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);

        registerUpgrade(new BankUpgradeType(
                UPGRADE_BUFF_FLY, "FEATHER", 50, 0, false,
                (islandId, cfg) -> isUpgradeActive(islandId, UPGRADE_BUFF_FLY) ? -1L : MoneyMath.toScaled(cfg.upgrades().buffUpkeep().islandFlyCostPerCycle()),
                (_, _) -> 1,
                (island, actorId, level, active, cfg) -> island.meta().set(META_BUFF_FLY_ACTIVE, active),
                cfg -> MoneyMath.toScaled(cfg.upgrades().buffUpkeep().islandFlyCostPerCycle()), null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);

        registerUpgrade(new BankUpgradeType(
                UPGRADE_BUFF_MACHINE, "BLAZE_POWDER", 60, 0, false,
                (islandId, cfg) -> isUpgradeActive(islandId, UPGRADE_BUFF_MACHINE) ? -1L : MoneyMath.toScaled(cfg.upgrades().buffUpkeep().machineBoostCostPerCycle()),
                (_, _) -> 1,
                (island, actorId, level, active, cfg) -> island.meta().set(META_BUFF_MACHINE_ACTIVE, active),
                cfg -> MoneyMath.toScaled(cfg.upgrades().buffUpkeep().machineBoostCostPerCycle()), null
        ), "as_bank", TypeRegistry.DEFAULT_PRIORITY);
    }

    public TypeRegistry<BankUpgradeType> upgradeTypes() {
        return upgradeTypes;
    }

    public RegistrationHandle registerUpgrade(BankUpgradeType type, String owner, int priority, String... aliases) {
        return upgradeTypes.register(type.id(), type, owner, priority, aliases == null ? List.of() : List.of(aliases));
    }

    public String iconMaterialFor(String upgradeKey) {
        return upgradeTypes.find(upgradeKey).map(BankUpgradeType::iconMaterial).orElse("NETHER_STAR");
    }

    private void migrateTables() throws SQLException {
        db.migrate("as_bank_v3_gov", List.of(SchemaMigration.of(1, tx -> tx.ensureTables(
                BankRoleBudgetRowTable.INSTANCE,
                BankDailyUsageRowTable.INSTANCE,
                BankMemberStatRowTable.INSTANCE,
                IslandUpgradeRowTable.INSTANCE
        ))));
    }

    private void hydrateAll() throws SQLException {
        String today = currentResetDay();
        db.read(s -> {
            s.repo(BankRoleBudgetRowTable.INSTANCE).findAll(row -> {
                String role = row.roleId().toLowerCase(Locale.ROOT);
                roleBudgets.computeIfAbsent(row.islandId(), k -> new ConcurrentHashMap<>())
                        .put(role, new RoleBudget(role, row.dailySpendLimit(), row.dailyWithdrawLimit()));
            });
            s.select(BankDailyUsageRowTable.INSTANCE)
                    .where(BankDailyUsageRowTable.RESET_DAY.eq(today))
                    .forEach(row -> {
                        DailyUsage u = new DailyUsage();
                        u.spentScaled = row.spentScaled();
                        u.withdrawnScaled = row.withdrawnScaled();
                        dailyUsage.put(new DailyKey(row.islandId(), row.playerId(), today), u);
                    });
            s.repo(BankMemberStatRowTable.INSTANCE).findAll(row -> {
                MutableContrib mc = new MutableContrib();
                mc.manualDeposited = row.manualDeposited();
                mc.machineRevenue = row.machineRevenue();
                mc.publicSpent = row.publicSpent();
                mc.manualWithdrawn = row.manualWithdrawn();
                memberStats.computeIfAbsent(row.islandId(), k -> new ConcurrentHashMap<>()).put(row.playerId(), mc);
            });
            s.repo(IslandUpgradeRowTable.INSTANCE).findAll(row -> {
                String key = row.upgradeKey().toLowerCase(Locale.ROOT);
                upgrades.computeIfAbsent(row.islandId(), k -> new ConcurrentHashMap<>())
                        .put(key, new UpgradeState(key, row.level(), row.active(), row.expiresAt()));
            });
            return null;
        });
    }

    public String currentResetDay() {
        return LocalDate.now(config.get().budgetTimezone()).toString();
    }

    // ==================== 1. Role Daily Budgets ====================

    public void setRoleBudget(UUID islandId, String roleId, long dailySpendLimitScaled, long dailyWithdrawLimitScaled) {
        String normRole = roleId.trim().toLowerCase(Locale.ROOT);
        RoleBudget budget = new RoleBudget(normRole, dailySpendLimitScaled, dailyWithdrawLimitScaled);
        roleBudgets.computeIfAbsent(islandId, k -> new ConcurrentHashMap<>()).put(normRole, budget);
        api.placeholders().invalidateIsland(islandId, "bank");
        roleBudgetsRepo.upsertGroupedAsync(new BankRoleBudgetRow(islandId, normRole, dailySpendLimitScaled, dailyWithdrawLimitScaled));
    }

    public RoleBudget resolveRoleBudget(Island island, UUID playerId) {
        if (island.membership().isOwner(playerId)) {
            return new RoleBudget("owner", -1L, -1L);
        }
        String roleName = resolveRoleName(island, playerId);
        Map<String, RoleBudget> custom = roleBudgets.get(island.id());
        if (custom != null) {
            RoleBudget found = custom.get(roleName);
            if (found != null) {
                return found;
            }
        }
        BankConfig cfg = config.get();
        return new RoleBudget(roleName, cfg.defaultRoleSpendLimitScaled(roleName), cfg.defaultRoleWithdrawLimitScaled(roleName));
    }

    private static String resolveRoleName(Island island, UUID playerId) {
        if (island.membership().isOwner(playerId)) return "owner";
        IslandMember member = island.membership().member(playerId).orElse(null);
        if (member != null && member.roleId() != null) {
            return island.membership().role(member.roleId())
                    .map(r -> r.name().trim().toLowerCase(Locale.ROOT))
                    .orElse("member");
        }
        return member != null ? "member" : "coop";
    }

    public long remainingDailyBudget(Island island, UUID playerId, boolean withdraw) {
        RoleBudget budget = resolveRoleBudget(island, playerId);
        long limit = withdraw ? budget.dailyWithdrawLimitScaled() : budget.dailySpendLimitScaled();
        if (limit < 0L) {
            return -1L;
        }
        DailyKey key = new DailyKey(island.id(), playerId, currentResetDay());
        DailyUsage usage = dailyUsage.get(key);
        long used = 0L;
        if (usage != null) {
            synchronized (usage) {
                used = withdraw ? usage.withdrawnScaled : usage.spentScaled;
            }
        }
        return Math.max(0L, limit - used);
    }

    public boolean tryConsumeDailyBudget(Island island, UUID playerId, long amountScaled, boolean withdraw) {
        if (amountScaled <= 0L) return true;
        RoleBudget budget = resolveRoleBudget(island, playerId);
        long limit = withdraw ? budget.dailyWithdrawLimitScaled() : budget.dailySpendLimitScaled();
        if (limit < 0L) {
            return true;
        }
        String day = currentResetDay();
        DailyKey key = new DailyKey(island.id(), playerId, day);
        DailyUsage usage = dailyUsage.computeIfAbsent(key, k -> new DailyUsage());
        long nextSpent;
        long nextWithdrawn;
        synchronized (usage) {
            long current = withdraw ? usage.withdrawnScaled : usage.spentScaled;
            if (current + amountScaled > limit) {
                return false;
            }
            if (withdraw) {
                usage.withdrawnScaled = MoneyMath.addClamped(usage.withdrawnScaled, amountScaled);
            } else {
                usage.spentScaled = MoneyMath.addClamped(usage.spentScaled, amountScaled);
            }
            nextSpent = usage.spentScaled;
            nextWithdrawn = usage.withdrawnScaled;
        }
        dailyUsageRepo.upsertGroupedAsync(new BankDailyUsageRow(island.id(), playerId, day, nextSpent, nextWithdrawn));
        api.placeholders().invalidatePlayer(playerId, "bank");
        return true;
    }

    public void releaseDailyBudget(Island island, UUID playerId, long amountScaled, boolean withdraw) {
        if (amountScaled <= 0L) return;
        String day = currentResetDay();
        DailyUsage usage = dailyUsage.get(new DailyKey(island.id(), playerId, day));
        if (usage == null) return;
        long nextSpent;
        long nextWithdrawn;
        synchronized (usage) {
            if (withdraw) {
                usage.withdrawnScaled = Math.max(0L, usage.withdrawnScaled - amountScaled);
            } else {
                usage.spentScaled = Math.max(0L, usage.spentScaled - amountScaled);
            }
            nextSpent = usage.spentScaled;
            nextWithdrawn = usage.withdrawnScaled;
        }
        dailyUsageRepo.upsertGroupedAsync(new BankDailyUsageRow(island.id(), playerId, day, nextSpent, nextWithdrawn));
        api.placeholders().invalidatePlayer(playerId, "bank");
    }

    // ==================== 2. Member Contributions & One-Click Dividend ====================

    public void recordContribution(UUID islandId, @Nullable UUID actorId, TxSource source, long deltaScaled) {
        if (actorId == null || deltaScaled == 0L) return;
        MutableContrib mc = memberStats
                .computeIfAbsent(islandId, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(actorId, k -> new MutableContrib());
        MemberContribution snap;
        synchronized (mc) {
            switch (source) {
                case MANUAL_DEPOSIT -> {
                    if (deltaScaled > 0) mc.manualDeposited = MoneyMath.addClamped(mc.manualDeposited, deltaScaled);
                }
                case ECOSYSTEM_DIRECT, TENANT_RENT, SHOP_INCOME -> {
                    if (deltaScaled > 0) mc.machineRevenue = MoneyMath.addClamped(mc.machineRevenue, deltaScaled);
                }
                case MANUAL_WITHDRAW -> {
                    if (deltaScaled < 0) mc.manualWithdrawn = MoneyMath.addClamped(mc.manualWithdrawn, -deltaScaled);
                }
                case ISLAND_CORE_ACTION, ISLAND_ADDON_ACTION, SHOP_EXPENSE, ISLAND_UPGRADE -> {
                    if (deltaScaled < 0) mc.publicSpent = MoneyMath.addClamped(mc.publicSpent, -deltaScaled);
                }
                default -> {
                    return;
                }
            }
            snap = mc.snapshot(actorId);
        }
        memberStatsRepo.upsertGroupedAsync(new BankMemberStatRow(
                islandId, snap.playerId(), snap.manualDepositedScaled(), snap.machineRevenueScaled(),
                snap.publicSpentScaled(), snap.manualWithdrawnScaled(), System.currentTimeMillis()
        ));
    }

    public List<MemberContribution> memberContributions(UUID islandId) {
        Map<UUID, MutableContrib> map = memberStats.get(islandId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        List<MemberContribution> list = new ArrayList<>(map.size());
        map.forEach((pid, mc) -> list.add(mc.snapshot(pid)));
        list.sort(Comparator.comparingLong(MemberContribution::netContributionScaled).reversed());
        return List.copyOf(list);
    }

    public long memberNetContribution(UUID islandId, UUID playerId) {
        Map<UUID, MutableContrib> map = memberStats.get(islandId);
        if (map == null) return 0L;
        MutableContrib mc = map.get(playerId);
        return mc != null ? mc.snapshot(playerId).netContributionScaled() : 0L;
    }

    public DividendResult distributeDividend(Island island, UUID actorId, long totalAmountScaled, boolean byContribution) {
        if (totalAmountScaled <= 0L) {
            return new DividendResult(false, "invalid-amount", 0, 0L, 0L);
        }
        Set<UUID> recipients = new LinkedHashSet<>();
        recipients.add(island.owner());
        for (IslandMember m : island.membership().members()) {
            recipients.add(m.playerId());
        }
        if (recipients.isEmpty()) {
            return new DividendResult(false, "no-recipients", 0, 0L, 0L);
        }
        if (!bank.isAvailable()) {
            return new DividendResult(false, "economy-unavailable", 0, 0L, 0L);
        }
        Map<UUID, Long> shares = computeDividendShares(island.id(), List.copyOf(recipients), totalAmountScaled, byContribution);
        long plannedTotal = shares.values().stream().mapToLong(Long::longValue).sum();
        if (plannedTotal <= 0L) {
            return new DividendResult(false, "invalid-amount", 0, 0L, 0L);
        }
        var res = bank.distributeDividendAtomic(island.id(), actorId, shares,
                byContribution ? "dividend:contribution" : "dividend:equal");
        if (!res.success()) {
            return new DividendResult(false, res.errorCode(), 0, 0L, 0L);
        }
        int paidCount = (int) shares.values().stream().filter(v -> v > 0L).count();
        api.placeholders().invalidateIsland(island.id(), "bank");
        return new DividendResult(paidCount > 0, null, paidCount, -res.deltaScaled(), 0L);
    }

    private Map<UUID, Long> computeDividendShares(UUID islandId, List<UUID> recipients, long total, boolean byContribution) {
        Map<UUID, Long> shares = new LinkedHashMap<>();
        if (byContribution) {
            long weightSum = 0L;
            long[] weights = new long[recipients.size()];
            for (int i = 0; i < recipients.size(); i++) {
                weights[i] = memberNetContribution(islandId, recipients.get(i));
                weightSum += weights[i];
            }
            if (weightSum > 0L) {
                long remaining = total;
                for (int i = 0; i < recipients.size(); i++) {
                    long share = (i == recipients.size() - 1) ? remaining : (total * weights[i]) / weightSum;
                    share = Math.min(share, remaining);
                    shares.put(recipients.get(i), share);
                    remaining -= share;
                }
                return shares;
            }
        }
        long base = total / recipients.size();
        long rem = total % recipients.size();
        for (int i = 0; i < recipients.size(); i++) {
            shares.put(recipients.get(i), base + (i < rem ? 1L : 0L));
        }
        return shares;
    }

    // ==================== 3. Treasury-Driven Island Public Upgrade Tree ====================

    public int capacityTier(UUID islandId) {
        return Math.max(1, upgradeLevel(islandId, UPGRADE_CAPACITY));
    }

    public int upgradeLevel(UUID islandId, String upgradeKey) {
        BankUpgradeType type = upgradeTypes.find(upgradeKey).orElse(null);
        int defaultLevel = type != null ? type.defaultLevel() : 0;
        String key = type != null ? type.id() : upgradeKey.trim().toLowerCase(Locale.ROOT);
        Map<String, UpgradeState> map = upgrades.get(islandId);
        if (map == null) return defaultLevel;
        UpgradeState st = map.get(key);
        return st == null ? defaultLevel : st.level();
    }

    public boolean isUpgradeActive(UUID islandId, String upgradeKey) {
        BankUpgradeType type = upgradeTypes.find(upgradeKey).orElse(null);
        String key = type != null ? type.id() : upgradeKey.trim().toLowerCase(Locale.ROOT);
        Map<String, UpgradeState> map = upgrades.get(islandId);
        if (map == null) return false;
        UpgradeState st = map.get(key);
        return st != null && st.level() > 0 && st.active();
    }

    public List<UpgradeState> listUpgrades(UUID islandId) {
        List<BankUpgradeType> ordered = upgradeTypes.values().stream()
                .sorted(Comparator.comparingInt(BankUpgradeType::displayOrder).thenComparing(BankUpgradeType::id))
                .toList();
        List<UpgradeState> out = new ArrayList<>(ordered.size());
        Map<String, UpgradeState> map = upgrades.get(islandId);
        for (BankUpgradeType type : ordered) {
            UpgradeState existing = map != null ? map.get(type.id()) : null;
            out.add(existing != null ? existing
                    : new UpgradeState(type.id(), type.defaultLevel(), type.defaultActive(), 0L));
        }
        return List.copyOf(out);
    }

    public long nextUpgradeCostScaled(UUID islandId, String upgradeKey) {
        BankUpgradeType type = upgradeTypes.find(upgradeKey).orElse(null);
        if (type == null) return -1L;
        return type.nextCostScaled().applyAsLong(islandId, config.get());
    }

    private static long stepCost(int currentLevel, BankConfig.StepUpgradeSpec spec) {
        if (currentLevel >= spec.maxLevel()) return -1L;
        double raw = spec.baseCost() * Math.pow(Math.max(1.0, spec.costMultiplier()), currentLevel);
        return MoneyMath.toScaled(raw);
    }

    public UpgradeResult purchaseUpgrade(Island island, UUID actorId, String upgradeKey) {
        BankUpgradeType type = upgradeTypes.find(upgradeKey).orElse(null);
        if (type == null) {
            return new UpgradeResult(false, "unknown-upgrade", 0, 0L);
        }
        String key = type.id();
        BankConfig cfg = config.get();
        long cost = type.nextCostScaled().applyAsLong(island.id(), cfg);
        if (cost < 0L) {
            return new UpgradeResult(false, "upgrade-maxed", upgradeLevel(island.id(), key), 0L);
        }
        if (cost > 0L) {
            var debit = bank.withdrawAtomic(island.id(), actorId, cost, TxSource.ISLAND_UPGRADE, "AetherSky", "upgrade:" + key);
            if (!debit.success()) {
                return new UpgradeResult(false, debit.errorCode(), upgradeLevel(island.id(), key), cost);
            }
        }
        int nextLevel = type.nextLevel().applyAsInt(island.id(), cfg);
        UpgradeState state = new UpgradeState(key, nextLevel, true, 0L);
        upgrades.computeIfAbsent(island.id(), k -> new ConcurrentHashMap<>()).put(key, state);
        persistUpgrade(island.id(), state);
        type.sideEffect().apply(island, actorId, nextLevel, true, cfg);
        api.placeholders().invalidateIsland(island.id(), "bank");
        return new UpgradeResult(true, null, nextLevel, cost);
    }

    public void processBuffUpkeep(Island island, BankConfig.InsufficientFunds policy) {
        BankConfig cfg = config.get();
        for (BankUpgradeType type : upgradeTypes.values()) {
            long cycleCost = type.upkeepCostScaled().applyAsLong(cfg);
            if (cycleCost > 0L) {
                chargeSingleBuff(island, type, cycleCost, policy, cfg);
            }
        }
    }

    private void chargeSingleBuff(Island island, BankUpgradeType type, long cycleCostScaled,
                                  BankConfig.InsufficientFunds policy, BankConfig cfg) {
        String key = type.id();
        if (!isUpgradeActive(island.id(), key) || cycleCostScaled <= 0L) return;
        var debit = bank.withdrawAtomic(island.id(), null, cycleCostScaled, TxSource.ISLAND_BUFF_UPKEEP, "AetherSky", "buff:" + key);
        if (!debit.success() && policy == BankConfig.InsufficientFunds.SUSPEND_BUFFS) {
            UpgradeState suspended = new UpgradeState(key, upgradeLevel(island.id(), key), false, 0L);
            upgrades.computeIfAbsent(island.id(), k -> new ConcurrentHashMap<>()).put(key, suspended);
            persistUpgrade(island.id(), suspended);
            type.sideEffect().apply(island, null, suspended.level(), false, cfg);
        }
    }

    private void persistUpgrade(UUID islandId, UpgradeState st) {
        upgradesRepo.upsertGroupedAsync(new IslandUpgradeRow(
                islandId, st.upgradeKey(), st.level(), st.active(), st.expiresAtMs(), System.currentTimeMillis()
        ));
    }

    // ==================== 4. Default IslandValuationSPI ====================

    @Override
    public long valuationPoints(Island island) {
        if (island == null) return 0L;
        long pts = Math.max(0L, island.geometry().sizeChunks());
        Map<String, UpgradeState> map = upgrades.get(island.id());
        if (map != null) {
            for (UpgradeState st : map.values()) {
                pts += st.level() * 100L;
            }
        }
        pts += island.membership().members().size() * 25L;
        return pts;
    }
}
