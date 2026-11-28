package com.aether.sky.api.world;

import org.bukkit.World;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;

/**
 * Pluggable world mutation engine (FAWE primary on Paper, Folia-safe chunk-bucketed native engine on Folia).
 */
public interface WorldEditEngine {

    String engineId();

    boolean isFoliaSafe();

    CompletableFuture<PasteResult> paste(
            Path schematicFile,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    );

    CompletableFuture<Void> clearRegion(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            @Nullable Collection<Long> dirtyChunks
    );

    CompletableFuture<Void> setBiome(
            World world,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            Biome biome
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

    void invalidateCache();
}
