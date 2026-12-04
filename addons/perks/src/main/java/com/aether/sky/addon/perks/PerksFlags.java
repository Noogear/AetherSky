package com.aether.sky.addon.perks;

import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.player.PlayerMetaKey;
import org.bukkit.NamespacedKey;

/**
 * Custom permissions, settings, and player metadata keys contributed by {@code AS-Perks}.
 */
public final class PerksFlags {

    public static final PlayerMetaKey<Boolean> FLY_ENABLED =
            PlayerMetaKey.ofBoolean(new NamespacedKey("as_perks", "fly_enabled"));

    public static final IslandPermission ISLAND_FLY =
            IslandPermission.of(new NamespacedKey("as_perks", "island_fly"), BuiltInFlagGroups.MOVEMENT_ITEMS, false, true);

    public static final IslandSetting TIME_LOCK_DAY =
            IslandSetting.of(new NamespacedKey("as_perks", "time_lock_day"), BuiltInFlagGroups.ENVIRONMENT, false);

    public static final IslandSetting TIME_LOCK_NIGHT =
            IslandSetting.of(new NamespacedKey("as_perks", "time_lock_night"), BuiltInFlagGroups.ENVIRONMENT, false);

    public static final IslandSetting WEATHER_LOCK_CLEAR =
            IslandSetting.of(new NamespacedKey("as_perks", "weather_lock_clear"), BuiltInFlagGroups.ENVIRONMENT, false);

    public static final IslandSetting WEATHER_LOCK_RAIN =
            IslandSetting.of(new NamespacedKey("as_perks", "weather_lock_rain"), BuiltInFlagGroups.ENVIRONMENT, false);

    private PerksFlags() {
    }
}
