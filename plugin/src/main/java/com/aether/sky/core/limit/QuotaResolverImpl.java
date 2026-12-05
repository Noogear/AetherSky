package com.aether.sky.core.limit;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.hook.permission.PermissionLimitResolver;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.spi.IslandModifierService;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * Permission-driven and modifier-aware core quota resolver backed by short-TTL Bukkit permission caching.
 * Supports nodes of the form {@code aethersky.limit.<quotaKey>.<number>},
 * {@code aethersky.limit.block.<material>.<number>}, and {@code aethersky.limit.entity.<type>.<number>}.
 */
public final class QuotaResolverImpl implements QuotaResolver {

    public static final String PERMISSION_PREFIX = SkyPermissions.LIMIT_PREFIX;

    private final IslandModifierService modifiers;
    private final PermissionLimitResolver permissionLimits = new PermissionLimitResolver(3_000L);

    public QuotaResolverImpl(IslandModifierService modifiers) {
        this.modifiers = modifiers;
    }

    @Override
    public int resolveQuota(@Nullable Player player, @Nullable Island island, String quotaKey, int defaultValue) {
        String key = quotaKey.toLowerCase(Locale.ROOT);
        int resolved = defaultValue;
        if (player != null) {
            int permMax = permissionLimits.resolveMaxLimit(
                    player, key, null, PERMISSION_PREFIX + key + ".", null, -1);
            if (permMax > resolved) {
                resolved = permMax;
            }
        }
        if (island != null && resolved > 0) {
            int bonus = modifiers.resolveBonus(island, "limit." + key);
            if (bonus != 0) {
                resolved = Math.max(1, resolved + bonus);
            }
        }
        return resolved;
    }

    @Override
    public int resolveBlockLimit(Island island, @Nullable Player actor, Material material) {
        return resolveQuota(actor, island, "block." + material.name().toLowerCase(Locale.ROOT), 0);
    }

    @Override
    public int resolveEntityLimit(Island island, @Nullable Player actor, EntityType entityType) {
        return resolveQuota(actor, island, "entity." + entityType.name().toLowerCase(Locale.ROOT), 0);
    }

    public void invalidatePlayer(UUID playerId) {
        permissionLimits.invalidatePlayer(playerId);
    }

    public void clearCache() {
        permissionLimits.invalidateAll();
    }

    public static int highestPermissionInt(Player player, String prefix) {
        return PermissionLimitResolver.parseHighestPrefixLimit(player, prefix.toLowerCase(Locale.ROOT), -1);
    }
}
