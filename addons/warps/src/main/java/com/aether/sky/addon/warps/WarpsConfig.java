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
        "AS-Warps 空岛地标扩展配置",
        "控制空岛私有/公开地标目录、每岛地标数量上限以及创建地标的经济费用。"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record WarpsConfig(
        @Comment({"每座空岛默认允许创建的最大地标数量（可通过权限节点 aethersky.warps.limit.count.<数值> 覆写，0 = 无限制）。"})
        @Range(min = 0, max = 100)
        @Default("3") int maxWarpsPerIsland,

        @Comment({"是否允许玩家将空岛地标公开至全服公共地标目录。"})
        @Default("true") boolean allowPublicWarps,

        @Comment({"新建空岛地标时扣除的经济费用（0.0 = 免费；更新已有地标位置不收费）。"})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double createWarpCost
) {
    public static final WarpsConfig DEFAULTS = new WarpsConfig(3, true, 0.0);

    public WarpsConfig(int maxWarpsPerIsland, boolean allowPublicWarps) {
        this(maxWarpsPerIsland, allowPublicWarps, 0.0);
    }
}
