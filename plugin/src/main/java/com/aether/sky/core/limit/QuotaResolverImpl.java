package com.aether.sky.core.limit;

import com.aether.hook.permission.PermissionLimitResolver;
import com.aether.hook.permission.UnifiedPermissionService;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.spi.IslandModifierService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Permission-driven and modifier-aware core quota resolver backed by the shared
 * {@link UnifiedPermissionService} limit cache (falling back to a local {@link PermissionLimitResolver}
 * in headless unit tests) and precomputed {@code aethersky.<addon>.limit.<quotaKey>.} descriptors.
 */
public final class QuotaResolverImpl implements QuotaResolver {

    private record QuotaSpec(String cacheBucket, String permissionPrefix, String modifierKey) {
    }

    private final IslandModifierService modifiers;
    private final @Nullable UnifiedPermissionService sharedPermissions;
    private final @Nullable PermissionLimitResolver localLimits;
    private final ConcurrentHashMap<String, QuotaSpec> specCache = new ConcurrentHashMap<>();

    public QuotaResolverImpl(IslandModifierService modifiers) {
        this(modifiers, null);
    }

    public QuotaResolverImpl(IslandModifierService modifiers, @Nullable UnifiedPermissionService sharedPermissions) {
        this.modifiers = modifiers;
        this.sharedPermissions = sharedPermissions;
        this.localLimits = sharedPermissions == null ? new PermissionLimitResolver(3_000L) : null;
    }

    @Override
    public int resolveQuota(
            @Nullable Player player,
            @Nullable Island island,
            String addon,
            String quotaKey,
            int defaultValue
    ) {
        QuotaSpec spec = resolveSpec(addon, quotaKey);
        int resolved = defaultValue;
        if (player != null) {
            int permMax = sharedPermissions != null
                    ? sharedPermissions.resolveMaxLimit(player, spec.cacheBucket(), null, spec.permissionPrefix(), null, -1)
                    : localLimits.resolveMaxLimit(player, spec.cacheBucket(), null, spec.permissionPrefix(), null, -1);
            if (permMax > resolved) {
                resolved = permMax;
            }
        }
        if (island != null && resolved > 0) {
            int bonus = modifiers.resolveBonus(island, spec.modifierKey());
            if (bonus != 0) {
                resolved = Math.max(1, resolved + bonus);
            }
        }
        return resolved;
    }

    private QuotaSpec resolveSpec(String addon, String quotaKey) {
        String lookup = addon + '\0' + quotaKey;
        QuotaSpec cached = specCache.get(lookup);
        if (cached != null) {
            return cached;
        }
        String normAddon = addon.trim().toLowerCase(Locale.ROOT);
        String normKey = quotaKey.trim().toLowerCase(Locale.ROOT);
        QuotaSpec created = new QuotaSpec(
                "aethersky:" + normAddon + ":" + normKey,
                SkyPermissions.addonLimitPrefix(normAddon, normKey),
                normAddon + ".limit." + normKey
        );
        QuotaSpec existing = specCache.putIfAbsent(lookup, created);
        return existing != null ? existing : created;
    }

    public void invalidatePlayer(UUID playerId) {
        if (sharedPermissions != null) {
            sharedPermissions.invalidatePlayer(playerId);
        } else if (localLimits != null) {
            localLimits.invalidatePlayer(playerId);
        }
    }

    public void clearCache() {
        if (sharedPermissions != null) {
            sharedPermissions.invalidateAll();
        } else if (localLimits != null) {
            localLimits.invalidateAll();
        }
    }

    public static int highestPermissionInt(Player player, String prefix) {
        return PermissionLimitResolver.parseHighestPrefixLimit(player, prefix.toLowerCase(Locale.ROOT), -1);
    }
}
