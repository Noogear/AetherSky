package com.aether.sky.addon.bank;

import com.aether.database.annotation.Column;
import com.aether.database.annotation.Id;
import com.aether.database.annotation.Index;
import com.aether.database.annotation.Table;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Declarative Java 25 record tables for {@code AS-bank}.
 * Island balances live exclusively in {@code AetherEconomy}'s unified ledger ({@code AccountType.ISLAND});
 * these tables hold maintenance metadata, human-readable bank audit logs, governance budgets, and upgrades.
 */
final class BankTables {
    private BankTables() {}

    @Table(value = "island_bank_meta", withoutRowId = true)
    record BankMetaRow(
            @Id UUID islandId,
            @Column(defaultSql = "0") long lastInterestMs,
            @Column(defaultSql = "0") long upkeepDebt,
            long updatedAt
    ) {}

    @Table("island_bank_ledger")
    @Index(name = "island_time", columns = {"island_id", "id"})
    record BankLedgerRow(
            @Id(autoIncrement = true) long id,
            UUID islandId,
            @Nullable UUID actorId,
            long deltaScaled,
            long balanceAfter,
            TxSource source,
            @Column(length = 48) String pluginTag,
            @Column(length = 160) String note,
            long createdAt
    ) {}

    @Table(value = "island_bank_role_budgets", withoutRowId = true)
    record BankRoleBudgetRow(
            @Id UUID islandId,
            @Id @Column(length = 48) String roleId,
            @Column(defaultSql = "0") long dailySpendLimit,
            @Column(defaultSql = "0") long dailyWithdrawLimit
    ) {}

    @Table(value = "island_bank_daily_usage", withoutRowId = true)
    record BankDailyUsageRow(
            @Id UUID islandId,
            @Id UUID playerId,
            @Id @Column(length = 10) String resetDay,
            @Column(defaultSql = "0") long spentScaled,
            @Column(defaultSql = "0") long withdrawnScaled
    ) {}

    @Table(value = "island_bank_member_stats", withoutRowId = true)
    record BankMemberStatRow(
            @Id UUID islandId,
            @Id UUID playerId,
            @Column(defaultSql = "0") long manualDeposited,
            @Column(defaultSql = "0") long machineRevenue,
            @Column(defaultSql = "0") long publicSpent,
            @Column(defaultSql = "0") long manualWithdrawn,
            long updatedAt
    ) {}

    @Table(value = "island_upgrades", withoutRowId = true)
    record IslandUpgradeRow(
            @Id UUID islandId,
            @Id @Column(length = 64) String upgradeKey,
            @Column(defaultSql = "0") int level,
            @Column(defaultSql = "1") boolean active,
            @Column(defaultSql = "0") long expiresAt,
            long updatedAt
    ) {}
}
