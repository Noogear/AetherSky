package com.aether.sky.api.island;

/** Minimum, initial and maximum square side lengths in chunks. */
public record SizeBounds(int minChunks, int initialChunks, int maxChunks) {

    public SizeBounds {
        if (maxChunks > (Integer.MAX_VALUE >> 4)) {
            throw new IllegalArgumentException("Island size exceeds the block coordinate range");
        }
        maxChunks = Math.max(1, maxChunks);
        minChunks = Math.clamp(minChunks, 1, maxChunks);
        initialChunks = Math.clamp(initialChunks, minChunks, maxChunks);
    }

    public static SizeBounds resolve(int min, int initial, int max, int spacingChunks) {
        if (spacingChunks < 1 || spacingChunks > (Integer.MAX_VALUE >> 4)) {
            throw new IllegalArgumentException("Invalid spacing in chunks: " + spacingChunks);
        }
        return new SizeBounds(min, initial, Math.min(max, spacingChunks));
    }

    public boolean contains(int sizeChunks) {
        return sizeChunks >= minChunks && sizeChunks <= maxChunks;
    }

    public int clamp(int sizeChunks) {
        return Math.clamp(sizeChunks, minChunks, maxChunks);
    }

    public int minBlocks() { return minChunks << 4; }

    public int initialBlocks() { return initialChunks << 4; }

    public int maxBlocks() { return maxChunks << 4; }
}
