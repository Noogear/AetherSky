package com.aether.sky.core.world;

import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Random;

/**
 * High-performance empty void {@link ChunkGenerator} for Skyblock worlds with optional fixed biome.
 */
public final class VoidChunkGenerator extends ChunkGenerator {

    private final @Nullable Biome defaultBiome;

    public VoidChunkGenerator() {
        this(null);
    }

    public VoidChunkGenerator(@Nullable Biome defaultBiome) {
        this.defaultBiome = defaultBiome;
    }

    @Override
    public @Nullable BiomeProvider getDefaultBiomeProvider(WorldInfo worldInfo) {
        if (defaultBiome == null) {
            return null;
        }
        Biome fixed = defaultBiome;
        List<Biome> biomes = List.of(fixed);
        return new BiomeProvider() {
            @Override
            public Biome getBiome(WorldInfo info, int x, int y, int z) {
                return fixed;
            }

            @Override
            public List<Biome> getBiomes(WorldInfo info) {
                return biomes;
            }
        };
    }

    @Override
    public void generateNoise(WorldInfo worldInfo, Random random, int chunkX, int chunkZ, ChunkData chunkData) {
        // Void world: leave all blocks as air.
    }

    @Override
    public boolean shouldGenerateNoise() {
        return false;
    }

    @Override
    public boolean shouldGenerateSurface() {
        return false;
    }

    @Override
    public boolean shouldGenerateCaves() {
        return false;
    }

    @Override
    public boolean shouldGenerateDecorations() {
        return false;
    }

    @Override
    public boolean shouldGenerateMobs() {
        return false;
    }

    @Override
    public boolean shouldGenerateStructures() {
        return false;
    }
}
