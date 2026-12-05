package com.aether.sky.hook.compat;

import com.aether.protection.ProtectionAction;
import com.aether.protection.ProtectionProvider;
import com.aether.protection.ProviderDecision;
import com.aether.protection.RegionIdentity;
import com.aether.protection.RegionQuotaProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.listener.ProtectionHelper;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Exposes AetherSky island protection (online and offline UUID), island region identity, and
 * dynamic per-island quota overrides (synced with AS-Limits and the Island Public Upgrade Tree)
 * to the shared {@code aether-protection} ecosystem via Bukkit {@code ServicesManager}.
 */
public final class AetherSkyProtectionProvider implements ProtectionProvider, RegionQuotaProvider {

    private final ProtectionHelper protectionHelper;
    private final WorldManager worlds;
    private final SpatialIndex spatial;
    private final @Nullable Supplier<QuotaResolver> quotaResolver;

    public AetherSkyProtectionProvider(
            ProtectionHelper protectionHelper,
            WorldManager worlds,
            SpatialIndex spatial
    ) {
        this(protectionHelper, worlds, spatial, null);
    }

    public AetherSkyProtectionProvider(
            ProtectionHelper protectionHelper,
            WorldManager worlds,
            SpatialIndex spatial,
            @Nullable Supplier<QuotaResolver> quotaResolver
    ) {
        this.protectionHelper = Objects.requireNonNull(protectionHelper, "protectionHelper");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.spatial = Objects.requireNonNull(spatial, "spatial");
        this.quotaResolver = quotaResolver;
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

    @Override
    public OptionalInt resolveQuota(@Nullable RegionIdentity region, String quotaKey) {
        if (region == null || quotaKey == null || quotaKey.isBlank() || !"AetherSky".equalsIgnoreCase(region.provider())) {
            return OptionalInt.empty();
        }
        UUID islandId;
        try {
            islandId = UUID.fromString(region.id());
        } catch (IllegalArgumentException ignored) {
            return OptionalInt.empty();
        }
        Island island = spatial.getIslandById(islandId).orElse(null);
        if (island == null) {
            return OptionalInt.empty();
        }
        String normKey = quotaKey.trim().toLowerCase(Locale.ROOT);
        int upgradeBonus = island.meta().get(IslandMetaKey.ofInt(new NamespacedKey("as_bank", "quota_" + normKey))).orElse(0);
        QuotaResolver resolver = quotaResolver != null ? quotaResolver.get() : null;
        if (resolver != null) {
            Player owner = Bukkit.getServer() != null ? Bukkit.getPlayer(island.owner()) : null;
            int resolved = resolver.resolveQuota(owner, island, normKey, -1);
            if (resolved > 0) {
                return OptionalInt.of(resolved + Math.max(0, upgradeBonus));
            }
        }
        return upgradeBonus > 0 ? OptionalInt.of(upgradeBonus) : OptionalInt.empty();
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
