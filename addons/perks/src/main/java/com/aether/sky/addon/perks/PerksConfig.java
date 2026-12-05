package com.aether.sky.addon.perks;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Perks} island flight and client time/weather lock perks.
 */
@Header({
        "AS-Perks Configuration",
        "Island flight toggle and per-island client time/weather locks"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record PerksConfig(
        @Comment({"Client time ticks applied when time_lock_day setting is enabled (0-24000, default 6000)."})
        @Range(min = 0, max = 24000)
        @Default("6000") long timeLockDayTicks,

        @Comment({"Client time ticks applied when time_lock_night setting is enabled (0-24000, default 18000)."})
        @Range(min = 0, max = 24000)
        @Default("18000") long timeLockNightTicks,

        @Comment({"Permission node allowing players to fly inside islands regardless of island permission."})
        @Default(SkyPermissions.BYPASS_FLY) String flyBypassPermission
) {
    public static final PerksConfig DEFAULTS = new PerksConfig(6000L, 18000L, SkyPermissions.BYPASS_FLY);

    public String effectiveFlyBypassPermission() {
        return flyBypassPermission != null && !flyBypassPermission.isBlank()
                ? flyBypassPermission.trim()
                : SkyPermissions.BYPASS_FLY;
    }
}
