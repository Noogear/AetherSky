package com.aether.sky.api.island;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Structured request for {@link IslandLifecycleService#resetIsland(IslandResetRequest)}.
 */
public record IslandResetRequest(
        Island island,
        @Nullable Player actor,
        @Nullable String blueprintKey,
        @Nullable Path schematicPath,
        boolean adminBypass,
        Map<String, Object> attributes
) {
    public IslandResetRequest {
        Objects.requireNonNull(island, "island");
        attributes = attributes == null || attributes.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public static IslandResetRequest of(Island island, @Nullable Player actor, @Nullable String blueprintKey) {
        return new IslandResetRequest(island, actor, blueprintKey, null, false, Map.of());
    }

    public static IslandResetRequest admin(Island island, @Nullable Player actor, @Nullable String blueprintKey) {
        return new IslandResetRequest(island, actor, blueprintKey, null, true, Map.of());
    }
}
