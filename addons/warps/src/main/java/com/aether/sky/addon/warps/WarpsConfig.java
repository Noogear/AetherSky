package com.aether.sky.addon.warps;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Warps} island and public warps.
 */
@Header({
        "AS-Warps Configuration",
        "Island warps, public warp directory, and per-island warp quotas"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record WarpsConfig(
        @Comment({"Default maximum warps per island (overrideable via aethersky.limit.warps.<n>, 0 = unlimited)."})
        @Range(min = 0, max = 100)
        @Default("3") int maxWarpsPerIsland,

        @Comment({"Allow players to publish island warps to the cross-island public directory."})
        @Default("true") boolean allowPublicWarps
) {
    public static final WarpsConfig DEFAULTS = new WarpsConfig(3, true);
}
