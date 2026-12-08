package com.aether.sky.core.grid;

import com.aether.runtime.spatial.BlockPos;

/**
 * Zero-allocation arithmetic helpers for deterministic 2D island grids, packed {@code long} keys,
 * and O(1) outward square spiral coordinate calculation.
 */
public final class GridMath {

    private GridMath() {
    }

    public static final int CHUNK_SHIFT = 4;
    public static final int CHUNK_SIZE = 1 << CHUNK_SHIFT;
    public static final int REGION_CHUNK_SHIFT = 5;
    public static final int REGION_CHUNKS = 1 << REGION_CHUNK_SHIFT;

    public static int chunkToGridCoord(int chunkCoord, int spacingChunks) {
        if (spacingChunks <= 0) {
            throw new IllegalArgumentException("spacingChunks must be positive: " + spacingChunks);
        }
        return Math.floorDiv(chunkCoord, spacingChunks);
    }

    public static int spacingShift(int spacingChunks) {
        return spacingChunks > 0 && Integer.bitCount(spacingChunks) == 1
                ? Integer.numberOfTrailingZeros(spacingChunks) : -1;
    }

    public static int gridToSlotMinChunk(int gridCoord, int spacingChunks) {
        return Math.multiplyExact(gridCoord, spacingChunks);
    }

    public static int gridToAnchorChunk(int gridCoord, int spacingChunks) {
        return Math.addExact(gridToSlotMinChunk(gridCoord, spacingChunks), spacingChunks >>> 1);
    }

    public static int gridToCenterBlock(int gridCoord, int spacingChunks) {
        int min = gridToSlotMinChunk(gridCoord, spacingChunks);
        Math.multiplyExact(min, CHUNK_SIZE);
        Math.multiplyExact(Math.addExact(min, spacingChunks - 1), CHUNK_SIZE);
        return gridToAnchorChunk(gridCoord, spacingChunks) << CHUNK_SHIFT;
    }

    public static void validateIslandGeometry(
            int gridX, int gridZ, int centerX, int centerZ, int spacingChunks, int sizeChunks, int maxSizeChunks
    ) {
        if (spacingChunks < 1 || spacingChunks > (Integer.MAX_VALUE >> CHUNK_SHIFT)
                || sizeChunks < 1 || sizeChunks > maxSizeChunks || maxSizeChunks > spacingChunks
                || centerX != gridToCenterBlock(gridX, spacingChunks)
                || centerZ != gridToCenterBlock(gridZ, spacingChunks)) {
            throw new IllegalArgumentException("Invalid chunk-aligned island geometry");
        }
    }

    /** Persisted island dirty-chunk/grid wire format: {@code (x << 32) | (z & 0xFFFFFFFFL)}. Kept independent of Paper ChunkKey. */
    public static long pack(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }

    public static int unpackX(long packed) {
        return (int) (packed >> 32);
    }

    public static int unpackZ(long packed) {
        return (int) packed;
    }

    /**
     * Maps a 0-based spiral index to unique grid coordinates {@code (x, z)} packed as a {@code long}.
     * 0 -> (0,0), 1..8 -> ring 1, 9..24 -> ring 2, etc.
     */
    public static long spiralIndexToGrid(long index) {
        if (index < 0) {
            throw new IllegalArgumentException("spiral index must be >= 0: " + index);
        }
        if (index == 0) {
            return pack(0, 0);
        }
        long k = (long) Math.ceil((Math.sqrt(index + 1.0) - 1.0) / 2.0);
        while ((2 * k + 1) * (2 * k + 1) <= index) {
            k++;
        }
        while (k > 0 && (2 * k - 1) * (2 * k - 1) > index) {
            k--;
        }
        long ringStart = (2 * k - 1) * (2 * k - 1);
        long side = 2 * k;
        long offset = index - ringStart;
        int leg = (int) (offset / side);
        long pos = offset % side;

        long gx;
        long gz;
        switch (leg) {
            case 0 -> {
                gx = k;
                gz = -k + 1 + pos;
            }
            case 1 -> {
                gx = k - 1 - pos;
                gz = k;
            }
            case 2 -> {
                gx = -k;
                gz = k - 1 - pos;
            }
            default -> {
                gx = -k + 1 + pos;
                gz = -k;
            }
        }
        return pack((int) gx, (int) gz);
    }
}
