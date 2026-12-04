package com.aether.sky.addon.limits;

import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.player.PlayerMetaKey;
import org.bukkit.NamespacedKey;

/**
 * Custom settings and player metadata keys contributed by {@code AS-Limits}.
 */
public final class LimitsFlags {

    public static final PlayerMetaKey<Integer> RESET_COUNT =
            PlayerMetaKey.ofInt(new NamespacedKey("as_limits", "reset_count"));

    public static final IslandSetting OFFLINE_REDSTONE =
            IslandSetting.of(new NamespacedKey("as_limits", "offline_redstone"), BuiltInFlagGroups.ENVIRONMENT, true);

    public static final IslandSetting OFFLINE_GROWTH =
            IslandSetting.of(new NamespacedKey("as_limits", "offline_growth"), BuiltInFlagGroups.ENVIRONMENT, true);

    private LimitsFlags() {
    }
}
