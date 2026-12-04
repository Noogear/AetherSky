package com.aether.sky.api.island;

import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island homes, protection radii, lazy extra dimensions,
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

    CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId, boolean adminBypass);

    default CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId) {
        return setProtectionRadius(island, newRadius, actorId, false);
    }

    default CompletableFuture<Void> setProtectionRadius(Island island, int newRadius) {
        return setProtectionRadius(island, newRadius, null, false);
    }

    CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius);

    RadiusBounds radiusBounds(Island island);

    CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment);

    CompletableFuture<Void> setName(Island island, @Nullable String name);

    CompletableFuture<Void> setDescription(Island island, @Nullable String description);

    void touchActivity(Island island);
}
