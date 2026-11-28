package com.aether.sky.api.world;

import org.bukkit.World;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WorldManager {

    WorldProvisioner provisioner();

    void registerGameModeWorld(String worldName, String gameModeId);

    default void registerGameModeWorld(String worldName, String gameModeId, World.Environment environment) {
        registerGameModeWorld(worldName, gameModeId);
    }

    boolean isIslandWorld(String worldName);

    Optional<String> gameModeForWorld(String worldName);

    default Collection<String> worldsForGameMode(String gameModeId) {
        return List.of();
    }

    default Optional<String> worldForGameMode(String gameModeId, World.Environment environment) {
        return Optional.empty();
    }
}
