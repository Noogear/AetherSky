package com.aether.sky.api.island;

import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island homes, chunk-aligned borders, lazy extra dimensions,
 * identity labels, and activity timestamps.
 */
public interface IslandGeometryService {

    CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId, boolean adminBypass);

    default CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId) {
        return setHome(island, name, point, actorId, false);
    }

    default CompletableFuture<Void> setHome(Island island, String name, IslandPoint point) {
        return setHome(island, name, point, null, false);
    }

    CompletableFuture<Boolean> deleteHome(Island island, String name);

    CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName);

    CompletableFuture<Void> resetHomesToDefault(Island island);

    CompletableFuture<Void> setSizeChunks(Island island, int newSizeChunks, @Nullable UUID actorId, boolean adminBypass);

    default CompletableFuture<Void> setSizeChunks(Island island, int newSizeChunks, @Nullable UUID actorId) {
        return setSizeChunks(island, newSizeChunks, actorId, false);
    }

    default CompletableFuture<Void> setSizeChunks(Island island, int newSizeChunks) {
        return setSizeChunks(island, newSizeChunks, null, false);
    }

    CompletableFuture<Void> setMaxSizeChunks(Island island, int newMaxSizeChunks);

    SizeBounds sizeBounds(Island island);

    CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment);

    CompletableFuture<Void> setName(Island island, @Nullable String name);

    CompletableFuture<Void> setDescription(Island island, @Nullable String description);

    void touchActivity(Island island);
}
