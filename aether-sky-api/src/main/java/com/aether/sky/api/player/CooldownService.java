package com.aether.sky.api.player;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Persistent, cluster-friendly player cooldown service (e.g. island creation, reset, biome change).
 */
public interface CooldownService {

    CooldownService NOOP = new CooldownService() {
        @Override
        public long remainingSeconds(UUID playerId, String key) {
            return 0L;
        }

        @Override
        public CompletableFuture<Void> setCooldown(UUID playerId, String key, Duration duration) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> clearCooldown(UUID playerId, String key) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> clearAll(UUID playerId) {
            return CompletableFuture.completedFuture(null);
        }
    };

    long remainingSeconds(UUID playerId, String key);

    default boolean isOnCooldown(UUID playerId, String key) {
        return remainingSeconds(playerId, key) > 0L;
    }

    CompletableFuture<Void> setCooldown(UUID playerId, String key, Duration duration);

    CompletableFuture<Void> clearCooldown(UUID playerId, String key);

    CompletableFuture<Void> clearAll(UUID playerId);
}
