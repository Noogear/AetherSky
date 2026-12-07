package com.aether.sky.addon.warps;

import com.aether.config.core.ConfigManager;
import com.aether.database.DatabaseConfig;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.limit.QuotaResolver;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WarpsAddonTest {

    @Test
    void warpServiceMigratesSchemaCrudAndEnforcesQuotas(@TempDir Path tempDir) throws Exception {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl("jdbc:sqlite:" + tempDir.resolve("warps.db"));
        hc.setMaximumPoolSize(2);
        HikariDataSource ds = new HikariDataSource(hc);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            DatabaseService db = new DatabaseService() {
                @Override public boolean isSqlite() { return true; }
                @Override public String tablePrefix() { return "aethersky_"; }
                @Override public Connection getConnection() throws SQLException { return ds.getConnection(); }
                @Override public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
                    return CompletableFuture.supplyAsync(() -> {
                        try (Connection c = ds.getConnection()) { return action.apply(c); }
                        catch (SQLException e) { throw new RuntimeException(e); }
                    }, exec);
                }
                @Override public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
                    return CompletableFuture.runAsync(() -> {
                        try (Connection c = ds.getConnection()) { action.accept(c); }
                        catch (SQLException e) { throw new RuntimeException(e); }
                    }, exec);
                }
                @Override public int migrate(String ns, List<SchemaMigrationStep> migrations) throws SQLException {
                    try (Connection c = ds.getConnection()) {
                        int max = 0;
                        for (SchemaMigrationStep step : migrations) {
                            step.apply(c, SqlDialectKind.SQLITE, tablePrefix());
                            max = Math.max(max, step.version());
                        }
                        return max;
                    }
                }
            };

            UUID islandId = UUID.randomUUID();
            UUID actorId = UUID.randomUUID();
            Island island = mock(Island.class);
            IslandGeometry geom = mock(IslandGeometry.class);
            when(island.id()).thenReturn(islandId);
            when(island.gameModeId()).thenReturn("classic");
            when(island.geometry()).thenReturn(geom);
            when(geom.contains(10, 10)).thenReturn(true);

            Player actor = mock(Player.class);
            when(actor.getUniqueId()).thenReturn(actorId);
            when(actor.hasPermission(WarpService.ADMIN_BYPASS)).thenReturn(false);

            AetherSkyProvider api = mock(AetherSkyProvider.class);
            when(api.database()).thenReturn(db);
            when(api.economy()).thenReturn(EconomyService.NOOP);
            when(api.actionHints()).thenReturn(ActionHintRegistry.NOOP);
            AddonManager addons = mock(AddonManager.class);
            when(addons.activeGameMode()).thenReturn(Optional.empty());
            when(api.addons()).thenReturn(addons);
            QuotaResolver quotas = mock(QuotaResolver.class);
            when(quotas.resolveQuota(eq(actor), eq(island), eq("warps"), eq("count"), anyInt())).thenReturn(1);
            when(api.quotas()).thenReturn(quotas);

            WarpsConfig cfg = new WarpsConfig(1, true);
            WarpService svc = new WarpService(api, () -> cfg);
            svc.initializeAndHydrate();

            World world = mock(World.class);
            when(world.getName()).thenReturn("skyblock_world");
            Location loc = new Location(world, 10.5, 100.0, 10.5);

            var ok = svc.setWarp(island, actor, "shop", loc, true).join();
            assertTrue(ok.isSuccess());
            assertEquals(1, svc.listWarps(islandId).size());
            assertEquals(1, svc.listPublicWarps().size());

            // 2nd warp denied by quota = 1
            var quotaDenied = svc.setWarp(island, actor, "farm", loc, false).join();
            assertEquals(WarpService.SetWarpStatus.MAX_WARPS_REACHED, quotaDenied.status());

            // Reload cache from DB confirms persistence
            WarpService reloaded = new WarpService(api, () -> cfg);
            reloaded.reloadCacheSync();
            assertTrue(reloaded.getWarp(islandId, "shop").isPresent());
            assertTrue(reloaded.getWarp(islandId, "shop").get().isPublic());

            assertTrue(reloaded.deleteWarp(islandId, "shop").join());
            assertTrue(reloaded.listWarps(islandId).isEmpty());
        } finally {
            exec.shutdownNow();
            ds.close();
        }
    }

    @Test
    void warpServiceChargesConfiguredFeeRespectingChargeTargetAndNeverReadsActionHints(@TempDir Path tempDir) throws Exception {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl("jdbc:sqlite:" + tempDir.resolve("warps_eco.db"));
        hc.setMaximumPoolSize(2);
        HikariDataSource ds = new HikariDataSource(hc);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.atomic.AtomicBoolean failNextWrite = new java.util.concurrent.atomic.AtomicBoolean(false);
            DatabaseService db = new DatabaseService() {
                @Override public boolean isSqlite() { return true; }
                @Override public String tablePrefix() { return "aethersky_"; }
                @Override public Connection getConnection() throws SQLException { return ds.getConnection(); }
                @Override public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
                    return CompletableFuture.supplyAsync(() -> {
                        try (Connection c = ds.getConnection()) { return action.apply(c); }
                        catch (SQLException e) { throw new RuntimeException(e); }
                    }, exec);
                }
                @Override public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
                    if (failNextWrite.getAndSet(false)) {
                        return CompletableFuture.failedFuture(new SQLException("simulated write failure"));
                    }
                    return CompletableFuture.runAsync(() -> {
                        try (Connection c = ds.getConnection()) { action.accept(c); }
                        catch (SQLException e) { throw new RuntimeException(e); }
                    }, exec);
                }
                @Override public int migrate(String ns, List<SchemaMigrationStep> migrations) throws SQLException {
                    try (Connection c = ds.getConnection()) {
                        int max = 0;
                        for (SchemaMigrationStep step : migrations) {
                            step.apply(c, SqlDialectKind.SQLITE, tablePrefix());
                            max = Math.max(max, step.version());
                        }
                        return max;
                    }
                }
            };

            UUID islandId = UUID.randomUUID();
            UUID ownerId = UUID.randomUUID();
            UUID memberId = UUID.randomUUID();

            java.util.Map<UUID, Double> balances = new java.util.concurrent.ConcurrentHashMap<>();
            balances.put(ownerId, 100.0);
            balances.put(memberId, 500.0);
            EconomyService eco = mock(EconomyService.class);
            when(eco.charge(any())).thenAnswer(invocation -> {
                EconomyService.ChargeRequest request = invocation.getArgument(0);
                assertNull(request.fundingPolicyOverride());
                double fee = request.amountScaled() / 100.0;
                if (fee == 0 || request.adminBypass()) {
                    return new EconomyService.ChargeResult(EconomyService.ChargeStatus.FREE, null, "");
                }
                UUID owner = request.island().owner();
                if (balances.get(owner) < fee) {
                    return new EconomyService.ChargeResult(EconomyService.ChargeStatus.INSUFFICIENT_FUNDS, null, "$" + fee);
                }
                balances.compute(owner, (id, value) -> value - fee);
                return new EconomyService.ChargeResult(EconomyService.ChargeStatus.CHARGED,
                        new EconomyService.ChargeReceipt(request.reasonCode(), request.island().id(), request.actorId(), 0, owner, request.amountScaled()), "$" + fee);
            });
            doAnswer(invocation -> {
                EconomyService.ChargeReceipt receipt = invocation.getArgument(0);
                if (receipt != null) balances.merge(receipt.personalPayerId(), receipt.personalChargedScaled() / 100.0, Double::sum);
                return null;
            }).when(eco).refund(any(), anyString());

            Island island = mock(Island.class);
            IslandGeometry geom = mock(IslandGeometry.class);
            when(island.id()).thenReturn(islandId);
            when(island.owner()).thenReturn(ownerId);
            when(island.gameModeId()).thenReturn("classic");
            when(island.geometry()).thenReturn(geom);
            when(geom.contains(10, 10)).thenReturn(true);

            Player member = mock(Player.class);
            when(member.getUniqueId()).thenReturn(memberId);
            when(member.hasPermission(WarpService.ADMIN_BYPASS)).thenReturn(false);
            when(member.hasPermission(com.aether.sky.api.permission.SkyPermissions.BYPASS_COST)).thenReturn(false);

            ActionHintRegistry hints = mock(ActionHintRegistry.class);
            AetherSkyProvider api = mock(AetherSkyProvider.class);
            when(api.database()).thenReturn(db);
            when(api.economy()).thenReturn(eco);
            when(api.actionHints()).thenReturn(hints);
            QuotaResolver quotas = mock(QuotaResolver.class);
            when(quotas.resolveQuota(eq(member), eq(island), eq("warps"), eq("count"), anyInt())).thenReturn(5);
            when(api.quotas()).thenReturn(quotas);

            WarpsConfig cfg = new WarpsConfig(5, true, 75.0);
            WarpService svc = new WarpService(api, () -> cfg);
            svc.initializeAndHydrate();

            World world = mock(World.class);
            when(world.getName()).thenReturn("skyblock_world");
            Location loc = new Location(world, 10.5, 100.0, 10.5);

            // 1. New warp charges OWNER (not member), and never reads ActionHintRegistry!
            var created = svc.setWarp(island, member, "market", loc, true).join();
            assertTrue(created.isSuccess());
            assertEquals(25.0, balances.get(ownerId), 0.001);
            assertEquals(500.0, balances.get(memberId), 0.001);
            verify(hints, never()).collect(any());

            // 2. Updating existing warp is free
            var updated = svc.setWarp(island, member, "market", loc, false).join();
            assertTrue(updated.isSuccess());
            assertEquals(25.0, balances.get(ownerId), 0.001);

            // 3. Insufficient funds for 2nd warp (owner only has 25 < 75)
            var broke = svc.setWarp(island, member, "arena", loc, false).join();
            assertEquals(WarpService.SetWarpStatus.INSUFFICIENT_FUNDS, broke.status());

            // 4. adminBypass=true bypasses fee completely
            var adminFree = svc.setWarp(island, member, "admin_warp", loc, false, true).join();
            assertTrue(adminFree.isSuccess());
            assertEquals(25.0, balances.get(ownerId), 0.001);

            // 5. DB write failure refunds OWNER automatically
            balances.put(ownerId, 100.0);
            failNextWrite.set(true);
            var dbFailed = svc.setWarp(island, member, "refund_me", loc, false).join();
            assertEquals(WarpService.SetWarpStatus.ERROR, dbFailed.status());
            assertEquals(100.0, balances.get(ownerId), 0.001);
        } finally {
            exec.shutdownNow();
            ds.close();
        }
    }
}
