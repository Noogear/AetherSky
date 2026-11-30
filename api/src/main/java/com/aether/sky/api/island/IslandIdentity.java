package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * Core identity metadata of an island.
 */
public interface IslandIdentity {

    UUID id();

    String gameModeId();

    Instant createdAt();

    IslandStatus status();

    default @Nullable String name() {
        return null;
    }

    default @Nullable String description() {
        return null;
    }

    default Instant lastActiveAt() {
        return createdAt();
    }

    default @Nullable Instant deletedAt() {
        return null;
    }
}
