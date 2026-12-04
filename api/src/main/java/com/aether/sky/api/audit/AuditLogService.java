package com.aether.sky.api.audit;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Persistent island audit log service tracking built-in and addon-defined {@link NamespacedKey} actions.
 */
public interface AuditLogService {

    AuditLogService NOOP = new AuditLogService() {
        @Override
        public CompletableFuture<Void> record(UUID islandId, AuditAction action, @Nullable UUID actorId, @Nullable UUID targetId, String detail) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<List<AuditEntry>> listRecent(UUID islandId, int limit) {
            return CompletableFuture.completedFuture(List.of());
        }

        @Override
        public CompletableFuture<Integer> purgeOlderThan(long cutoffMillis) {
            return CompletableFuture.completedFuture(0);
        }
    };

    CompletableFuture<Void> record(
            UUID islandId,
            AuditAction action,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail
    );

    /**
     * Records an open addon-defined audit action keyed by {@link NamespacedKey}
     * (e.g. {@code as_bank:deposit}, {@code as_level:recalc}).
     */
    default CompletableFuture<Void> recordCustom(
            UUID islandId,
            NamespacedKey actionKey,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail
    ) {
        AuditAction builtIn = AuditAction.tryParse(actionKey != null ? actionKey.asString() : null);
        return record(islandId, builtIn != null ? builtIn : AuditAction.CUSTOM, actorId, targetId, detail);
    }

    CompletableFuture<List<AuditEntry>> listRecent(UUID islandId, int limit);

    CompletableFuture<Integer> purgeOlderThan(long cutoffMillis);
}
