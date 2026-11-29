package com.aether.sky.api.island;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Folia-safe async teleportation service.
 */
public interface TeleportService {

    CompletableFuture<Boolean> teleportSafe(Entity entity, IslandPoint point);

    CompletableFuture<Boolean> teleportToIsland(Player player, Island island, @Nullable String homeName);

    default Optional<IslandPoint> serverSpawn() {
        return Optional.empty();
    }

    default CompletableFuture<Void> setServerSpawn(@Nullable IslandPoint point) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Boolean> teleportToSpawn(Player player) {
        return CompletableFuture.completedFuture(false);
    }

    default CompletableFuture<Optional<IslandPoint>> findSafeLocation(IslandPoint origin) {
        return CompletableFuture.completedFuture(Optional.of(origin));
    }

    default CompletableFuture<Boolean> teleportWithWarmup(
            Player player,
            java.util.function.Supplier<CompletableFuture<Boolean>> action
    ) {
        return action.get();
    }

    /**
     * Teleports a player to a named island warp, firing {@link com.aether.sky.api.event.IslandWarpTeleportEvent}.
     */
    default CompletableFuture<Boolean> teleportToWarp(Player player, Island island, IslandWarp warp) {
        return teleportSafe(player, warp.location());
    }

    /**
     * Persists a cross-server destination and initiates a BungeeCord/Velocity proxy transfer to {@code targetServer}.
     */
    default CompletableFuture<Boolean> transferToServer(Player player, String targetServer, IslandPoint destination) {
        return CompletableFuture.completedFuture(false);
    }
}
