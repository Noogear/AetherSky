package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record IslandMember(
        UUID playerId,
        @Nullable UUID roleId,
        Instant joinedAt
) {
    public IslandMember {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(joinedAt, "joinedAt");
    }
}
