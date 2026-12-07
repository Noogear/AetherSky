package com.aether.sky.core.island;

import com.aether.sky.api.sync.ClusterSyncBus;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Non-blocking distributed lock coordinator used by island lifecycle operations.
 */
public final class ClusterLockCoordinator {

    private ClusterLockCoordinator() {
    }

    public static CompletableFuture<Boolean> acquireWithRetry(
            ClusterSyncBus syncBus,
            String lockKey,
            Duration ttl,
            int maxAttempts,
            long retryDelayMs
    ) {
        return syncBus.tryAcquireLock(lockKey, ttl).thenCompose(acquired -> {
            if (Boolean.TRUE.equals(acquired) || maxAttempts <= 1) {
                return CompletableFuture.completedFuture(Boolean.TRUE.equals(acquired));
            }
            return CompletableFuture
                    .supplyAsync(() -> null, CompletableFuture.delayedExecutor(retryDelayMs, TimeUnit.MILLISECONDS))
                    .thenCompose(ignored -> acquireWithRetry(syncBus, lockKey, ttl, maxAttempts - 1, retryDelayMs));
        });
    }
}
