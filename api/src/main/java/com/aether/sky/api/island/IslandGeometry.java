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

    int spacingChunks();

    int sizeChunks();

    int maxSizeChunks();

    Map<String, IslandPoint> homes();

    Optional<IslandPoint> home(String name);

    default int anchorChunkX() { return centerX() >> 4; }

    default int anchorChunkZ() { return centerZ() >> 4; }

    default int minChunkX() { return anchorChunkX() - (sizeChunks() >>> 1); }

    default int maxChunkX() { return anchorChunkX() + ((sizeChunks() - 1) >>> 1); }

    default int minChunkZ() { return anchorChunkZ() - (sizeChunks() >>> 1); }

    default int maxChunkZ() { return anchorChunkZ() + ((sizeChunks() - 1) >>> 1); }

    default boolean containsChunk(int chunkX, int chunkZ) {
        int size = sizeChunks();
        return Integer.compareUnsigned(chunkX - (anchorChunkX() - (size >>> 1)), size) < 0
                && Integer.compareUnsigned(chunkZ - (anchorChunkZ() - (size >>> 1)), size) < 0;
    }

    default boolean contains(int blockX, int blockZ) { return containsChunk(blockX >> 4, blockZ >> 4); }

    default int minBlockX() { return minChunkX() << 4; }

    default int maxBlockX() { return (maxChunkX() << 4) | 15; }

    default int minBlockZ() { return minChunkZ() << 4; }

    default int maxBlockZ() { return (maxChunkZ() << 4) | 15; }

    default int sizeBlocks() { return sizeChunks() << 4; }

    default int maxSizeBlocks() { return maxSizeChunks() << 4; }

    default double borderCenterX() { return centerX() + ((sizeChunks() & 1) << 3); }

    default double borderCenterZ() { return centerZ() + ((sizeChunks() & 1) << 3); }
}
