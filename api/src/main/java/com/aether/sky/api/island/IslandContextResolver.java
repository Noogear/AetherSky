package com.aether.sky.api.island;

import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.entity.Player;

import java.util.Optional;
import java.util.UUID;

/**
 * Single-gamemode context resolver providing O(1) lookups for a player's island
 * and the server's active {@link GameModeAddon}.
 */
public interface IslandContextResolver {

    Optional<Island> resolveForPlayer(Player player);

    Optional<Island> resolveForOffline(UUID playerId);

    Optional<GameModeAddon> resolveGameMode();
}
