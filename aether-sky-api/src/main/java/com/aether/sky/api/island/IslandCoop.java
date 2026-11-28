package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * Temporary cooperative assistant grant bound to an island with optional countdown expiry
 * and offline auto-revocation semantics.
 */
public record IslandCoop(
        UUID playerId,
        UUID grantedBy,
        @Nullable UUID templateId,
        Instant grantedAt,
        @Nullable Instant expiresAt,
        boolean revokeOnOwnerOffline,
        boolean revokeOnAllMembersOffline,
        boolean revokeOnCoopOffline
) {

    public IslandCoop(
            UUID playerId,
            UUID grantedBy,
            @Nullable UUID templateId,
            Instant grantedAt,
            @Nullable Instant expiresAt,
            boolean revokeOnOwnerOffline,
            boolean revokeOnCoopOffline
    ) {
        this(playerId, grantedBy, templateId, grantedAt, expiresAt, revokeOnOwnerOffline, false, revokeOnCoopOffline);
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }
}
