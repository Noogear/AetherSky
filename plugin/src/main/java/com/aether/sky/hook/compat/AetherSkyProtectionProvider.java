package com.aether.sky.hook.compat;

import com.aether.protection.ProtectionAction;
import com.aether.protection.ProtectionProvider;
import com.aether.protection.ProviderDecision;
import com.aether.protection.RegionIdentity;
import com.aether.protection.RegionQuotaProvider;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.listener.ProtectionHelper;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Exposes AetherSky island protection (online and offline UUID) and island region identity
 * to the shared {@code aether-protection} ecosystem via Bukkit {@code ServicesManager}.
 */
public final class AetherSkyProtectionProvider implements ProtectionProvider, RegionQuotaProvider {

    private final ProtectionHelper protectionHelper;
    private final WorldManager worlds;
    private final SpatialIndex spatial;

    public AetherSkyProtectionProvider(
            ProtectionHelper protectionHelper,
            WorldManager worlds,
            SpatialIndex spatial
    ) {
        this.protectionHelper = Objects.requireNonNull(protectionHelper, "protectionHelper");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.spatial = Objects.requireNonNull(spatial, "spatial");
    }

    @Override
    public String name() {
        return "AetherSky";
    }

    @Override
    public ProviderDecision check(ProtectionAction action, Player player, Location location) {
        if (location == null || location.getWorld() == null
                || !worlds.isIslandWorld(location.getWorld().getName())) {
            return ProviderDecision.ABSTAIN;
        }
        if (player == null) {
            return ProviderDecision.DENY;
        }
        return protectionHelper.isAllowedSilent(player, location, mapPermission(action))
                ? ProviderDecision.ALLOW
                : ProviderDecision.DENY;
    }

    @Override
    public ProviderDecision checkOffline(ProtectionAction action, UUID playerId, Location location) {
        if (location == null || location.getWorld() == null
                || !worlds.isIslandWorld(location.getWorld().getName())) {
            return ProviderDecision.ABSTAIN;
        }
        if (playerId == null) {
            return ProviderDecision.DENY;
        }
        return protectionHelper.isAllowedOfflineSilent(playerId, location, mapPermission(action))
                ? ProviderDecision.ALLOW
                : ProviderDecision.DENY;
    }

    @Override
    public @Nullable RegionIdentity resolveRegion(@Nullable Location location) {
        if (location == null || location.getWorld() == null
                || !worlds.isIslandWorld(location.getWorld().getName())) {
            return null;
        }
        return spatial.getIslandAt(location)
                .map(island -> new RegionIdentity("AetherSky", island.id().toString()))
                .orElse(null);
    }

    private static IslandPermission mapPermission(ProtectionAction action) {
        return switch (action) {
            case BREAK -> BuiltInPermissions.BLOCK_BREAK;
            case PLACE -> BuiltInPermissions.BLOCK_PLACE;
            case OPEN_CONTAINER -> BuiltInPermissions.CONTAINER_OPEN;
            case INTERACT -> BuiltInPermissions.INTERACT_BLOCK;
        };
    }
}
