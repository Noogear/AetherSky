package com.aether.sky.core.storage;

import com.aether.database.DatabaseConfig;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseBackupServiceTest {

    @Test
    void exportAndImportSnapshotRoundTripsIntoFreshDatabase(@TempDir Path tempDir) throws Exception {
        Path db1Dir = tempDir.resolve("db1");
        Path db2Dir = tempDir.resolve("db2");
        Files.createDirectories(db1Dir);
        Files.createDirectories(db2Dir);

        DatabaseConfig dbCfg = new DatabaseConfig(
                "SQLITE", "data/backup.db", "127.0.0.1", 3306, "backup", "root", "", "aethersky_",
                false, true, 1, 1200L);
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID helperId = UUID.randomUUID();

        Path snapshotFile;
        var dirty = new IslandImpl.DirtyChunksImpl();
        dirty.markDirty("sky", 62, 28);
        dirty.markBiomeDirty("sky");
        var pending = new com.aether.sky.core.grid.PendingSlotClear(dirty.serialize(), dirty.snapshotDirtyBiomeWorlds());
        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine source = new HikariStorageEngine(dbCfg, db1Dir, io)) {
            source.persistRegistryEntries(reg.snapshotEntries()).join();
            IslandImpl island = new IslandImpl(
                    islandId, "classic", Instant.now(), IslandStatus.ACTIVE,
                    0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, ownerId, reg);
            island.geometry().putHome("default", IslandPoint.of("sky", 0.5, 101.0, 0.5));
            source.insertIsland(island, 1L, false).join();
            IslandImpl deleted = new IslandImpl(UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                    1L, "sky", 1, 0, 768, 100, 256, 32, 8, 24, UUID.randomUUID(), reg);
            source.insertIsland(deleted, 2L, false).join();
            source.deleteIslandCompletely(deleted, pending).join();
            source.updateIslandIdentityMeta(islandId, "BackupIsle", "Desc", Instant.now(), null).join();
            source.upsertCoop(islandId, new IslandCoop(
                    helperId, ownerId, null, Instant.now(), Instant.now().plusSeconds(3600),
                    true, false, false)).join();
            source.upsertPlayerProfile(new PlayerProfile(ownerId, "BackupOwner", "en_US", Instant.now())).join();
            PlayerDataServiceImpl pds = new PlayerDataServiceImpl(source);
            pds.meta(ownerId).set(PlayerMetaKeys.BORDER_ENABLED, true);
            pds.meta(ownerId).set(PlayerMetaKeys.BORDER_COLOR, BorderColor.GREEN);
            source.flushAllSync();

            DatabaseBackupService exporter = new DatabaseBackupService(source, db1Dir);
            snapshotFile = exporter.exportSnapshot("test-snap.json").join();
            assertTrue(Files.exists(snapshotFile));
        }

        Files.createDirectories(db2Dir.resolve("data/backups"));
        Files.copy(snapshotFile, db2Dir.resolve("data/backups").resolve("test-snap.json"));

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine target = new HikariStorageEngine(dbCfg, db2Dir, io)) {
            target.persistRegistryEntries(reg.snapshotEntries()).join();
            DatabaseBackupService importer = new DatabaseBackupService(target, db2Dir);
            int importedCount = importer.importSnapshot("test-snap.json").join();
            assertEquals(1, importedCount);

            HikariStorageEngine.HydratedData hydrated = target.hydrateAll(new PermissionRegistryImpl());
            assertEquals(1, hydrated.islands().size());
            assertEquals(2L, hydrated.gridNextIndices().get("classic"));
            assertEquals(pending, hydrated.recycledSlots().get("classic").getFirst().pendingClear());
            IslandImpl restored = hydrated.islands().getFirst();
            assertEquals(islandId, restored.id());
            assertEquals("BackupIsle", restored.identity().name());
            assertEquals(1, restored.membership().coops().size());
            assertTrue(restored.membership().isActiveCoop(helperId));
            assertEquals(1, hydrated.players().size());
            assertEquals("BackupOwner", hydrated.players().getFirst().lastName());

            PlayerDataServiceImpl pds2 = new PlayerDataServiceImpl(target);
            pds2.loadHydrated(hydrated.players());
            assertEquals(Optional.of(true), pds2.meta(ownerId).get(PlayerMetaKeys.BORDER_ENABLED));
            assertEquals(Optional.of(BorderColor.GREEN), pds2.meta(ownerId).get(PlayerMetaKeys.BORDER_COLOR));
        }
    }
}
