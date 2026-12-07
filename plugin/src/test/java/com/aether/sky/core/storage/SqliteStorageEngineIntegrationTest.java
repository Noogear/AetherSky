package com.aether.sky.core.storage;

import com.aether.database.DatabaseConfig;

import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class SqliteStorageEngineIntegrationTest {

    @Test
    void sqliteHydratesAndPersistsIslandsTemplatesRolesMetaAndWriteBehind(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "aethersky_test" + ".db", "127.0.0.1", 3306, "aethersky_test", "root", "", "aethersky_"
        , false, true, 1, 1200L);

        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID bannedId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        IslandMetaKey<Integer> phaseKey = IslandMetaKey.ofInt(new NamespacedKey("oneblock", "phase"));

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine engine = new HikariStorageEngine(dbCfg, tempDir, io)) {
            engine.persistRegistryEntries(registry.snapshotEntries()).join();

            PermissionTemplateImpl tpl = new PermissionTemplateImpl(
                    templateId, "vip_builder", "VIP Builder",
                    TemplateScope.ROLE, TemplateSource.PLAYER_CUSTOM, ownerId,
                    Map.of(BuiltInPermissions.BLOCK_BREAK.key(), TriState.ALLOW),
                    registry
            );
            engine.upsertTemplate(tpl).join();

            IslandImpl island = new IslandImpl(
                    islandId, "classic", Instant.now(), IslandStatus.ACTIVE,
                    5L, "skyblock_world", -1, 1, -256, 100, 768, 32, 8, 24, ownerId, registry
            );
            island.setMetaChangeHook(engine::queueMetaChange);
            island.geometry().putHome("default", new IslandPoint("skyblock_world", -511.5, 101.0, 512.5, 90.0f, 0.0f));
            island.membership().putRole(new IslandRole(roleId, "vip", 50, templateId));
            island.membership().putMember(new IslandMember(memberId, roleId, Instant.now()));
            island.membership().addBan(bannedId);
            island.dirtyChunks().markDirty("skyblock_world", -32, 32);
            island.meta().set(phaseKey, 7);

            engine.insertIsland(island, 6L, false).join();
            engine.upsertMember(islandId, island.membership().member(memberId).orElseThrow(), TriStateBitSet.EMPTY).join();
            engine.addBan(islandId, bannedId).join();

            // Queue write-behind dirty chunks and meta
            engine.queueDirtyChunksWrite(island);
            engine.queueFlagWrite(island);
            engine.flushAllSync();
        }

        // Re-open fresh storage engine and verify full hydration
        PermissionRegistryImpl freshRegistry = new PermissionRegistryImpl();
        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine reopened = new HikariStorageEngine(dbCfg, tempDir, io)) {
            HikariStorageEngine.HydratedData data = reopened.hydrateAll(freshRegistry);

            assertEquals(6L, data.gridNextIndices().get("classic"));
            assertEquals(1, data.templates().size());
            assertEquals("vip_builder", data.templates().getFirst().key());
            assertEquals(1, data.islands().size());

            IslandImpl loaded = data.islands().getFirst();
            assertEquals(islandId, loaded.id());
            assertEquals(ownerId, loaded.owner());
            assertEquals(-511.5, loaded.geometry().home("default").orElseThrow().x());
            assertTrue(loaded.membership().isBanned(bannedId));
            assertTrue(loaded.membership().role(roleId).isPresent());
            assertEquals(templateId, loaded.membership().role(roleId).orElseThrow().linkedTemplateId());
            assertTrue(loaded.dirtyChunks().isDirty("skyblock_world", -32, 32));
            assertEquals(7, loaded.meta().get(phaseKey).orElseThrow());

            // Verify v2 pending_player_actions record + single-consume semantics
            UUID offlineMember = UUID.randomUUID();
            reopened.recordPendingPlayerAction(offlineMember, "EVACUATE", islandId).join();
            HikariStorageEngine.PendingPlayerAction consumed = reopened.consumePendingPlayerAction(offlineMember).join();
            assertNotNull(consumed);
            assertEquals("EVACUATE", consumed.action());
            assertEquals(islandId, consumed.islandId());
            assertNull(reopened.consumePendingPlayerAction(offlineMember).join());

            // Verify v3 system_meta & pending_player_clears merge + single-consume semantics
            reopened.setSystemMeta("spacing_chunks:classic", "512").join();
            assertEquals("512", reopened.getSystemMeta("spacing_chunks:classic").join().orElseThrow());
            reopened.setSystemMeta("temp_key", "val").join();
            reopened.setSystemMeta("temp_key", null).join();
            assertTrue(reopened.getSystemMeta("temp_key").join().isEmpty());

            UUID offlineCleared = UUID.randomUUID();
            reopened.recordPendingPlayerClear(offlineCleared,
                    new CoreConfig.ClearPolicy(true, false, false, false, false, false)).join();
            reopened.recordPendingPlayerClear(offlineCleared,
                    new CoreConfig.ClearPolicy(false, true, true, true, true, true)).join();
            HikariStorageEngine.PendingPlayerClear clear = reopened.consumePendingPlayerClear(offlineCleared).join();
            assertNotNull(clear);
            assertTrue(clear.clearInventory());
            assertTrue(clear.clearEnderChest());
            assertTrue(clear.clearExperience());
            assertTrue(clear.clearEffects());
            assertTrue(clear.resetHealth());
            assertTrue(clear.resetHunger());
            assertNull(reopened.consumePendingPlayerClear(offlineCleared).join());

            // Verify size and max_size_chunks persistence via updateSizes
            reopened.updateSizes(islandId, 12, 20).join();
            HikariStorageEngine.HydratedData afterSizes = reopened.hydrateAll(freshRegistry);
            IslandImpl sizedIsland = afterSizes.islands().getFirst();
            assertEquals(12, sizedIsland.geometry().sizeChunks());
            assertEquals(20, sizedIsland.geometry().maxSizeChunks());

            // Verify deletion recycles spiral slot cleanly
            loaded.dirtyChunks().markBiomeDirty("skyblock_world");
            var pending = new com.aether.sky.core.grid.PendingSlotClear(
                    loaded.dirtyChunks().serialize(), loaded.dirtyChunks().snapshotDirtyBiomeWorlds());
            reopened.deleteIslandCompletely(loaded, pending).join();
            HikariStorageEngine.HydratedData afterDelete = reopened.hydrateAll(freshRegistry);
            assertTrue(afterDelete.islands().isEmpty());
            var recycled = afterDelete.recycledSlots().get("classic").getFirst();
            assertEquals(5L, recycled.spiralIndex());
            assertEquals(pending, recycled.pendingClear());
            assertTrue(recycled.recycledAtMillis() > 0);
            reopened.clearPendingSlotData("classic", 5L).join();
            assertTrue(reopened.loadSlotAllocationStateSync("classic").recycled().getFirst().pendingClear().isClean());
        }
    }
}
