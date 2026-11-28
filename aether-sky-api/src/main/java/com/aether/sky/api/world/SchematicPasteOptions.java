package com.aether.sky.api.world;

public record SchematicPasteOptions(
        boolean ignoreAir,
        boolean copyEntities,
        boolean copyBiomes,
        int rotationDegrees
) {
    public static final SchematicPasteOptions DEFAULT = new SchematicPasteOptions(true, true, true, 0);
}
