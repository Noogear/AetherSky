package com.aether.sky.api.island;

import org.bukkit.Location;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * Lock-free spatial and membership index for O(1) island lookups across Folia region threads.
 */
public interface SpatialIndex {

    Optional<Island> getIslandAt(Location location);

    Optional<Island> getIslandAt(String worldName, int blockX, int blockZ);

    Optional<Island> getIslandById(UUID islandId);

    Collection<Island> getIslandsByMember(UUID playerId);

    Optional<Island> getIslandByMember(UUID playerId, String gameModeId);

    Optional<Island> getIslandByOwner(UUID ownerId, String gameModeId);

    Collection<Island> allActiveIslands();

    default void registerWorldAlias(String primaryWorld, String aliasWorld) {
    }
}
