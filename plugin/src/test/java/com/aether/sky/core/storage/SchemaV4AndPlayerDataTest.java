package com.aether.sky.core.storage;

import com.aether.database.DatabaseConfig;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.player.PlayerMetaKey;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SchemaV4AndPlayerDataTest {

    private enum SampleMode { AUTO, CHEST }
    private static final PlayerMetaKey<SampleMode> SAMPLE_MODE_KEY = new PlayerMetaKey<>(
            new NamespacedKey("test_addon", "sample_mode"),
            SampleMode.class,
            Enum::name,
            SampleMode::valueOf
    );

    @Test
    void cleanSlateV1PersistsSlimProfilesPlayerMetaCoopsSoftDeleteAndCrossServerTp(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        DatabaseConfig dbCfg = new DatabaseConfig(
                "SQLITE", "data/test.db", "127.0.0.1", 3306, "test", "root", "", "aethersky_",
                false, true, 1, 1200L);

        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID helperId = UUID.randomUUID();
        Instant deletedAt = Instant.now();

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine engine = new HikariStorageEngine(dbCfg, tempDir, io)) {
            engine.persistRegistryEntries(reg.snapshotEntries()).join();

            PlayerDataServiceImpl pds = new PlayerDataServiceImpl(engine);
            PlayerProfile prof = new PlayerProfile(ownerId, "AlexSky", "zh_CN", Instant.now());
            engine.upsertPlayerProfile(prof).join();
            pds.loadHydrated(List.of(prof));

            pds.meta(ownerId).set(PlayerMetaKeys.BORDER_COLOR, BorderColor.RED);
            pds.meta(ownerId).set(PlayerMetaKeys.BORDER_ENABLED, true);
            pds.meta(ownerId).set(SAMPLE_MODE_KEY, SampleMode.CHEST);

            assertEquals("AlexSky", pds.resolveName(ownerId));
            assertEquals(ownerId, pds.resolveUuid("alexsky").orElse(null));
            assertEquals(BorderColor.RED, pds.meta(ownerId).getOrDefault(PlayerMetaKeys.BORDER_COLOR, BorderColor.BLUE));

            IslandImpl island = new IslandImpl(
                    islandId, "classic", Instant.now(), IslandStatus.SOFT_DELETED,
                    1L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, ownerId, reg);
            engine.insertIsland(island, 2L, false).join();
            engine.updateIslandIdentityMeta(islandId, "Sky Haven", "A peaceful island", Instant.now(), deletedAt).join();

            IslandCoop coop = new IslandCoop(
                    helperId, ownerId, null, Instant.now(), Instant.now().plusSeconds(1800),
                    true, false, false);
            engine.upsertCoop(islandId, coop).join();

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
                assertEquals(1, loaded.membership().coops().size());
                assertTrue(loaded.membership().isActiveCoop(helperId));

                assertEquals(1, hydrated.players().size());
                PlayerProfile loadedProf = hydrated.players().getFirst();
                assertEquals("zh_CN", loadedProf.preferredLocale());

                PlayerDataServiceImpl reopenedPds = new PlayerDataServiceImpl(reopened);
                reopenedPds.loadHydrated(hydrated.players());
                assertEquals(BorderColor.RED, reopenedPds.meta(ownerId).getOrDefault(PlayerMetaKeys.BORDER_COLOR, BorderColor.BLUE));
                assertTrue(reopenedPds.meta(ownerId).getOrDefault(PlayerMetaKeys.BORDER_ENABLED, false));
                assertEquals(SampleMode.CHEST, reopenedPds.meta(ownerId).getOrDefault(SAMPLE_MODE_KEY, SampleMode.AUTO));

                IslandPoint consumed = reopened.consumeCrossServerTeleport(ownerId).join();
                assertNotNull(consumed);
                assertEquals("sky", consumed.worldName());
                assertEquals(5.5, consumed.x(), 0.001);
                assertNull(reopened.consumeCrossServerTeleport(ownerId).join());

                reopened.deleteCoop(islandId, helperId).join();
                IslandImpl single = reopened.loadSingleIslandSync(islandId, new PermissionRegistryImpl());
                assertNotNull(single);
                assertTrue(single.membership().coops().isEmpty());
            }
        }
    }
}
