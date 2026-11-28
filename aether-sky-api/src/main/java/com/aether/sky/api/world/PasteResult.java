package com.aether.sky.api.world;

public record PasteResult(
        int blocksPlaced,
        int entitiesSpawned,
        long elapsedMillis
) {
}
