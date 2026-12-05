package com.aether.sky.addon.biomes;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

/**
 * Structured outcome returned by {@link BiomeService}.
 */
public record BiomeChangeResult(
        Status status,
        @Nullable NamespacedKey biomeKey,
        @Nullable BiomeScope scope,
        @Nullable String backendId,
        int chunksUpdated,
        long elapsedMillis,
        @Nullable String detail
) {
    public enum Status {
        SUCCESS,
        NO_PERMISSION,
        UNKNOWN_BIOME,
        BIOME_NOT_ALLOWED,
        DIMENSION_MISMATCH,
        OUT_OF_BOUNDS,
        INVALID_RADIUS,
        COOLDOWN,
        IN_PROGRESS,
        INSUFFICIENT_FUNDS,
        ECONOMY_UNAVAILABLE,
        BANK_NO_PERMISSION,
        WORLD_UNAVAILABLE,
        CANCELLED,
        ERROR
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    public static BiomeChangeResult ok(NamespacedKey biomeKey, BiomeScope scope, String backendId, int chunksUpdated, long elapsedMillis) {
        return new BiomeChangeResult(Status.SUCCESS, biomeKey, scope, backendId, chunksUpdated, elapsedMillis, null);
    }

    public static BiomeChangeResult fail(Status status, @Nullable String detail) {
        return new BiomeChangeResult(status, null, null, null, 0, 0L, detail);
    }

    public static BiomeChangeResult fail(Status status, @Nullable NamespacedKey biomeKey, @Nullable BiomeScope scope, @Nullable String detail) {
        return new BiomeChangeResult(status, biomeKey, scope, null, 0, 0L, detail);
    }
}
