package com.aether.sky.core.platform;

import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.world.WorldManager;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Deterministic multi-gamemode {@link IslandContextResolver}:
 * explicit gameModeId &gt; player's current world gameMode &gt; sole island/mode &gt; configured default gameMode.
 */
public final class IslandContextResolverImpl implements IslandContextResolver {

    private final SpatialIndex spatial;
    private final WorldManager worlds;
    private final AddonManager addons;
    private final Supplier<@Nullable String> defaultGameModeSupplier;

    public IslandContextResolverImpl(
            SpatialIndex spatial,
            WorldManager worlds,
            AddonManager addons,
            Supplier<@Nullable String> defaultGameModeSupplier
    ) {
        this.spatial = Objects.requireNonNull(spatial, "spatial");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.addons = Objects.requireNonNull(addons, "addons");
        this.defaultGameModeSupplier = defaultGameModeSupplier != null ? defaultGameModeSupplier : () -> null;
    }

    @Override
    public Optional<Island> resolveForPlayer(Player player, @Nullable String explicitGameModeId) {
        Objects.requireNonNull(player, "player");
        UUID pid = player.getUniqueId();
        if (explicitGameModeId != null && !explicitGameModeId.isBlank()) {
            return spatial.getIslandByMember(pid, explicitGameModeId.trim());
        }
        Optional<Island> currentIsland = spatial.getCurrentIslandOf(pid);
        if (currentIsland.isPresent()) {
            Optional<Island> inCurrentMode = spatial.getIslandByMember(pid, currentIsland.get().gameModeId());
            if (inCurrentMode.isPresent()) {
                return inCurrentMode;
            }
        }
        World world = player.getWorld();
        if (world != null) {
            Optional<String> worldGm = worlds.gameModeForWorld(world.getName());
            if (worldGm.isPresent()) {
                Optional<Island> inWorldMode = spatial.getIslandByMember(pid, worldGm.get());
                if (inWorldMode.isPresent()) {
                    return inWorldMode;
                }
            }
        }
        return resolveForOffline(pid, null);
    }

    @Override
    public Optional<Island> resolveForOffline(UUID playerId, @Nullable String explicitGameModeId) {
        Objects.requireNonNull(playerId, "playerId");
        if (explicitGameModeId != null && !explicitGameModeId.isBlank()) {
            return spatial.getIslandByMember(playerId, explicitGameModeId.trim());
        }
        Collection<Island> all = spatial.getIslandsByMember(playerId);
        if (all.isEmpty()) {
            return Optional.empty();
        }
        if (all.size() == 1) {
            return Optional.of(all.iterator().next());
        }
        String defGm = defaultGameModeSupplier.get();
        if (defGm != null && !defGm.isBlank()) {
            Optional<Island> byDef = spatial.getIslandByMember(playerId, defGm.trim());
            if (byDef.isPresent()) {
                return byDef;
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<GameModeAddon> resolveGameMode(Player player, @Nullable String explicitGameModeId) {
        Objects.requireNonNull(player, "player");
        if (explicitGameModeId != null && !explicitGameModeId.isBlank()) {
            return addons.getGameMode(explicitGameModeId.trim());
        }
        World world = player.getWorld();
        if (world != null) {
            Optional<String> worldGm = worlds.gameModeForWorld(world.getName());
            if (worldGm.isPresent()) {
                Optional<GameModeAddon> gm = addons.getGameMode(worldGm.get());
                if (gm.isPresent()) {
                    return gm;
                }
            }
        }
        Collection<GameModeAddon> allModes = addons.gameModes();
        if (allModes.size() == 1) {
            return Optional.of(allModes.iterator().next());
        }
        String defGm = defaultGameModeSupplier.get();
        if (defGm != null && !defGm.isBlank()) {
            return addons.getGameMode(defGm.trim());
        }
        return Optional.empty();
    }
}
