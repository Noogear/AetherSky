package com.aether.sky.addon.warps;

import com.aether.sky.api.island.IslandPoint;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable persisted warp record belonging to an island.
 */
public record WarpRecord(
        UUID islandId,
        String name,
        String worldName,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        boolean isPublic,
        Instant createdAt
) {

    public WarpRecord {
        Objects.requireNonNull(islandId, "islandId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(worldName, "worldName");
        createdAt = createdAt != null ? createdAt : Instant.now();
    }

    public IslandPoint toIslandPoint() {
        return new IslandPoint(worldName, x, y, z, yaw, pitch);
    }

    public WarpRecord withPublic(boolean nextPublic) {
        return new WarpRecord(islandId, name, worldName, x, y, z, yaw, pitch, nextPublic, createdAt);
    }
}
