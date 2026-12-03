package com.aether.sky.api.visual;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public interface VisualService {

    HologramService holograms();

    NpcService npcs();

    BorderService borders();

    default DisplayOverlayService overlays() {
        return DisplayOverlayService.NOOP;
    }

    default int maxHologramsPerIsland() {
        return 5;
    }

    default int maxNpcsPerIsland() {
        return 3;
    }

    default String hologramLineDelimiter() {
        return "|";
    }

    default String defaultNpcSkinMode() {
        return "OWNER";
    }

    default String addPersistedHologram(Island island, IslandPoint point, List<String> lines, int maxAllowed) {
        throw new UnsupportedOperationException("Persisted holograms are not available.");
    }

    default boolean removePersistedHologram(Island island, String idPrefix) {
        return false;
    }

    default void clearPersistedHolograms(Island island) {
    }

    default String spawnPersistedNpc(
            Island island,
            IslandPoint point,
            String displayName,
            @Nullable String skin,
            @Nullable String command,
            int maxAllowed
    ) {
        throw new UnsupportedOperationException("Persisted NPCs are not available.");
    }

    default boolean removePersistedNpc(Island island, String idPrefix) {
        return false;
    }

    default void clearPersistedNpcs(Island island) {
    }
}
