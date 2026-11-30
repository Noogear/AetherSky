package com.aether.sky.core.storage;

import com.aether.config.common.DatabaseConfigSection;

import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

        DatabaseConfigSection dbCfg = new DatabaseConfigSection("SQLITE", "data/" + "backup" + ".db", "127.0.0.1", 3306, "backup", "root", "", "aethersky_"
        , false, true, 1, 1200L);
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        Path snapshotFile;
        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine source = new HikariStorageEngine(dbCfg, db1Dir, io)) {
            source.persistRegistryEntries(reg.snapshotEntries()).join();
            IslandImpl island = new IslandImpl(
                    islandId, "classic", Instant.now(), IslandStatus.ACTIVE,
                    0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, ownerId, reg);
            island.geometry().putHome("default", IslandPoint.of("sky", 0.5, 101.0, 0.5));
            source.insertIsland(island, 1L, false).join();
            source.updateIslandIdentityMeta(islandId, "BackupIsle", "Desc", Instant.now(), null).join();
            source.upsertWarp(new IslandWarp(islandId, "farm", IslandPoint.of("sky", 3.0, 100.0, 3.0), true, Instant.now())).join();
            source.upsertPlayerProfile(new PlayerProfile(
                    ownerId, "BackupOwner", BorderColor.GREEN, true, true, UiPreference.AUTO, "en_US", 1, Instant.now())).join();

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
            IslandImpl restored = hydrated.islands().getFirst();
            assertEquals(islandId, restored.id());
            assertEquals("BackupIsle", restored.identity().name());
            assertEquals(1, restored.warpsSnapshot().size());
            assertEquals(1, hydrated.players().size());
            assertEquals("BackupOwner", hydrated.players().getFirst().lastName());
        }
    }
}
