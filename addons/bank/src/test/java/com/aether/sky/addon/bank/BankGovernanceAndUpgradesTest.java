package com.aether.sky.addon.bank;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.AccountType;
import com.aether.economy.ledger.CurrencyId;
import com.aether.economy.ledger.CurrencyRegistry;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.IslandRoutingPolicyProvider;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.ledger.LedgerWork;
import com.aether.economy.ledger.MacroSnapshot;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.TransferReceipt;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.island.*;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.api.sync.ClusterSyncBus;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankGovernanceAndUpgradesTest {

    static final class TestLedger implements EconomyLedgerService {
        final CurrencyId coins = new CurrencyId(0, "coins");
        final CurrencyRegistry registry = new CurrencyRegistry(List.of(new CurrencySpec(
                coins, "Coins", "$", 2, 0, Long.MAX_VALUE, true, true, 0, true, null)));
        final Map<AccountId, Long> balances = new ConcurrentHashMap<>();
        volatile IslandRoutingPolicyProvider policy;

        @Override public CurrencyRegistry currencies() { return registry; }
        @Override public long balanceMinor(AccountId account, CurrencyId currency) {
            return balances.getOrDefault(account, 0L);
        }
        private static boolean isSystem(AccountId id) {
            return id.type() == AccountType.SYSTEM_MINT || id.type() == AccountType.TAX_SINK;
        }
        @Override public synchronized TransferReceipt executeAtomic(MultiLegTransfer tx) {
            long sum = 0L;
            for (LedgerLeg leg : tx.legs()) {
                sum += leg.deltaMinor();
                if (!isSystem(leg.account())) {
                    long cur = balances.getOrDefault(leg.account(), 0L);
                    long next = cur + leg.deltaMinor();
                    if (leg.checkBalance() && next < 0L) {
                        return TransferReceipt.rejected(tx.txId(), EconomyError.INSUFFICIENT_FUNDS);
                    }
                    if (leg.deltaMinor() > 0L && leg.maxCapMinor() > 0L && next > leg.maxCapMinor()) {
                        return TransferReceipt.rejected(tx.txId(), EconomyError.CAPACITY);
                    }
                }
            }
            if (sum != 0L) return TransferReceipt.rejected(tx.txId(), EconomyError.UNBALANCED);
            long[] after = new long[tx.legs().size()];
            for (int i = 0; i < tx.legs().size(); i++) {
                LedgerLeg leg = tx.legs().get(i);
                if (!isSystem(leg.account())) {
                    after[i] = balances.merge(leg.account(), leg.deltaMinor(), Long::sum);
                }
            }
            return TransferReceipt.ok(tx.txId(), after);
        }
        @Override public CompletionStage<TransferReceipt> submit(MultiLegTransfer tx) {
            return CompletableFuture.completedFuture(executeAtomic(tx));
        }
        @Override public <T> CompletionStage<T> transact(LedgerWork<T> work) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException());
        }
        @Override public void registerRoutingPolicy(@Nullable IslandRoutingPolicyProvider provider) { this.policy = provider; }
        @Override public @Nullable IslandRoutingPolicyProvider routingPolicy() { return policy; }
        @Override public MacroSnapshot macroSnapshot(CurrencyId currency) {
            return new MacroSnapshot(currency, 0, 0, 0, 0, Map.of());
        }
    }

    @Test
    void roleDailyBudgetsContributionsDividendsUpgradesAndCursorPaginationWorkEndToEnd(@TempDir Path dir) throws Exception {
        DatabaseConfig dbCfg = DatabaseConfig.defaults("asky_", "SQLITE", "bank_gov_test.db", 4);
        try (AetherDatabase aetherDb = new AetherDatabase(dir, dbCfg, "BankGovTest")) {
            aetherDb.initialize();
            DatabaseService dbService = () -> aetherDb;

            UUID islandId = UUID.randomUUID();
            UUID ownerId = UUID.randomUUID();
            UUID memberId = UUID.randomUUID();
            UUID roleId = UUID.randomUUID();

            Island island = mock(Island.class);
            IslandIdentity identity = mock(IslandIdentity.class);
            IslandGeometry geometry = mock(IslandGeometry.class);
            IslandMembership membership = mock(IslandMembership.class);
            IslandMetaContainer meta = mock(IslandMetaContainer.class);
            Map<IslandMetaKey<?>, Object> metaStore = new ConcurrentHashMap<>();
            doAnswer(inv -> { metaStore.put(inv.getArgument(0), inv.getArgument(1)); return null; })
                    .when(meta).set(any(), any());
            when(meta.get(any())).thenAnswer(inv -> Optional.ofNullable(metaStore.get(inv.getArgument(0))));

            when(island.id()).thenReturn(islandId);
            when(island.owner()).thenReturn(ownerId);
            when(island.identity()).thenReturn(identity);
            when(identity.name()).thenReturn("EmeraldIsle");
            when(island.geometry()).thenReturn(geometry);
            when(geometry.sizeChunks()).thenReturn(50);
            when(island.membership()).thenReturn(membership);
            when(island.meta()).thenReturn(meta);
            when(membership.owner()).thenReturn(ownerId);
            when(membership.isOwner(ownerId)).thenReturn(true);
            when(membership.isOwner(memberId)).thenReturn(false);
            IslandMember m = new IslandMember(memberId, roleId, Instant.now());
            when(membership.members()).thenReturn(List.of(m));
            when(membership.member(memberId)).thenReturn(Optional.of(m));
            when(membership.role(roleId)).thenReturn(Optional.of(new IslandRole(roleId, "member", 1, null)));

            AetherSkyProvider api = mock(AetherSkyProvider.class);
            SpatialIndex spatial = mock(SpatialIndex.class);
            ClusterSyncBus sync = mock(ClusterSyncBus.class);
            QuotaResolver quotas = mock(QuotaResolver.class);
            AetherExecutors execs = mock(AetherExecutors.class);
            PlayerDataService players = mock(PlayerDataService.class);
            IslandGeometryService geomSvc = mock(IslandGeometryService.class);

            when(api.database()).thenReturn(dbService);
            when(api.spatial()).thenReturn(spatial);
            when(spatial.getIslandById(islandId)).thenReturn(Optional.of(island));
            when(spatial.allActiveIslands()).thenReturn(List.of(island));
            when(api.syncBus()).thenReturn(sync);
            when(sync.isDistributed()).thenReturn(false);
            when(api.quotas()).thenReturn(quotas);
            when(quotas.resolveQuota(any(), any(), anyString(), anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(4));
            when(api.executors()).thenReturn(execs);
            when(execs.io()).thenReturn((Executor) Runnable::run);
            when(api.players()).thenReturn(players);
            when(players.resolveName(any())).thenReturn("Player");
            when(api.geometry()).thenReturn(geomSvc);
            when(api.placeholders()).thenReturn(PlaceholderRegistry.NOOP);

            BankConfig.Settings settings = new BankConfig.Settings(
                    BankConfig.Profile.COMMERCIAL_TAX,
                    new BankConfig.Treasury(true, 10_000_000.0, 0.01, BankConfig.Deletion.REFUND_OWNER, 30, 500, "UTC",
                            new BankConfig.Coalescing(false, 5, 10_000.0)),
                    new BankConfig.Interest(false, 24, 7, 100_000.0, 0.01, 0.002, 5_000.0),
                    new BankConfig.Upkeep(false, 0.0, 0.0, BankConfig.InsufficientFunds.SUSPEND_BUFFS),
                    new BankConfig.Machines(BankConfig.MachineOverflow.OVERFLOW_TO_PERSONAL, Set.of(),
                            new BankConfig.TenantRent(true, 0.05, 0.50, 0.15)),
                    new BankConfig.Governance(0.20, 0.0, 1.0, false,
                            Map.of("member", new BankConfig.RoleBudgetSpec(50.0, 20.0))),
                    BankConfig.Upgrades.DEFAULTS
            );
            BankConfig bankCfg = new BankConfig(settings);
            TestLedger ledger = new TestLedger();

            try (IslandBankServiceImpl bank = new IslandBankServiceImpl(api, () -> bankCfg, () -> ledger)) {
                BankGovernanceAndUpgrades gov = new BankGovernanceAndUpgrades(api, bank, () -> bankCfg);
                bank.attachGovernance(gov);

                // 1. Role Daily Budget
                assertTrue(gov.tryConsumeDailyBudget(island, memberId, 3_000L, false));
                assertEquals(2_000L, gov.remainingDailyBudget(island, memberId, false));
                assertFalse(gov.tryConsumeDailyBudget(island, memberId, 2_500L, false), "Exceeding daily spend budget must fail");
                assertTrue(gov.tryConsumeDailyBudget(island, ownerId, 999_999L, true), "Owner is unlimited");

                // 2. Contributions & Single-Tx Atomic Weighted Dividend
                assertTrue(bank.depositAtomic(islandId, ownerId, 30_000_000L, TxSource.MANUAL_DEPOSIT, "Test", "seed", Long.MAX_VALUE).success());
                assertTrue(bank.depositAtomic(islandId, memberId, 10_000_000L, TxSource.ECOSYSTEM_DIRECT, "Minions", "sale", Long.MAX_VALUE).success());
                var contribs = gov.memberContributions(islandId);
                assertEquals(2, contribs.size());
                assertEquals(ownerId, contribs.getFirst().playerId());

                var div = gov.distributeDividend(island, ownerId, 4_000_000L, true);
                assertTrue(div.success());
                assertEquals(2, div.recipients());
                assertEquals(3_000_000L, ledger.balanceMinor(AccountId.player(ownerId), ledger.coins));
                assertEquals(1_000_000L, ledger.balanceMinor(AccountId.player(memberId), ledger.coins));

                // 3. Public Upgrade Tree + Dynamic Quota Meta + Buff Suspension
                var upMinion = gov.purchaseUpgrade(island, ownerId, BankGovernanceAndUpgrades.UPGRADE_MINION_SLOTS);
                assertTrue(upMinion.success());
                assertEquals(1, upMinion.newLevel());
                assertEquals(2, metaStore.get(BankGovernanceAndUpgrades.META_QUOTA_MINION_SLOTS));

                var upFly = gov.purchaseUpgrade(island, ownerId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY);
                assertTrue(upFly.success());
                assertTrue(gov.isUpgradeActive(islandId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY));

                long bal = bank.cachedBalanceScaled(islandId);
                assertTrue(bank.withdrawAtomic(islandId, ownerId, bal, TxSource.MANUAL_WITHDRAW, "Test", "drain").success());
                gov.processBuffUpkeep(island, BankConfig.InsufficientFunds.SUSPEND_BUFFS);
                assertFalse(gov.isUpgradeActive(islandId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY));

                // 4. Flush + Keyset Cursor Pagination + In-Memory Ranking
                bank.flush();
                var page1 = bank.queryLedgerCursor(islandId, 0L, 2, IslandBankServiceImpl.LedgerFilter.ALL, null).join();
                assertEquals(2, page1.size());
                long cursor = page1.getLast().id();
                var page2 = bank.queryLedgerCursor(islandId, cursor, 2, IslandBankServiceImpl.LedgerFilter.ALL, null).join();
                assertFalse(page2.isEmpty());
                assertTrue(page2.getFirst().id() < cursor, "Keyset cursor page must strictly descend by id");

                assertTrue(bank.depositAtomic(islandId, ownerId, 50_000L, TxSource.MANUAL_DEPOSIT, "Test", "rank", Long.MAX_VALUE).success());
                bank.refreshRanking();
                assertEquals(1, bank.rankOf(islandId));
                assertEquals(1, bank.topBalancesSnapshot().size());
                assertTrue(gov.valuationPoints(island) > 50L);
            }
        }
    }
}
