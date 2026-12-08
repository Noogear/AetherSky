package com.aether.sky.world;

import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.world.AetherWorldEngine;
import org.bukkit.World;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class AetherWorldEditEngineAdapter implements WorldEditEngine {
    private final AetherWorldEngine delegate;

    public AetherWorldEditEngineAdapter(AetherWorldEngine delegate) {
        this.delegate = delegate;
    }

    @Override
    public String engineId() {
        return delegate.engineId();
    }

    @Override
    public Map<String, String> capabilities() {
        return delegate.diagnostics().capabilities();
    }

    @Override
    public boolean isFoliaSafe() {
        return delegate.isFoliaSafe();
    }

    @Override
    public CompletableFuture<PasteResult> paste(
            Path schematicFile,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    ) {
        var bounds = options == null ? null : options.bounds();
        var convertedBounds = bounds == null ? null : new com.aether.world.SchematicPasteOptions.ClipBounds(
                bounds.minBlockX(), bounds.maxBlockX(), bounds.minBlockY(), bounds.maxBlockY(),
                bounds.minBlockZ(), bounds.maxBlockZ());
        var converted = options == null ? com.aether.world.SchematicPasteOptions.DEFAULT
                : new com.aether.world.SchematicPasteOptions(options.ignoreAir(), options.copyEntities(),
                options.copyBiomes(), options.rotationDegrees(), convertedBounds, options.signPlaceholders());
        return delegate.paste(schematicFile, world, originX, originY, originZ, converted).thenApply(result -> {
            var placed = result.pastedBounds();
            return new PasteResult(result.blocksPlaced(), result.entitiesSpawned(), result.elapsedMillis(),
                    result.affectedChunks(), result.anchorOffset(), result.blockCounts(), placed == null ? null
                    : new PasteResult.PasteBounds(placed.minX(), placed.minY(), placed.minZ(),
                    placed.maxX(), placed.maxY(), placed.maxZ()));
        });
    }

    @Override
    public CompletableFuture<BiomeFillResult> fillBiomes(World world, BiomeFillOptions o) {
        return delegate.fillBiomes(world, new com.aether.world.api.BiomeFillOptions(o.minX(), o.minY(), o.minZ(),
                o.maxX(), o.maxY(), o.maxZ(), o.biome(), o.onlyLoaded(), o.generateMissing(), o.refreshClients()))
                .thenApply(result -> new BiomeFillResult(result.backendId(), result.affectedChunks(), result.elapsedMillis()));
    }

    @Override
    public CompletableFuture<Void> clearRegion(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            ClearOptions options
    ) {
        var dirty = options.dirtyChunks();
        java.util.List<Long> convertedDirty = null;
        if (dirty != null) {
            convertedDirty = new java.util.ArrayList<>(dirty.size());
            for (long packed : dirty) {
                convertedDirty.add(com.aether.runtime.spatial.BlockPos.packChunkKey(
                        com.aether.sky.core.grid.GridMath.unpackX(packed),
                        com.aether.sky.core.grid.GridMath.unpackZ(packed)));
            }
        }
        return delegate.clearRegion(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ,
                new com.aether.world.api.ChunkWipeOptions(convertedDirty, options.resetBiome(), options.unloadColdChunks()));
    }

    @Override
    public CompletableFuture<Void> captureRegion(
            World world,
            int minBlockX,
            int minBlockY,
            int minBlockZ,
            int maxBlockX,
            int maxBlockY,
            int maxBlockZ,
            Path targetFile
    ) {
        return delegate.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, targetFile);
    }

    @Override
    public CompletableFuture<Void> captureRegion(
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
        return delegate.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, targetFile,
                options == null ? com.aether.world.SchematicCaptureOptions.DEFAULT
                        : new com.aether.world.SchematicCaptureOptions(options.offsetX(), options.offsetY(),
                        options.offsetZ(), options.saveAir(), options.captureBlockEntities(),
                        options.captureEntities(), options.captureBiomes(), options.yaw(), options.pitch()));
    }

    @Override
    public CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
        return delegate.readPreviewBlocks(schematicFile, maxBlocks).thenApply(blocks -> blocks.stream()
                .map(block -> new PreviewBlock(block.dx(), block.dy(), block.dz(), block.blockData())).toList());
    }

    @Override
    public CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
        return delegate.analyzeBlockCounts(schematicFile);
    }

    @Override
    public void invalidateCache() {
        delegate.invalidateCache();
    }
}
