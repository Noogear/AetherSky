package com.aether.sky.api.island;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Named teleport warp owned by an island.
 */
public record IslandWarp(
        UUID islandId,
        String name,
        IslandPoint location,
        boolean isPublic,
        Instant createdAt
) {
    public IslandWarp {
        Objects.requireNonNull(islandId, "islandId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(location, "location");
        createdAt = createdAt != null ? createdAt : Instant.now();
    }
}
