package com.aether.sky.addon.bank;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.island.*;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.api.sync.ClusterSyncBus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankGovernanceAndUpgradesTest {

    @Test
    void roleDailyBudgetsContributionsDividendsUpgradesAndCursorPaginationWorkEndToEnd(@TempDir Path dir) throws Exception {
        DatabaseConfig dbCfg = DatabaseConfig.defaults("asky_", "SQLITE", "bank_gov_test.db", 4);
        try (AetherDatabase aetherDb = new AetherDatabase(dir, dbCfg, "BankGovTest")) {
            aetherDb.initialize();
            DatabaseService dbService = new DatabaseService() {
                @Override public boolean isSqlite() { return true; }
                @Override public String tablePrefix() { return "asky_"; }
                @Override public Connection getConnection() throws SQLException { return aetherDb.borrowConnection(); }
                @Override public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
                    try (Connection c = getConnection()) { return CompletableFuture.completedFuture(action.apply(c)); }
                    catch (SQLException ex) { return CompletableFuture.failedFuture(ex); }
                }
                @Override public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
                    try (Connection c = getConnection()) { action.accept(c); return CompletableFuture.completedFuture(null); }
                    catch (SQLException ex) { return CompletableFuture.failedFuture(ex); }
                }
                @Override public int migrate(String ns, List<SchemaMigrationStep> migrations) throws SQLException {
                    int max = 0;
                    try (Connection c = getConnection()) {
                        for (SchemaMigrationStep step : migrations) {
                            step.apply(c, SqlDialectKind.SQLITE, tablePrefix());
                            max = Math.max(max, step.version());
                        }
                    }
                    return max;
                }
            };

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
            when(geometry.protectionRadius()).thenReturn(50);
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
            EconomyService eco = mock(EconomyService.class);
            Map<UUID, Long> wallets = new ConcurrentHashMap<>();
            when(eco.isAvailable()).thenReturn(true);
            when(eco.depositScaled(any(), anyLong())).thenAnswer(inv -> {
                wallets.merge(inv.getArgument(0), inv.getArgument(1), Long::sum);
                return true;
            });

            when(api.database()).thenReturn(dbService);
            when(api.spatial()).thenReturn(spatial);
            when(spatial.getIslandById(islandId)).thenReturn(Optional.of(island));
            when(spatial.allActiveIslands()).thenReturn(List.of(island));
            when(api.syncBus()).thenReturn(sync);
            when(sync.isDistributed()).thenReturn(false);
            when(api.quotas()).thenReturn(quotas);
            when(quotas.resolveQuota(any(), any(), anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(3));
            when(api.executors()).thenReturn(execs);
            when(execs.io()).thenReturn((Executor) Runnable::run);
            when(api.players()).thenReturn(players);
            when(players.resolveName(any())).thenReturn("Player");
            when(api.geometry()).thenReturn(geomSvc);
            when(api.economy()).thenReturn(eco);
            when(api.placeholders()).thenReturn(PlaceholderRegistry.NOOP);

            BankConfig.Settings settings = new BankConfig.Settings(
                    BankConfig.Profile.COMMERCIAL_TAX,
                    new BankConfig.Treasury(true, 10_000_000.0, 0.01, BankConfig.Deletion.REFUND_OWNER, 30, 500, "UTC", 10,
                            new BankConfig.Coalescing(false, 5, 10_000.0)),
                    new BankConfig.ExternalShopBridge(false, true, false, false, "", BankConfig.SubCentPolicy.PASS_THROUGH,
                            new BankConfig.WalletMarshalling(BankConfig.AsyncMarshalMode.AUTO, false, 2500, Set.of()),
                            new BankConfig.MultiIsland(false, true, true, BankConfig.AmbiguousFallback.FALLBACK_PERSONAL, false),
                            new BankConfig.Channel(false, BankConfig.Filter.WHITELIST, List.of(), List.of(), null, null, null, null, null, null, null, Map.of()),
                            new BankConfig.Channel(false, BankConfig.Filter.WHITELIST, List.of(), List.of(), null, null, null, null, null, null, null, Map.of())),
                    new BankConfig.Interest(false, 24, 7, 100_000.0, 0.01, 0.002, 5_000.0),
                    new BankConfig.Upkeep(false, 0.0, 0.0, BankConfig.InsufficientFunds.SUSPEND_BUFFS),
                    new BankConfig.Machines(BankConfig.MachineOverflow.OVERFLOW_TO_PERSONAL, Set.of(),
                            new BankConfig.TenantRent(true, 0.05, 0.50, 0.15)),
                    new BankConfig.Governance(0.20, 0.0, 1.0, false,
                            Map.of("member", new BankConfig.RoleBudgetSpec(50.0, 20.0))),
                    BankConfig.Upgrades.DEFAULTS
            );
            BankConfig bankCfg = new BankConfig(settings);

            try (IslandBankServiceImpl bank = new IslandBankServiceImpl(api, () -> bankCfg)) {
                BankGovernanceAndUpgrades gov = new BankGovernanceAndUpgrades(api, bank, () -> bankCfg);
                bank.attachGovernance(gov);

                // 1. Role Daily Budget
                assertTrue(gov.tryConsumeDailyBudget(island, memberId, 3_000L, false));
                assertEquals(2_000L, gov.remainingDailyBudget(island, memberId, false));
                assertFalse(gov.tryConsumeDailyBudget(island, memberId, 2_500L, false), "Exceeding daily spend budget must fail");
                assertTrue(gov.tryConsumeDailyBudget(island, ownerId, 999_999L, true), "Owner is unlimited");

                // 2. Contributions & Weighted Dividend
                assertTrue(bank.depositAtomic(islandId, ownerId, 30_000_000L, TxSource.MANUAL_DEPOSIT, "Test", "seed", Long.MAX_VALUE).success());
                assertTrue(bank.depositAtomic(islandId, memberId, 10_000_000L, TxSource.ECOSYSTEM_DIRECT, "Minions", "sale", Long.MAX_VALUE).success());
                var contribs = gov.memberContributions(islandId);
                assertEquals(2, contribs.size());
                assertEquals(ownerId, contribs.getFirst().playerId());

                var div = gov.distributeDividend(island, ownerId, 4_000_000L, true);
                assertTrue(div.success());
                assertEquals(2, div.recipients());
                assertEquals(3_000_000L, wallets.get(ownerId));
                assertEquals(1_000_000L, wallets.get(memberId));

                // 3. Public Upgrade Tree + Dynamic Quota Meta + Buff Suspension
                var upMinion = gov.purchaseUpgrade(island, ownerId, BankGovernanceAndUpgrades.UPGRADE_MINION_SLOTS);
                assertTrue(upMinion.success());
                assertEquals(1, upMinion.newLevel());
                assertEquals(2, metaStore.get(BankGovernanceAndUpgrades.META_QUOTA_MINION_SLOTS));

                var upFly = gov.purchaseUpgrade(island, ownerId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY);
                assertTrue(upFly.success());
                assertTrue(gov.isUpgradeActive(islandId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY));

                // Drain treasury and verify SUSPEND_BUFFS smoothly deactivates buff_fly
                long bal = bank.cachedBalanceScaled(islandId);
                assertTrue(bank.withdrawAtomic(islandId, ownerId, bal, TxSource.MANUAL_WITHDRAW, "Test", "drain").success());
                gov.processBuffUpkeep(island, BankConfig.InsufficientFunds.SUSPEND_BUFFS);
                assertFalse(gov.isUpgradeActive(islandId, BankGovernanceAndUpgrades.UPGRADE_BUFF_FLY));

                // 4. Flush + Keyset Cursor Pagination + Min-Heap Ranking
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
