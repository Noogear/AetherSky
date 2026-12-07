package com.aether.sky.api.world;

import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public record WorldSpec(
        String worldName,
        World.Environment environment,
        boolean voidGenerator,
        long seed,
        @Nullable String defaultBiome,
        boolean generateStructures
) {
    public WorldSpec {
        Objects.requireNonNull(worldName, "worldName");
        Objects.requireNonNull(environment, "environment");
    }

    public WorldSpec(String worldName, World.Environment environment, boolean voidGenerator, long seed) {
        this(worldName, environment, voidGenerator, seed, null, false);
    }

    public WorldSpec(String worldName, World.Environment environment, boolean voidGenerator, long seed,
                     @Nullable String defaultBiome) {
        this(worldName, environment, voidGenerator, seed, defaultBiome, false);
    }

    public static WorldSpec voidWorld(String worldName, World.Environment environment) {
        return new WorldSpec(worldName, environment, true, 0L, null, false);
    }

    public static WorldSpec voidWorld(String worldName, World.Environment environment, @Nullable String defaultBiome) {
        return new WorldSpec(worldName, environment, true, 0L, defaultBiome, false);
    }
}
