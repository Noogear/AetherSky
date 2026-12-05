package com.aether.sky.api.spi;

import com.aether.sky.api.island.Island;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface IslandBankService {
    IslandBankService NOOP = new IslandBankService() {};


    enum TxSource {
        MANUAL_DEPOSIT,
        MANUAL_WITHDRAW,
        ISLAND_CORE_ACTION,
        ISLAND_ADDON_ACTION,
        VAULT_PROXY_INCOME,
        VAULT_PROXY_EXPENSE,
        VAULT_BANK_API,
        ECOSYSTEM_DIRECT,
        TENANT_RENT,
        DIVIDEND,
        ISLAND_UPGRADE,
        ISLAND_BUFF_UPKEEP,
        INTEREST,
        UPKEEP_TAX,
        REFUND,
        ADMIN_ADJUST,
        ISLAND_DELETE_LIQUIDATE
    }

    record MemberContribution(
            UUID playerId,
            long manualDepositedScaled,
            long machineRevenueScaled,
            long publicSpentScaled,
            long manualWithdrawnScaled
    ) {
        public long netContributionScaled() {
            return Math.max(0L, (manualDepositedScaled + machineRevenueScaled) - manualWithdrawnScaled);
        }
    }

    record RoleBudget(String roleId, long dailySpendLimitScaled, long dailyWithdrawLimitScaled) {}

    record UpgradeState(String upgradeKey, int level, boolean active, long expiresAtMs) {}

    record BankTxResult(
            boolean success,
            long deltaScaled,
            long newBalanceScaled,
            long overflowScaled,
            @Nullable String errorCode
    ) {}

    record LedgerEntry(
            long id,
            UUID islandId,
            @Nullable UUID actorId,
            long deltaScaled,
            long balanceAfterScaled,
            TxSource source,
            String pluginTag,
            String note,
            long timestampMs
    ) {}

    record TopBankEntry(int rank, UUID islandId, UUID ownerId, String islandName, long balanceScaled) {}

    default boolean isAvailable() { return false; }
    default long cachedBalanceScaled(UUID islandId) { return 0; }
    default long capacityScaled(Island island) { return 0; }

    /** Authoritative read for a transaction. Distributed implementations may perform storage I/O. */
    default long transactionBalanceScaled(UUID islandId) { return cachedBalanceScaled(islandId); }
    default BankTxResult depositAtomic(UUID islandId, @Nullable UUID actorId, long amountScaled,
                               TxSource source, String pluginTag, String note, long capScaled) {
        return new BankTxResult(false, 0, 0, amountScaled, "economy-unavailable");
    }
    default BankTxResult withdrawAtomic(UUID islandId, @Nullable UUID actorId, long amountScaled,
                                TxSource source, String pluginTag, String note) {
        return new BankTxResult(false, 0, 0, 0, "economy-unavailable");
    }
    default CompletableFuture<BankTxResult> depositAsync(UUID islandId, @Nullable UUID actorId, long amountScaled,
                                                 TxSource source, String pluginTag, String note) {
        return CompletableFuture.completedFuture(depositAtomic(islandId, actorId, amountScaled, source, pluginTag, note, Long.MAX_VALUE));
    }
    default CompletableFuture<BankTxResult> withdrawAsync(UUID islandId, @Nullable UUID actorId, long amountScaled,
                                                         TxSource source, String pluginTag, String note) {
        return CompletableFuture.completedFuture(withdrawAtomic(islandId, actorId, amountScaled, source, pluginTag, note));
    }
    default CompletableFuture<List<LedgerEntry>> queryLedger(UUID islandId, int page, int pageSize) {
        return CompletableFuture.completedFuture(List.of());
    }
    default List<TopBankEntry> topBalancesSnapshot() { return List.of(); }
    default int rankOf(UUID islandId) { return 0; }
}
