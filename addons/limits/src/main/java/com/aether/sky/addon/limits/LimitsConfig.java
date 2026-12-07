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
        "AS-Limits 空岛限额与离线保护配置",
        "控制单岛方块/实体数量上限、玩家重置次数配额以及离线红石与作物生长限流。"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record LimitsConfig(
        @Comment({"每名玩家允许重置空岛的最大次数（0 = 无限制）。"})
        @Range(min = 0, max = 1000)
        @Default("0") int maxResets,

        @Comment({"玩家无操作多少秒后视为挂机（AFK），以触发离线红石/生长保护限流（0 = 仅判断在线与否）。"})
        @Range(min = 0, max = 86400)
        @Default("300") int afkIdleSeconds,

        @Comment({"检查实体数量上限时，是否按堆叠实体插件（如 RoseStacker）的实际堆叠总数计数。"})
        @Default("true") boolean countStackedEntities,

        @Comment({"每座空岛允许存在的非玩家实体总数上限（0 表示不限制）。"})
        @Range(min = 0, max = 10000)
        @Default("0") int maxEntitiesPerIsland,

        @Comment({"单岛按原版方块材质名的放置上限（例如 HOPPER: 32、SPAWNER: 16、OBSERVER: 64；设为 0 或未列出表示不限制）。"})
        Map<String, Integer> blockLimits,

        @Comment({"单岛按原版实体类型的数量上限（例如 VILLAGER: 20、ARMOR_STAND: 16；设为 0 或未列出表示不限制）。"})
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
