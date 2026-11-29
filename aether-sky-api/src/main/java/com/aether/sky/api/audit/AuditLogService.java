package com.aether.sky.api.audit;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Persistent island audit log service tracking lifecycle, membership, and configuration changes.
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

    CompletableFuture<List<AuditEntry>> listRecent(UUID islandId, int limit);

    CompletableFuture<Integer> purgeOlderThan(long cutoffMillis);
}
