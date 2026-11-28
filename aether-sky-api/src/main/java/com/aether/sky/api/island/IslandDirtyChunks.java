package com.aether.sky.api.island;

import java.util.List;

/**
 * Tracks non-empty chunks modified within an island per world so resets and scans skip empty void chunks.
 */
public interface IslandDirtyChunks {

    boolean isDirty(String worldName, int chunkX, int chunkZ);

    void markDirty(String worldName, int chunkX, int chunkZ);

    void clearWorld(String worldName);

    void clearAll();

    /**
     * Returns packed chunk keys {@code (chunkX << 32) | (chunkZ & 0xFFFFFFFFL)} for the given world.
     */
    List<Long> snapshotDirtyChunks(String worldName);
}
