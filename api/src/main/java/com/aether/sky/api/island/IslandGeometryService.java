package com.aether.sky.api.island;

import org.bukkit.World;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island homes, protection radii, biomes, lazy extra dimensions,
 * identity labels, and activity timestamps.
 */
public interface IslandGeometryService {

    CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId);

    default CompletableFuture<Void> setHome(Island island, String name, IslandPoint point) {
        return setHome(island, name, point, null);
    }

    CompletableFuture<Boolean> deleteHome(Island island, String name);

    CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName);

    CompletableFuture<Void> resetHomesToDefault(Island island);

    CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId);

    default CompletableFuture<Void> setProtectionRadius(Island island, int newRadius) {
        return setProtectionRadius(island, newRadius, null);
    }

    CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius);

    RadiusBounds radiusBounds(Island island);

    CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment, @Nullable UUID actorId);

    default CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment) {
        return setBiome(island, biome, environment, null);
    }

    default CompletableFuture<Void> setBiome(Island island, Biome biome) {
        return setBiome(island, biome, World.Environment.NORMAL, null);
    }

    CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment);

    CompletableFuture<Void> setName(Island island, @Nullable String name);

    CompletableFuture<Void> setDescription(Island island, @Nullable String description);

    void touchActivity(Island island);
}
