package com.aether.sky.api.island;

import java.util.List;
import java.util.Set;

/**
 * Tracks non-empty chunks modified within an island per world so resets and scans skip empty void chunks.
 */
public interface IslandDirtyChunks {

    /** Keeps this slot unavailable for recycling until the world mutation has finished. */
    @FunctionalInterface
    interface Mutation extends AutoCloseable {
        @Override
        void close();
    }

    Mutation beginMutation();

    boolean isDirty(String worldName, int chunkX, int chunkZ);

    void markDirty(String worldName, int chunkX, int chunkZ);

    void markBiomeDirty(String worldName);
    boolean isBiomeDirty(String worldName);
    Set<String> snapshotDirtyBiomeWorlds();
    Set<String> dirtyWorldNames();

    void clearWorld(String worldName);

    void clearAll();

    /**
     * Returns packed chunk keys {@code (chunkX << 32) | (chunkZ & 0xFFFFFFFFL)} for the given world.
     */
    List<Long> snapshotDirtyChunks(String worldName);
}
