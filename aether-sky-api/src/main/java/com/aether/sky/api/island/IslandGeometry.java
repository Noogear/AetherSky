package com.aether.sky.api.island;

import java.util.Map;
import java.util.Optional;

/**
 * Grid coordinates, protection bounds, and named homes of an island.
 */
public interface IslandGeometry {

    String primaryWorld();

    int gridX();

    int gridZ();

    int centerX();

    int centerY();

    int centerZ();

    int spacing();

    int protectionRadius();

    int maxRadius();

    Map<String, IslandPoint> homes();

    Optional<IslandPoint> home(String name);

    default boolean contains(int blockX, int blockZ) {
        int r = protectionRadius();
        return Math.abs(blockX - centerX()) <= r && Math.abs(blockZ - centerZ()) <= r;
    }

    default int minBlockX() {
        return centerX() - protectionRadius();
    }

    default int maxBlockX() {
        return centerX() + protectionRadius();
    }

    default int minBlockZ() {
        return centerZ() - protectionRadius();
    }

    default int maxBlockZ() {
        return centerZ() + protectionRadius();
    }
}
