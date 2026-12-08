package com.aether.sky.hook.compat;

import com.aether.protection.ProtectionAction;
import com.aether.protection.ProtectionProvider;
import com.aether.protection.ProviderDecision;
import com.aether.protection.RegionIdentity;
import com.aether.protection.RegionQuotaProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.listener.ProtectionHelper;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exposes AetherSky island protection (online and offline UUID), island region identity, and
 * island public upgrade tree quota bonuses to the shared {@code aether-protection} ecosystem
 * via Bukkit {@code ServicesManager}.
 */
public final class AetherSkyProtectionProvider implements ProtectionProvider, RegionQuotaProvider {

    private final ProtectionHelper protectionHelper;
    private final WorldManager worlds;
    private final SpatialIndex spatial;
    private final ConcurrentHashMap<String, IslandMetaKey<Integer>> upgradeQuotaKeys = new ConcurrentHashMap<>();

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
        if (action == ProtectionAction.TRADE_SHOP) {
            return checkTradeShop(player.getUniqueId(), protectionHelper.hasEffectiveBypass(player), location);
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
        if (action == ProtectionAction.TRADE_SHOP) {
            return checkTradeShop(playerId, false, location);
        }
        return protectionHelper.isAllowedOfflineSilent(playerId, location, mapPermission(action))
                ? ProviderDecision.ALLOW
                : ProviderDecision.DENY;
    }

    private ProviderDecision checkTradeShop(UUID playerId, boolean bypass, Location location) {
        if (bypass || protectionHelper.isInSpawnRegion(location)) {
            return ProviderDecision.ALLOW;
        }
        Island island = spatial.getIslandAt(location).orElse(null);
        if (island == null) {
            return ProviderDecision.ALLOW;
        }
        return island.membership().isBanned(playerId) ? ProviderDecision.DENY : ProviderDecision.ALLOW;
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
        IslandMetaKey<Integer> metaKey = upgradeQuotaKeys.computeIfAbsent(
                normKey, k -> IslandMetaKey.ofInt(new NamespacedKey("as_bank", "quota_" + k)));
        int upgradeBonus = island.meta().get(metaKey).orElse(0);
        return upgradeBonus > 0 ? OptionalInt.of(upgradeBonus) : OptionalInt.empty();
    }

    private static IslandPermission mapPermission(ProtectionAction action) {
        return switch (action) {
            case BREAK -> BuiltInPermissions.BLOCK_BREAK;
            case PLACE, CREATE_SHOP -> BuiltInPermissions.BLOCK_PLACE;
            case OPEN_CONTAINER -> BuiltInPermissions.CONTAINER_OPEN;
            case INTERACT, TRADE_SHOP -> BuiltInPermissions.INTERACT_BLOCK;
        };
    }
}
