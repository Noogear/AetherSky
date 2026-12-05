package com.aether.sky.addon.limits;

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
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link QuotaResolver} implementation for {@code AS-Limits} combining {@link LimitsConfig},
 * {@code aethersky.limit.*} numeric permissions (cached via short-TTL {@link PermissionLimitResolver}),
 * and {@link IslandModifierService} additive bonuses.
 */
public final class LimitsQuotaResolver implements QuotaResolver {

    public static final String PERMISSION_PREFIX = SkyPermissions.LIMIT_PREFIX;

    private final Supplier<LimitsConfig> configSupplier;
    private final Supplier<IslandModifierService> modifiers;
    private final PermissionLimitResolver permissionLimits = new PermissionLimitResolver(3_000L);

    public LimitsQuotaResolver(
            Supplier<LimitsConfig> configSupplier,
            Supplier<IslandModifierService> modifiers
    ) {
        this.configSupplier = configSupplier;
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
            int bonus = modifiers.get().resolveBonus(island, "limit." + key);
            if (bonus != 0) {
                resolved = Math.max(1, resolved + bonus);
            }
        }
        return resolved;
    }

    @Override
    public int resolveBlockLimit(Island island, @Nullable Player actor, Material material) {
        int base = lookupMapLimit(configSupplier.get().effectiveBlockLimits(), material.name());
        if (base <= 0) {
            return 0;
        }
        return resolveQuota(actor, island, "block." + material.name().toLowerCase(Locale.ROOT), base);
    }

    @Override
    public int resolveEntityLimit(Island island, @Nullable Player actor, EntityType entityType) {
        int base = lookupMapLimit(configSupplier.get().effectiveEntityLimits(), entityType.name());
        if (base <= 0) {
            return 0;
        }
        return resolveQuota(actor, island, "entity." + entityType.name().toLowerCase(Locale.ROOT), base);
    }

    public void invalidatePlayer(UUID playerId) {
        permissionLimits.invalidatePlayer(playerId);
    }

    public void clearCache() {
        permissionLimits.invalidateAll();
    }

    private static int lookupMapLimit(Map<String, Integer> map, String enumName) {
        if (map == null || map.isEmpty()) {
            return 0;
        }
        Integer exact = map.get(enumName);
        if (exact != null) {
            return Math.max(0, exact);
        }
        Integer lower = map.get(enumName.toLowerCase(Locale.ROOT));
        if (lower != null) {
            return Math.max(0, lower);
        }
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(enumName) && entry.getValue() != null) {
                return Math.max(0, entry.getValue());
            }
        }
        return 0;
    }
}
