package com.aether.sky.api.island;

import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Lock-free spatial and membership index for O(1) island lookups across Folia region threads.
 */
public interface SpatialIndex {

    Optional<Island> getIslandAt(Location location);

    Optional<Island> getIslandAt(String worldName, int blockX, int blockZ);

    default Optional<Island> getIslandAtChunk(String worldName, int chunkX, int chunkZ) {
        return Optional.ofNullable(findIslandAtChunk(worldName, chunkX, chunkZ));
    }

    @Nullable Island findIslandAtChunk(String worldName, int chunkX, int chunkZ);

    @Nullable Island findIslandAtChunk(World world, int chunkX, int chunkZ);

    default @Nullable Island findIslandAtBlock(World world, int blockX, int blockZ) {
        return findIslandAtChunk(world, blockX >> 4, blockZ >> 4);
    }

    default boolean isSameIsland(World world, int bx1, int bz1, int bx2, int bz2) {
        return (((bx1 ^ bx2) | (bz1 ^ bz2)) >> 4) == 0
                || findIslandAtBlock(world, bx1, bz1) == findIslandAtBlock(world, bx2, bz2);
    }

    int worldGeometryEpoch(String worldName);

    int worldGeometryEpoch(World world);

    Optional<Island> getIslandById(UUID islandId);

    Collection<Island> getIslandsByMember(UUID playerId);

    Optional<Island> getIslandByMember(UUID playerId, String gameModeId);

    Optional<Island> getIslandByOwner(UUID ownerId, String gameModeId);

    Collection<Island> allActiveIslands();

    default int activeIslandCount() {
        return allActiveIslands().size();
    }

    default Optional<Island> getCurrentIslandOf(UUID playerId) {
        return Optional.empty();
    }

    /** Cheap indication that a player may have an eligible island. */
    default boolean hasIslandContext(UUID playerId) {
        return getCurrentIslandOf(playerId).isPresent() || !getIslandsByMember(playerId).isEmpty();
    }

    default Set<UUID> getPlayersOnIsland(UUID islandId) {
        return Set.of();
    }

    default int countVisitorsOnIsland(Island island) {
        if (island == null) {
            return 0;
        }
        int count = 0;
        for (UUID pid : getPlayersOnIsland(island.id())) {
            if (!island.membership().isTrusted(pid)) {
                count++;
            }
        }
        return count;
    }

    default void updatePlayerPresence(UUID playerId, @Nullable UUID islandId) {
    }

    default void registerWorldAlias(String primaryWorld, String aliasWorld) {
    }
}
