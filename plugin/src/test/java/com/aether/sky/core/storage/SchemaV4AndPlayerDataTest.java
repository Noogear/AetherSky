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
import com.aether.sky.core.player.PlayerDataServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SchemaV4AndPlayerDataTest {

    @Test
    void schemaV4PersistsProfilesWarpsSoftDeleteMetaAndCrossServerTp(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        DatabaseConfigSection dbCfg = new DatabaseConfigSection("SQLITE", "data/" + "test" + ".db", "127.0.0.1", 3306, "test", "root", "", "aethersky_"
        , false, true, 1, 1200L);

        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant deletedAt = Instant.now();

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine engine = new HikariStorageEngine(dbCfg, tempDir, io)) {
            engine.persistRegistryEntries(reg.snapshotEntries()).join();

            PlayerDataServiceImpl pds = new PlayerDataServiceImpl(engine,
                    () -> new CoreConfig.ProtectionSection(false, -64, false, false, false, 1500, BorderColor.BLUE, false));
            PlayerProfile prof = new PlayerProfile(
                    ownerId, "AlexSky", BorderColor.GREEN, true, true, UiPreference.DIALOG, "zh_CN", 2, Instant.now());
            engine.upsertPlayerProfile(prof).join();
            pds.loadHydrated(List.of(prof));

            pds.updateBorder(ownerId, BorderColor.RED, true).join();
            pds.incrementResetCount(ownerId).join();
            assertEquals("AlexSky", pds.resolveName(ownerId));
            assertEquals(ownerId, pds.resolveUuid("alexsky").orElse(null));
            assertEquals(3, pds.getOrDefault(ownerId).resetCount());
            assertEquals(BorderColor.RED, pds.getOrDefault(ownerId).effectiveBorderColor());

            IslandImpl island = new IslandImpl(
                    islandId, "classic", Instant.now(), IslandStatus.SOFT_DELETED,
                    1L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, ownerId, reg);
            engine.insertIsland(island, 2L, false).join();
            engine.updateIslandIdentityMeta(islandId, "Sky Haven", "A peaceful island", Instant.now(), deletedAt).join();

            IslandWarp warp = new IslandWarp(islandId, "shop", IslandPoint.of("sky", 10.5, 101.0, -5.5), true, Instant.now());
            engine.upsertWarp(warp).join();

            IslandPoint xTp = new IslandPoint("sky", 5.5, 102.0, 5.5, 90f, 15f);
            engine.saveCrossServerTeleport(ownerId, xTp).join();

            engine.flushAllSync();

            try (HikariStorageEngine reopened = new HikariStorageEngine(dbCfg, tempDir, io)) {
                HikariStorageEngine.HydratedData hydrated = reopened.hydrateAll(new PermissionRegistryImpl());
                assertTrue(hydrated.islands().isEmpty());
                assertEquals(1, hydrated.softDeletedIslands().size());

                IslandImpl loaded = hydrated.softDeletedIslands().getFirst();
                assertEquals("Sky Haven", loaded.identity().name());
                assertEquals("A peaceful island", loaded.identity().description());
                assertNotNull(loaded.identity().deletedAt());
                assertEquals(1, loaded.warpsSnapshot().size());
                assertEquals("shop", loaded.warp("SHOP").orElseThrow().name());

                assertEquals(1, hydrated.players().size());
                PlayerProfile loadedProf = hydrated.players().getFirst();
                assertEquals(BorderColor.RED, loadedProf.borderColor());
                assertTrue(loadedProf.flyEnabled());
                assertEquals(UiPreference.DIALOG, loadedProf.uiPreference());
                assertEquals("zh_CN", loadedProf.preferredLocale());
                assertEquals(3, loadedProf.resetCount());

                IslandPoint consumed = reopened.consumeCrossServerTeleport(ownerId).join();
                assertNotNull(consumed);
                assertEquals("sky", consumed.worldName());
                assertEquals(5.5, consumed.x(), 0.001);
                assertNull(reopened.consumeCrossServerTeleport(ownerId).join());

                reopened.deleteWarp(islandId, "shop").join();
                IslandImpl single = reopened.loadSingleIslandSync(islandId, new PermissionRegistryImpl());
                assertNotNull(single);
                assertTrue(single.warpsSnapshot().isEmpty());
            }
        }
    }
}
