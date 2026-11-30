package com.aether.sky.core.sync;

import com.aether.config.common.DatabaseConfigSection;

import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SqlClusterSyncBusTest {

    @Test
    void deliversPeerEventsFiltersSelfOriginAndPrunesOldEntries(@TempDir Path tempDir) throws Exception {
        DatabaseConfigSection dbCfg = new DatabaseConfigSection("SQLITE", "data/" + "cluster" + ".db", "127.0.0.1", 3306, "cluster", "root", "", "aethersky_"
        , false, true, 1, 1200L);

        try (var io = Executors.newFixedThreadPool(2);
             HikariStorageEngine dbA = new HikariStorageEngine(dbCfg, tempDir, io);
             HikariStorageEngine dbB = new HikariStorageEngine(dbCfg, tempDir, io)) {

            SqlClusterSyncBus nodeA = new SqlClusterSyncBus(dbA, "node-a", 60);
            SqlClusterSyncBus nodeB = new SqlClusterSyncBus(dbB, "node-b", 60);
            nodeA.initializeCursorSync();
            nodeB.initializeCursorSync();

            List<ClusterSyncBus.SyncMessage> receivedA = new ArrayList<>();
            List<ClusterSyncBus.SyncMessage> receivedB = new ArrayList<>();
            nodeA.subscribe(receivedA::add);
            nodeB.subscribe(receivedB::add);

            UUID isl1 = UUID.randomUUID();
            UUID plr1 = UUID.randomUUID();
            nodeA.publishIslandUpdate(isl1).join();
            nodeA.publishPlayerEvacuate(isl1, plr1).join();

            // Self-origin should not trigger listeners on nodeA
            assertEquals(0, nodeA.pollOnce().join());
            assertTrue(receivedA.isEmpty());

            // Peer nodeB should receive both events
            assertEquals(2, nodeB.pollOnce().join());
            assertEquals(2, receivedB.size());
            assertEquals(ClusterSyncBus.SyncAction.ISLAND_UPDATED, receivedB.get(0).action());
            assertEquals(isl1, receivedB.get(0).islandId());
            assertEquals(ClusterSyncBus.SyncAction.PLAYER_EVACUATED, receivedB.get(1).action());
            assertEquals(plr1, receivedB.get(1).targetPlayerId());

            // Subsequent poll without new writes returns 0
            assertEquals(0, nodeB.pollOnce().join());

            // Retention pruning deletes rows older than future cutoff
            int pruned = nodeA.pruneBeforeEpochMs(System.currentTimeMillis() + 60_000L).join();
            assertEquals(2, pruned);
        }
    }
}
