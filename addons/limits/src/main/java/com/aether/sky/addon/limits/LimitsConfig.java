package com.aether.sky.addon.limits;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;

import java.util.Map;

/**
 * Configuration record for {@code AS-Limits} block/entity caps, reset quotas, and offline automation throttles.
 */
@Header({
        "AS-Limits Configuration",
        "Per-island block/entity limits, player reset quotas, and offline redstone/growth guards"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record LimitsConfig(
        @Comment({"Maximum island resets allowed per player (0 = unlimited)."})
        @Range(min = 0, max = 1000)
        @Default("0") int maxResets,

        @Comment({"Seconds of player inactivity before being treated as AFK for offline-redstone/growth guards (0 = online-only)."})
        @Range(min = 0, max = 86400)
        @Default("300") int afkIdleSeconds,

        @Comment({"Count stacked entities (e.g. RoseStacker) by their real stack size when enforcing island entity limits."})
        @Default("true") boolean countStackedEntities,

        @Comment({"Maximum non-player entities allowed per island (0 disables cap)."})
        @Range(min = 0, max = 10000)
        @Default("0") int maxEntitiesPerIsland,

        @Comment({"Per-material block caps per island (e.g. HOPPER: 32, SPAWNER: 16, OBSERVER: 64). 0 or absent disables cap."})
        Map<String, Integer> blockLimits,

        @Comment({"Per-entity-type caps per island (e.g. VILLAGER: 20, ARMOR_STAND: 16). 0 or absent disables cap."})
        Map<String, Integer> entityLimits
) {

    public static final LimitsConfig DEFAULTS = new LimitsConfig(0, 300, true, 0, Map.of(), Map.of());

    public Map<String, Integer> effectiveBlockLimits() {
        return blockLimits != null ? blockLimits : Map.of();
    }

    public Map<String, Integer> effectiveEntityLimits() {
        return entityLimits != null ? entityLimits : Map.of();
    }
}
