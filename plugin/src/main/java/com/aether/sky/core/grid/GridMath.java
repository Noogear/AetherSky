package com.aether.sky.core.grid;

import com.aether.runtime.spatial.BlockPos;

/**
 * Zero-allocation arithmetic helpers for deterministic 2D island grids, packed {@code long} keys,
 * and O(1) outward square spiral coordinate calculation.
 */
public final class GridMath {

    private GridMath() {
    }

    public static int blockToGridCoord(int blockCoord, int spacing) {
        if (spacing <= 0) {
            throw new IllegalArgumentException("spacing must be positive: " + spacing);
        }
        int half = Math.floorDiv(spacing, 2);
        return Math.floorDiv(blockCoord + half, spacing);
    }

    public static int gridToCenterBlock(int gridCoord, int spacing) {
        return Math.multiplyExact(gridCoord, spacing);
    }

    public static long pack(int x, int z) {
        return BlockPos.packChunkKey(x, z);
    }

    public static int unpackX(long packed) {
        return BlockPos.unpackChunkX(packed);
    }

    public static int unpackZ(long packed) {
        return BlockPos.unpackChunkZ(packed);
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
