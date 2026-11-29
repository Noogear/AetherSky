package com.aether.sky.core.limit;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.spi.IslandModifierService;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Permission-driven and modifier-aware quota resolver.
 * Supports nodes of the form {@code aethersky.limit.<quotaKey>.<number>},
 * {@code aethersky.limit.block.<material>.<number>}, and {@code aethersky.limit.entity.<type>.<number>}.
 */
public final class QuotaResolverImpl implements QuotaResolver {

    public static final String PERMISSION_PREFIX = "aethersky.limit.";

    private final Supplier<CoreConfig.LimitsSection> limitsConfig;
    private final IslandModifierService modifiers;

    public QuotaResolverImpl(
            Supplier<CoreConfig.LimitsSection> limitsConfig,
            IslandModifierService modifiers
    ) {
        this.limitsConfig = limitsConfig;
        this.modifiers = modifiers;
    }

    @Override
    public int resolveQuota(@Nullable Player player, @Nullable Island island, String quotaKey, int defaultValue) {
        String key = quotaKey.toLowerCase(Locale.ROOT);
        int resolved = defaultValue;
        if (player != null) {
            int permMax = highestPermissionInt(player, PERMISSION_PREFIX + key + ".");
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
        int base = lookupMapLimit(limitsConfig.get().effectiveBlockLimits(), material.name());
        if (base <= 0) {
            return 0;
        }
        return resolveQuota(actor, island, "block." + material.name().toLowerCase(Locale.ROOT), base);
    }

    @Override
    public int resolveEntityLimit(Island island, @Nullable Player actor, EntityType entityType) {
        CoreConfig.LimitsSection cfg = limitsConfig.get();
        int base = lookupMapLimit(cfg.effectiveEntityLimits(), entityType.name());
        if (base <= 0) {
            return 0;
        }
        String key = "entity." + entityType.name().toLowerCase(Locale.ROOT);
        return resolveQuota(actor, island, key, base);
    }

    public static int highestPermissionInt(Player player, String prefix) {
        String normPrefix = prefix.toLowerCase(Locale.ROOT);
        int highest = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) {
                continue;
            }
            String perm = info.getPermission().toLowerCase(Locale.ROOT);
            if (!perm.startsWith(normPrefix)) {
                continue;
            }
            String suffix = perm.substring(normPrefix.length());
            try {
                int parsed = Integer.parseInt(suffix);
                if (parsed > highest) {
                    highest = parsed;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return highest;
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
