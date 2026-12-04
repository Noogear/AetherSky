package com.aether.sky.addon.biomes;

import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;

import java.util.concurrent.CompletableFuture;

/**
 * Pluggable biome mutation backend (async FAWE primary on Paper, chunk-throttled Folia-safe native fallback).
 */
public interface BiomeMutationEngine {

    record MutationStats(String backendId, int chunksUpdated, long elapsedMillis) {
    }

    String backendId();

    boolean isAvailable(boolean isFolia, BiomesConfig config);

    CompletableFuture<MutationStats> applyBiome(
            World world,
            BiomeBounds bounds,
            Biome biome,
            NamespacedKey biomeKey,
            BiomeScope scope,
            BiomesConfig config
    );
}
