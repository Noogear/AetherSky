package com.aether.sky.api.island;

import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;

/**
 * Deterministic multi-gamemode context resolver eliminating arbitrary {@code findFirst()} lookups
 * across commands, UI, team chat, and placeholders.
 *
 * <p>Resolution priority for online players:
 * <ol>
 *   <li>Explicit {@code gameModeId} when provided</li>
 *   <li>GameMode owning the player's current world</li>
 *   <li>Sole island/GameMode owned or joined by the player when unambiguous</li>
 *   <li>Configured default GameMode fallback</li>
 * </ol>
 */
public interface IslandContextResolver {

    Optional<Island> resolveForPlayer(Player player, @Nullable String explicitGameModeId);

    default Optional<Island> resolveForPlayer(Player player) {
        return resolveForPlayer(player, null);
    }

    Optional<Island> resolveForOffline(UUID playerId, @Nullable String explicitGameModeId);

    default Optional<Island> resolveForOffline(UUID playerId) {
        return resolveForOffline(playerId, null);
    }

    Optional<GameModeAddon> resolveGameMode(Player player, @Nullable String explicitGameModeId);

    default Optional<GameModeAddon> resolveGameMode(Player player) {
        return resolveGameMode(player, null);
    }
}
