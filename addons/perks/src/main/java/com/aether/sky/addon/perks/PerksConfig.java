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
        "AS-Perks 空岛特权扩展配置",
        "控制空岛飞行权限与单岛客户端时间/天气锁定特权。"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record PerksConfig(
        @Comment({"开启白昼时间锁定（time_lock_day）时应用的客户端时间刻（范围 0-24000；参考：0 = 日出，6000 = 正午，18000 = 午夜）。"})
        @Range(min = 0, max = 24000)
        @Default("6000") long timeLockDayTicks,

        @Comment({"开启黑夜时间锁定（time_lock_night）时应用的客户端时间刻（范围 0-24000；参考：0 = 日出，6000 = 正午，18000 = 午夜）。"})
        @Range(min = 0, max = 24000)
        @Default("18000") long timeLockNightTicks,

        @Comment({"拥有该权限节点的玩家可在任意空岛内开启飞行，无视岛屿自身飞行权限设置。"})
        @Default(SkyPermissions.BYPASS_FLY) String flyBypassPermission
) {
    public static final PerksConfig DEFAULTS = new PerksConfig(6000L, 18000L, SkyPermissions.BYPASS_FLY);

    public String effectiveFlyBypassPermission() {
        return flyBypassPermission != null && !flyBypassPermission.isBlank()
                ? flyBypassPermission.trim()
                : SkyPermissions.BYPASS_FLY;
    }
}
