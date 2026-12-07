package com.aether.sky.api.island;

import com.aether.sky.api.addon.GameModeAddon;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Structured request for {@link IslandLifecycleService#createIsland(IslandCreateRequest)}.
 */
public record IslandCreateRequest(
        UUID ownerId,
        GameModeAddon gameMode,
        @Nullable String blueprintKey,
        @Nullable Path schematicPath,
        @Nullable Integer centerYOverride,
        @Nullable Integer initialSizeChunksOverride,
        @Nullable Integer maxSizeChunksOverride,
        boolean adminBypass,
        Map<String, Object> attributes
) {
    public IslandCreateRequest {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(gameMode, "gameMode");
        attributes = attributes == null || attributes.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public static IslandCreateRequest of(UUID ownerId, GameModeAddon gameMode) {
        return new IslandCreateRequest(ownerId, gameMode, null, null, null, null, null, false, Map.of());
    }

    public static IslandCreateRequest of(UUID ownerId, GameModeAddon gameMode, @Nullable String blueprintKey) {
        return new IslandCreateRequest(ownerId, gameMode, blueprintKey, null, null, null, null, false, Map.of());
    }

    public static IslandCreateRequest admin(UUID ownerId, GameModeAddon gameMode, @Nullable String blueprintKey) {
        return new IslandCreateRequest(ownerId, gameMode, blueprintKey, null, null, null, null, true, Map.of());
    }
}
