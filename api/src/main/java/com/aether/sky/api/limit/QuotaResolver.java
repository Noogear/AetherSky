package com.aether.sky.api.limit;

import com.aether.sky.api.island.Island;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves effective per-player and per-island quotas by combining base configuration,
 * permission nodes (e.g. {@code aethersky.limit.<quota>.<amount>}), and modifier SPI bonuses.
 */
public interface QuotaResolver {

    QuotaResolver NOOP = new QuotaResolver() {
        @Override
        public int resolveQuota(@Nullable Player player, @Nullable Island island, String quotaKey, int defaultValue) {
            return defaultValue;
        }

        @Override
        public int resolveBlockLimit(Island island, @Nullable Player actor, Material material) {
            return 0;
        }

        @Override
        public int resolveEntityLimit(Island island, @Nullable Player actor, EntityType entityType) {
            return 0;
        }
    };

    /**
     * Resolves an integer quota such as {@code members}, {@code warps}, {@code homes}, or {@code size-chunks}.
     * Returning {@code <= 0} indicates unlimited when the caller treats zero as disabled.
     */
    int resolveQuota(@Nullable Player player, @Nullable Island island, String quotaKey, int defaultValue);

    /**
     * Resolves the effective maximum count for a block {@link Material} on an island ({@code 0} = unlimited).
     */
    int resolveBlockLimit(Island island, @Nullable Player actor, Material material);

    /**
     * Resolves the effective maximum count for an {@link EntityType} on an island ({@code 0} = unlimited).
     */
    int resolveEntityLimit(Island island, @Nullable Player actor, EntityType entityType);
}
