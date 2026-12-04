package com.aether.sky.api.audit;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit record for an island administrative, membership, or addon-defined custom event.
 */
public record AuditEntry(
        long id,
        UUID islandId,
        AuditAction action,
        NamespacedKey actionKey,
        @Nullable UUID actorId,
        @Nullable UUID targetId,
        String detail,
        long createdAt
) {
    public AuditEntry {
        Objects.requireNonNull(islandId, "islandId");
        action = action != null ? action : AuditAction.CUSTOM;
        actionKey = actionKey != null ? actionKey : action.toNamespacedKey();
        detail = detail != null ? detail : "";
    }

    public AuditEntry(
            long id,
            UUID islandId,
            AuditAction action,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail,
            long createdAt
    ) {
        this(id, islandId, action, action != null ? action.toNamespacedKey() : AuditAction.CUSTOM.toNamespacedKey(),
                actorId, targetId, detail, createdAt);
    }
}
