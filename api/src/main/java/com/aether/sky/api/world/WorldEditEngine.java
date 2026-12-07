package com.aether.sky.api.world;

import org.bukkit.World;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Region-thread-safe world mutation and schematic operations.
 */
public interface WorldEditEngine {

    String engineId();

    boolean isFoliaSafe();

    default Map<String, String> capabilities() {
        return Map.of();
    }

    CompletableFuture<PasteResult> paste(
            Path schematicFile,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    );

    record BiomeFillOptions(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, Biome biome,
                            boolean onlyLoaded, boolean generateMissing, boolean refreshClients) {}

    record BiomeFillResult(String backendId, Set<Long> affectedChunks, long elapsedMillis) {}

    CompletableFuture<BiomeFillResult> fillBiomes(World world, BiomeFillOptions options);

    record ClearOptions(@Nullable Collection<Long> dirtyChunks, @Nullable Biome resetBiome, boolean unloadColdChunks) {}

    /** Clears a rectangle of whole chunks, or the dirty chunks within it when supplied. */
    CompletableFuture<Void> clearRegion(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            ClearOptions options
    );

    default CompletableFuture<Void> captureRegion(
            World world,
            int minBlockX,
            int minBlockY,
            int minBlockZ,
            int maxBlockX,
            int maxBlockY,
            int maxBlockZ,
            Path targetFile
    ) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("captureRegion not supported by " + engineId()));
    }

    default CompletableFuture<Void> captureRegion(
            World world,
            int minBlockX,
            int minBlockY,
            int minBlockZ,
            int maxBlockX,
            int maxBlockY,
            int maxBlockZ,
            Path targetFile,
            SchematicCaptureOptions options
    ) {
        return captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, targetFile);
    }

    record PreviewBlock(int dx, int dy, int dz, String blockData) {
    }

    default CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
        return CompletableFuture.completedFuture(List.of());
    }

    default CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
        return CompletableFuture.completedFuture(Map.of());
    }

    void invalidateCache();
}
