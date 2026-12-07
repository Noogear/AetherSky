package com.aether.sky.api.limit;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves effective per-player and per-island quotas by combining base configuration,
 * addon-scoped permission nodes ({@code aethersky.<addon>.limit.<quotaKey>.<amount>}),
 * and modifier SPI bonuses ({@code <addon>.limit.<quotaKey>}).
 */
@FunctionalInterface
public interface QuotaResolver {

    QuotaResolver NOOP = (player, island, addon, quotaKey, defaultValue) -> defaultValue;

    /**
     * Resolves an integer quota for the specified addon namespace (e.g. {@code ("skyblock", "resets")},
     * {@code ("warps", "count")}, {@code ("visuals", "holograms")}, {@code ("bank", "capacity")}).
     * Returning {@code <= 0} indicates unlimited when the caller treats zero as disabled.
     */
    int resolveQuota(@Nullable Player player, @Nullable Island island, String addon, String quotaKey, int defaultValue);
}
