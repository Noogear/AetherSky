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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
            when(addons.getGameMode("classic")).thenReturn(Optional.empty());
            when(api.addons()).thenReturn(addons);
            QuotaResolver quotas = mock(QuotaResolver.class);
            when(quotas.resolveQuota(eq(actor), eq(island), eq("warps"), anyInt())).thenReturn(1);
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
}
