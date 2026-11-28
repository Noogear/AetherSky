package com.aether.sky.api.world;

import org.jetbrains.annotations.Nullable;

import java.util.Map;

public record SchematicPasteOptions(
        boolean ignoreAir,
        boolean copyEntities,
        boolean copyBiomes,
        int rotationDegrees,
        @Nullable ClipBounds bounds,
        Map<String, String> signPlaceholders
) {
    public record ClipBounds(int minBlockX, int maxBlockX, int minBlockY, int maxBlockY, int minBlockZ, int maxBlockZ) {
        public ClipBounds(int minBlockX, int maxBlockX, int minBlockZ, int maxBlockZ) {
            this(minBlockX, maxBlockX, Integer.MIN_VALUE, Integer.MAX_VALUE, minBlockZ, maxBlockZ);
        }

        public boolean contains(int x, int z) {
            return x >= minBlockX && x <= maxBlockX && z >= minBlockZ && z <= maxBlockZ;
        }

        public boolean contains(int x, int y, int z) {
            return x >= minBlockX && x <= maxBlockX
                    && y >= minBlockY && y <= maxBlockY
                    && z >= minBlockZ && z <= maxBlockZ;
        }
    }

    public static final SchematicPasteOptions DEFAULT = new SchematicPasteOptions(true, true, true, 0, null, Map.of());

    public SchematicPasteOptions {
        signPlaceholders = signPlaceholders != null ? Map.copyOf(signPlaceholders) : Map.of();
    }

    public SchematicPasteOptions(boolean ignoreAir, boolean copyEntities, boolean copyBiomes, int rotationDegrees) {
        this(ignoreAir, copyEntities, copyBiomes, rotationDegrees, null, Map.of());
    }

    public SchematicPasteOptions(
            boolean ignoreAir,
            boolean copyEntities,
            boolean copyBiomes,
            int rotationDegrees,
            @Nullable ClipBounds bounds
    ) {
        this(ignoreAir, copyEntities, copyBiomes, rotationDegrees, bounds, Map.of());
    }

    public SchematicPasteOptions withBounds(@Nullable ClipBounds newBounds) {
        return new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotationDegrees, newBounds, signPlaceholders);
    }

    public SchematicPasteOptions withSignPlaceholders(@Nullable Map<String, String> placeholders) {
        return new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotationDegrees, bounds,
                placeholders != null ? Map.copyOf(placeholders) : Map.of());
    }
}
