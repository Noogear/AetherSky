package com.aether.sky.api.island;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Async lifecycle, membership, role, and permission mutation service for islands.
 */
public interface IslandManager {

    CompletableFuture<Island> createIsland(UUID ownerId, GameModeAddon gameMode, @Nullable String schematicName);

    CompletableFuture<Void> resetIsland(Island island, @Nullable Player actor, @Nullable String schematicName);

    CompletableFuture<Void> deleteIsland(Island island);

    CompletableFuture<Void> setHome(Island island, String name, IslandPoint point);

    default CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId) {
        return setHome(island, name, point);
    }

    default CompletableFuture<Boolean> deleteHome(Island island, String name) {
        return CompletableFuture.completedFuture(false);
    }

    default CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName) {
        return CompletableFuture.completedFuture(false);
    }

    default CompletableFuture<Void> resetHomesToDefault(Island island) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Integer> evacuateVisitors(Island island) {
        return CompletableFuture.completedFuture(0);
    }

    default CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Void> setBiome(Island island, Biome biome) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment) {
        return setBiome(island, biome);
    }

    default CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment, @Nullable UUID actorId) {
        return setBiome(island, biome, environment);
    }

    default CompletableFuture<Void> setName(Island island, @Nullable String name) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Void> setDescription(Island island, @Nullable String description) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Warps not supported."));
    }

    default CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic, @Nullable UUID actorId) {
        return setWarp(island, name, location, isPublic);
    }

    default CompletableFuture<Boolean> deleteWarp(Island island, String name) {
        return CompletableFuture.completedFuture(false);
    }

    default Collection<IslandWarp> getWarps(Island island) {
        return List.of();
    }

    default Collection<IslandWarp> allPublicWarps() {
        return List.of();
    }

    default CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId) {
        return CompletableFuture.completedFuture(false);
    }

    default void touchActivity(Island island) {
    }

    default CompletableFuture<Void> hardDeleteIsland(Island island) {
        return deleteIsland(island);
    }

    default CompletableFuture<Boolean> undeleteIsland(UUID islandId) {
        return CompletableFuture.completedFuture(false);
    }

    default CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold) {
        return CompletableFuture.completedFuture(0);
    }

    CompletableFuture<Void> setProtectionRadius(Island island, int newRadius);

    default CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId) {
        return setProtectionRadius(island, newRadius);
    }

    /**
     * Returns the minimum, initial and maximum protection radius that apply to this island.
     * {@link #setProtectionRadius(Island, int)} fails with {@code RADIUS_OUT_OF_RANGE:<min>:<max>} outside these bounds.
     */
    default RadiusBounds radiusBounds(Island island) {
        return new RadiusBounds(1, island.geometry().protectionRadius(), island.geometry().maxRadius());
    }

    /**
     * Returns the Vault cost charged for changing the island radius to {@code newRadius} (0 when free or shrinking).
     */
    default double radiusChangeCost(Island island, int newRadius) {
        return 0.0;
    }

    /**
     * Changes the highest radius this island may ever reach (admin operation). The current radius is shrunk
     * when it exceeds the new maximum. Fails with {@code RADIUS_OUT_OF_RANGE} when above the grid spacing cap.
     */
    default CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Max radius update not supported."));
    }

    CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId);

    CompletableFuture<Void> removeMember(Island island, UUID playerId);

    default CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked) {
        return removeMember(island, playerId);
    }

    CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId);

    CompletableFuture<Void> banPlayer(Island island, UUID targetId);

    CompletableFuture<Void> unbanPlayer(Island island, UUID targetId);

    default CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Coop not supported."));
    }

    default CompletableFuture<Boolean> removeCoop(Island island, UUID targetId) {
        return CompletableFuture.completedFuture(false);
    }

    default IslandCoopPolicy getEffectiveCoopPolicy(Island island) {
        return new IslandCoopPolicy("roles/coop", 60, true, false, false);
    }

    default CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Coop policy not supported."));
    }

    default CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Coop update not supported."));
    }

    default int coopQuickExtendMinutes() {
        return 30;
    }

    CompletableFuture<IslandRole> createRole(Island island, String name, int priority);

    CompletableFuture<Void> deleteRole(Island island, UUID roleId);

    CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId);

    CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState state);

    CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState state);

    CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState state);

    CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value);
}
