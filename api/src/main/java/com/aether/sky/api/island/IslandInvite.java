package com.aether.sky.api.island;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pending team invitation sent to a player for a specific island and game mode.
 */
public record IslandInvite(
        UUID islandId,
        String gameModeId,
        UUID inviterId,
        UUID targetId,
        Instant createdAt,
        Instant expiresAt
) {
    public IslandInvite {
        Objects.requireNonNull(islandId, "islandId");
        Objects.requireNonNull(gameModeId, "gameModeId");
        Objects.requireNonNull(inviterId, "inviterId");
        Objects.requireNonNull(targetId, "targetId");
        createdAt = createdAt != null ? createdAt : Instant.now();
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
