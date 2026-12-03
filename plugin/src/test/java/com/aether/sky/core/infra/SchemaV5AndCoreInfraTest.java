package com.aether.sky.core.infra;

import com.aether.database.DatabaseConfig;

import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandModifierService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.audit.AuditLogServiceImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.limit.QuotaResolverImpl;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.spi.DefaultIslandModifierService;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import com.aether.sky.core.world.IslandSnapshotServiceImpl;
import com.aether.sky.core.world.RegionPurgeService;
import com.aether.sky.core.maintenance.HousekeepingService;
import com.aether.sky.core.sync.ClusterPresenceService;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.world.WorldEditEngine;
import java.nio.file.Files;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchemaV5AndCoreInfraTest {

    @Test
    void auditLogAndPersistentCooldownsRoundTripAcrossRestart(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "aethersky_v5" + ".db", "127.0.0.1", 3306, "aethersky_v5", "root", "", "aethersky_"
        , false, true, 4, 1200L);
        UUID islandId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();

        HikariStorageEngine storage1 = new HikariStorageEngine(dbCfg, tempDir, io);
        try {
            AuditLogServiceImpl audit = new AuditLogServiceImpl(storage1);
            audit.initializeSequenceSync();
            audit.record(islandId, AuditAction.CREATE, actorId, null, "gamemode=classic").join();
            audit.record(islandId, AuditAction.MEMBER_JOIN, actorId, targetId, "role=member").join();

            List<AuditEntry> recent = audit.listRecent(islandId, 10).join();
            assertEquals(2, recent.size());
            assertEquals(AuditAction.MEMBER_JOIN, recent.get(0).action());
            assertEquals(targetId, recent.get(0).targetId());
            assertEquals(AuditAction.CREATE, recent.get(1).action());

            CooldownServiceImpl cd1 = new CooldownServiceImpl(storage1);
            cd1.loadAllSync();
            cd1.setCooldown(actorId, "classic:create", Duration.ofSeconds(120)).join();
            assertTrue(cd1.isOnCooldown(actorId, "classic:create"));
            assertTrue(cd1.remainingSeconds(actorId, "classic:create") > 100);
        } finally {
            storage1.close();
        }

        // Reopen DB to verify persistence across server restarts
        HikariStorageEngine storage2 = new HikariStorageEngine(dbCfg, tempDir, io);
        try {
            CooldownServiceImpl cd2 = new CooldownServiceImpl(storage2);
            cd2.loadAllSync();
            assertTrue(cd2.isOnCooldown(actorId, "classic:create"));
            cd2.clearCooldown(actorId, "classic:create").join();
            assertFalse(cd2.isOnCooldown(actorId, "classic:create"));

            AuditLogServiceImpl audit2 = new AuditLogServiceImpl(storage2);
            audit2.initializeSequenceSync();
            assertEquals(2, audit2.listRecent(islandId, 10).join().size());
            int purged = audit2.purgeOlderThan(System.currentTimeMillis() + 60_000L).join();
            assertEquals(2, purged);
            assertEquals(0, audit2.listRecent(islandId, 10).join().size());
        } finally {
            storage2.close();
            io.shutdownNow();
        }
    }

    @Test
    void clusterDistributedLocksAndTeamChatPayloadSync(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "aethersky_sync_v5" + ".db", "127.0.0.1", 3306, "aethersky_sync_v5", "root", "", "aethersky_"
        , false, true, 4, 1200L);
        HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io);
        try {
            SqlClusterSyncBus nodeA = new SqlClusterSyncBus(storage, "node-A", 60);
            SqlClusterSyncBus nodeB = new SqlClusterSyncBus(storage, "node-B", 60);
            nodeA.initializeCursorSync();
            nodeB.initializeCursorSync();

            // Distributed lease lock exclusion
            assertTrue(nodeA.tryAcquireLock("slot:classic", Duration.ofSeconds(30)).join());
            assertFalse(nodeB.tryAcquireLock("slot:classic", Duration.ofSeconds(30)).join());
            nodeA.releaseLock("slot:classic").join();
            assertTrue(nodeB.tryAcquireLock("slot:classic", Duration.ofSeconds(30)).join());
            nodeB.releaseLock("slot:classic").join();

            // Cross-node TEAM_CHAT payload delivery
            List<ClusterSyncBus.SyncMessage> received = new ArrayList<>();
            nodeB.subscribe(received::add);
            UUID islandId = UUID.randomUUID();
            UUID senderId = UUID.randomUUID();
            nodeA.publishTeamChat(islandId, senderId, "Steve|Hello cluster!").join();

            assertEquals(1, nodeB.pollOnce().join());
            assertEquals(1, received.size());
            assertEquals(ClusterSyncBus.SyncAction.TEAM_CHAT, received.get(0).action());
            assertEquals("Steve|Hello cluster!", received.get(0).payload());
        } finally {
            storage.close();
            io.shutdownNow();
        }
    }

    @Test
    void quotaResolverCombinesConfigPermissionsAndModifierBonuses() {
        CoreConfig.LimitsSection limits = new CoreConfig.LimitsSection(
                100,
                Map.of("OBSERVER", 64, "HOPPER", 16),
                Map.of("VILLAGER", 12)
        );
        DefaultIslandModifierService modifiers = new DefaultIslandModifierService();
        modifiers.registerProvider("upgrade-addon", new IslandModifierService.ModifierProvider() {
            @Override
            public double multiplier(Island island, String modifierKey) {
                return "crop-growth".equals(modifierKey) ? 1.5 : 1.0;
            }

            @Override
            public int additiveBonus(Island island, String modifierKey) {
                if ("limit.members".equals(modifierKey)) return 4;
                if ("limit.block.observer".equals(modifierKey)) return 16;
                return 0;
            }
        });

        QuotaResolverImpl resolver = new QuotaResolverImpl(() -> limits, modifiers);
        Island island = mock(Island.class);
        Player vip = mock(Player.class);
        PermissionAttachmentInfo pMembers = mock(PermissionAttachmentInfo.class);
        when(pMembers.getValue()).thenReturn(true);
        when(pMembers.getPermission()).thenReturn("aethersky.limit.members.12");
        PermissionAttachmentInfo pObs = mock(PermissionAttachmentInfo.class);
        when(pObs.getValue()).thenReturn(true);
        when(pObs.getPermission()).thenReturn("aethersky.limit.block.observer.96");
        when(vip.getEffectivePermissions()).thenReturn(Set.of(pMembers, pObs));

        // Base 8 -> perm 12 -> +4 modifier = 16
        assertEquals(16, resolver.resolveQuota(vip, island, "members", 8));
        // Base 64 -> perm 96 -> +16 modifier = 112
        assertEquals(112, resolver.resolveBlockLimit(island, vip, Material.OBSERVER));
        // Legacy fallback: hopper = 16
        assertEquals(16, resolver.resolveBlockLimit(island, vip, Material.HOPPER));
        // Typed entity limit: villager = 12
        assertEquals(12, resolver.resolveEntityLimit(island, vip, EntityType.VILLAGER));
        // Multiplier resolution
        assertEquals(1.5, modifiers.resolveMultiplier(island, "crop-growth", 1.0), 0.0001);

        CoreProfiler profiler = new CoreProfiler();
        profiler.recordProtectionCheck(true, 5_000L);
        profiler.recordProtectionCheck(false, 15_000L);
        assertEquals(2L, profiler.protectionChecks());
        assertEquals(1L, profiler.protectionDenies());
        assertEquals(10.0, profiler.avgProtectionMicros(), 0.01);
    }

    @Test
    void snapshotServiceListsAndDeletesSnapshots(@TempDir Path tempDir) throws Exception {
        UUID islandId = UUID.randomUUID();
        Path islandDir = tempDir.resolve("data/snapshots").resolve(islandId.toString());
        Files.createDirectories(islandDir);
        Files.writeString(islandDir.resolve("snap-1.schem"), "dummy1");
        Thread.sleep(20L);
        Files.writeString(islandDir.resolve("snap-2.schem"), "dummy2");

        WorldEditEngine mockEngine = mock(WorldEditEngine.class);
        CoreConfig.MaintenanceSection maint = new CoreConfig.MaintenanceSection(true, 30, 0, true, true, 2, 90, 60, 0, 7, false);
        IslandSnapshotServiceImpl svc = new IslandSnapshotServiceImpl(
                tempDir, () -> mockEngine, () -> maint, com.aether.sky.api.audit.AuditLogService.NOOP
        );

        List<IslandSnapshotService.SnapshotInfo> list = svc.listSnapshots(islandId);
        assertEquals(2, list.size());
        assertEquals("snap-2.schem", list.get(0).name());
        assertTrue(svc.deleteSnapshot(islandId, "snap-1"));
        assertEquals(1, svc.listSnapshots(islandId).size());
        assertFalse(svc.deleteSnapshot(islandId, "nonexistent"));
    }

    @Test
    void regionPurgeDeletesOnlyUnoccupiedMcaFiles(@TempDir Path tempDir) throws Exception {
        Path regionDir = tempDir.resolve("region");
        Files.createDirectories(regionDir);
        Files.writeString(regionDir.resolve("r.0.0.mca"), "occupied-region-data");
        Files.writeString(regionDir.resolve("r.5.5.mca"), "empty-region-data");

        Island occupied = mock(Island.class);
        IslandGeometry geo = mock(IslandGeometry.class);
        when(occupied.id()).thenReturn(UUID.randomUUID());
        when(occupied.gameModeId()).thenReturn("classic");
        when(occupied.geometry()).thenReturn(geo);
        when(geo.primaryWorld()).thenReturn("skyblock");
        when(geo.centerX()).thenReturn(0);
        when(geo.centerZ()).thenReturn(0);
        when(geo.maxRadius()).thenReturn(100);

        SpatialIslandIndex spatial = mock(SpatialIslandIndex.class);
        when(spatial.allActiveIslands()).thenReturn(List.of(occupied));

        RegionPurgeService purge = new RegionPurgeService(spatial);
        RegionPurgeService.PurgeReport report = purge.purgeEmptyRegionsInDir(regionDir, "skyblock", null, List.of());
        assertEquals(2, report.scannedRegions());
        assertEquals(1, report.deletedRegions());
        assertTrue(Files.exists(regionDir.resolve("r.0.0.mca")));
        assertFalse(Files.exists(regionDir.resolve("r.5.5.mca")));
    }

    @Test
    void housekeepingPresenceAndSpawnRegionWork(@TempDir Path tempDir) throws Exception {
        CoreConfig.SpawnRegion spawn = new CoreConfig.SpawnRegion(true, "skyblock", 0, 0, 50, CoreConfig.SpawnRegion.DEFAULT_ALLOWED_PERMISSIONS);
        assertTrue(spawn.contains("skyblock", 25, -50));
        assertFalse(spawn.contains("skyblock", 51, 0));
        assertFalse(spawn.contains("other", 0, 0));

        ClusterPresenceService presence = new ClusterPresenceService(new NoOpClusterSyncBus("node-1"));
        UUID remotePlayer = UUID.randomUUID();
        presence.handleRemotePresence(remotePlayer, "node-2", "JOIN");
        assertEquals(1, presence.remoteOnlineCount());
        presence.handleRemotePresence(remotePlayer, "node-2", "QUIT");
        assertEquals(0, presence.remoteOnlineCount());

        ExecutorService io = Executors.newSingleThreadExecutor();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "aethersky_hk" + ".db", "127.0.0.1", 3306, "aethersky_hk", "root", "", "aethersky_"
        , false, true, 4, 1200L);
        HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io);
        try {
            AuditLogServiceImpl audit = new AuditLogServiceImpl(storage);
            audit.initializeSequenceSync();
            CooldownServiceImpl cds = new CooldownServiceImpl(storage);
            cds.loadAllSync();
            CoreProfiler profiler = new CoreProfiler();
            CoreConfig.MaintenanceSection maint = new CoreConfig.MaintenanceSection(true, 30, 0, false, false, 5, 90, 60, 0, 7, false);
            HousekeepingService hk = new HousekeepingService(storage, audit, cds, () -> maint, profiler);
            hk.runOnce().join();
            assertEquals(1L, profiler.housekeepingRuns());
        } finally {
            storage.close();
            io.shutdownNow();
        }
    }
}
