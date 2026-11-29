package com.aether.sky.api.audit;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Immutable audit record for an island administrative or membership event.
 */
public record AuditEntry(
        long id,
        UUID islandId,
        AuditAction action,
        @Nullable UUID actorId,
        @Nullable UUID targetId,
        String detail,
        long createdAt
) {
}
