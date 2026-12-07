package com.aether.sky.core.platform;

import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.SpatialIndex;
import org.bukkit.entity.Player;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Single-gamemode O(1) {@link IslandContextResolver}: resolves a player's unique island
 * directly from {@link SpatialIndex} and the server's sole active {@link GameModeAddon}.
 */
public final class IslandContextResolverImpl implements IslandContextResolver {

    private final SpatialIndex spatial;
    private final AddonManager addons;

    public IslandContextResolverImpl(SpatialIndex spatial, AddonManager addons) {
        this.spatial = Objects.requireNonNull(spatial, "spatial");
        this.addons = Objects.requireNonNull(addons, "addons");
    }

    @Override
    public Optional<Island> resolveForPlayer(Player player) {
        Objects.requireNonNull(player, "player");
        return spatial.getIslandByMember(player.getUniqueId());
    }

    @Override
    public Optional<Island> resolveForOffline(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return spatial.getIslandByMember(playerId);
    }

    @Override
    public Optional<GameModeAddon> resolveGameMode() {
        return addons.activeGameMode();
    }
}
