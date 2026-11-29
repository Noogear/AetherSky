package com.aether.sky.api.backup;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.world.PasteResult;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Per-island terrain snapshot backup and restore service backed by schematic capture/paste.
 */
public interface IslandSnapshotService {

    record SnapshotInfo(
            String name,
            UUID islandId,
            String worldName,
            long sizeBytes,
            long createdAt
    ) {
    }

    IslandSnapshotService NOOP = new IslandSnapshotService() {
        @Override
        public CompletableFuture<SnapshotInfo> createSnapshot(Island island, @Nullable String label, @Nullable UUID actorId) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException("IslandSnapshotService unavailable."));
        }

        @Override
        public CompletableFuture<PasteResult> restoreSnapshot(Island island, String snapshotName, @Nullable UUID actorId) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException("IslandSnapshotService unavailable."));
        }

        @Override
        public List<SnapshotInfo> listSnapshots(UUID islandId) {
            return List.of();
        }

        @Override
        public boolean deleteSnapshot(UUID islandId, String snapshotName) {
            return false;
        }
    };

    CompletableFuture<SnapshotInfo> createSnapshot(Island island, @Nullable String label, @Nullable UUID actorId);

    CompletableFuture<PasteResult> restoreSnapshot(Island island, String snapshotName, @Nullable UUID actorId);

    List<SnapshotInfo> listSnapshots(UUID islandId);

    boolean deleteSnapshot(UUID islandId, String snapshotName);
}
