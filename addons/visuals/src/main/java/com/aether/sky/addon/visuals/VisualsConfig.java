package com.aether.sky.addon.visuals;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import com.aether.config.paper.PaperCodecs;
import com.aether.hologram.HologramDisplayOptions;

import java.util.Locale;

/**
 * Configuration record for {@code AS-Visuals} PacketEvents holograms, NPCs, borders, and display overlays.
 */
@Header({
        "AS-Visuals 空岛视觉扩展配置",
        "控制空岛全息文字、岛屿向导 NPC、客户端边界提示与 3D 蓝图/选区预览（需配合 PacketEvents 使用）。"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record VisualsConfig(
        @Comment({"是否启用空岛悬浮全息文字功能（需安装 PacketEvents）。"})
        @Default("true") boolean hologramsEnabled,

        @Comment({"每座空岛允许玩家自定义创建的全息文字数量上限（可通过权限节点 aethersky.visuals.limit.holograms.<数值> 覆写）。"})
        @Range(min = 0, max = 100)
        @Default("5") int maxHologramsPerIsland,

        @Comment({"空岛全息文字的客户端可视距离（格）。"})
        @Range(min = 8, max = 128)
        @Default("48.0") double hologramViewDistance,

        @Comment({"包含动态 PlaceholderAPI 变量的空岛全息文字定时刷新间隔（tick，20 tick = 1 秒；0 表示关闭定时刷新）。"})
        @Range(min = 0, max = 1200)
        @Default("20") int hologramPlaceholderRefreshTicks,

        @Comment({"通过指令创建多行全息文字时使用的换行分隔符。"})
        @Default("|") String hologramLineDelimiter,

        @Comment({"是否启用空岛 NPC 功能（需安装 PacketEvents）。"})
        @Default("true") boolean npcsEnabled,

        @Comment({"每座空岛允许玩家自定义创建的 NPC 数量上限（可通过权限节点 aethersky.visuals.limit.npcs.<数值> 覆写）。"})
        @Range(min = 0, max = 50)
        @Default("3") int maxNpcsPerIsland,

        @Comment({"空岛 NPC 的客户端可视距离（格）。"})
        @Range(min = 8, max = 128)
        @Default("48.0") double npcViewDistance,

        @Comment({"玩家右键点击未单独指定指令的 NPC 时默认执行的玩家指令（不带斜杠，例如 is）。"})
        @Default("is") String npcDefaultClickCommand,

        @Comment({"启用 PacketEvents 时，是否在新创建的空岛上自动生成一个默认向导 NPC。"})
        @Default("false") boolean defaultIslandNpcEnabled,

        @Comment({"新建空岛默认向导 NPC 头顶显示的自定义名称（支持 MiniMessage 格式）。"})
        @Default("<gold><bold>Island Guide</bold></gold>") String defaultIslandNpcName,
        @Comment({"新建空岛默认向导 NPC 的玩家皮肤名（留空则使用岛主皮肤或默认生物外观）。"})
        @Default("") String defaultIslandNpcSkin,
        @Comment({"新建空岛默认向导 NPC 相对空岛中心锚点的 X 轴偏移（格）。"})
        @Default("2.5") double defaultIslandNpcOffsetX,
        @Comment({"新建空岛默认向导 NPC 相对空岛中心锚点的 Y 轴高度偏移（格）。"})
        @Default("1.0") double defaultIslandNpcOffsetY,
        @Comment({"新建空岛默认向导 NPC 相对空岛中心锚点的 Z 轴偏移（格）。"})
        @Default("0.5") double defaultIslandNpcOffsetZ,
        @Comment({"玩家点击新建空岛默认向导 NPC 时执行的玩家指令（不带斜杠，例如 is）。"})
        @Default("is") String defaultIslandNpcCommand,

        @Comment({"当 NPC 未配置玩家皮肤时回退生成的原版实体类型名（例如 VILLAGER、WANDERING_TRADER、ALLAY）。"})
        @Default("VILLAGER") String npcDefaultEntityType,

        @Comment({"玩家执行 /is island npc spawn 且未指定皮肤时的默认外观策略：OWNER（使用岛主皮肤）或 NONE（使用上方默认生物类型）。"})
        @Default("OWNER") String npcDefaultSkinMode,

        @Comment({"全息文字朝向模式：FIXED（固定朝向）、VERTICAL（仅水平跟随玩家）、HORIZONTAL（仅垂直跟随）或 CENTER（始终正对玩家）。"})
        @Default("CENTER") String hologramBillboard,

        @Comment({"全息文字背景颜色：支持 ARGB 十六进制色值（如 #40000000）、transparent（完全透明）或 default（原版默认黑底）。"})
        @Default("#40000000") String hologramBackgroundColor,

        @Comment({"全息文字不透明度（默认 -1 表示完全不透明/系统默认；取值范围 -128 ~ 127，对应 0~255 的有符号字节透明度值）。"})
        @Range(min = -128, max = 127)
        @Default("-1") byte hologramTextOpacity,

        @Comment({"全息文字单行最大渲染宽度（像素，超出后自动换行）。"})
        @Range(min = 40, max = 512)
        @Default("220") int hologramLineWidth,

        @Comment({"全息文字是否渲染文字阴影。"})
        @Default("true") boolean hologramShadow,
        @Comment({"全息文字是否允许隔墙透视可见。"})
        @Default("false") boolean hologramSeeThrough,

        @Comment({"全息文字的整体显示缩放倍率（1.0 为原版标准大小）。"})
        @Range(min = 0.1, max = 5.0)
        @Default("1.0") float hologramScale,

        @Comment({"全息文字移动或更新时的平滑插值过渡时长（tick，0 表示立即切换）。"})
        @Range(min = 0, max = 20)
        @Default("2") int hologramInterpolationDuration,

        @Comment({"客户端世界边界红屏预警距离（格，0 为关闭；启用 AS-Visuals + PacketEvents 时将覆盖核心 config.yml 中的同名设置）。"})
        @Range(min = 0, max = 64)
        @Default("0") int borderWarningDistance,

        @Comment({"客户端世界边界红屏预警时间（秒，0 为关闭；启用 AS-Visuals + PacketEvents 时将覆盖核心 config.yml 中的同名设置）。"})
        @Range(min = 0, max = 300)
        @Default("0") int borderWarningTime
) {

    public static final VisualsConfig DEFAULTS = new VisualsConfig(
            true, 5, 48.0, 20, "|",
            true, 3, 48.0, "is",
            false, "<gold><bold>Island Guide</bold></gold>", "", 2.5, 1.0, 0.5, "is",
            "VILLAGER", "OWNER", "CENTER", "#40000000", (byte) -1, 220, true, false, 1.0f, 2,
            0, 0
    );

    public String effectiveHologramLineDelimiter() {
        return hologramLineDelimiter != null && !hologramLineDelimiter.isEmpty() ? hologramLineDelimiter : "|";
    }

    public HologramDisplayOptions toHologramDisplayOptions() {
        byte billboard = switch (hologramBillboard != null ? hologramBillboard.trim().toUpperCase(Locale.ROOT) : "CENTER") {
            case "FIXED" -> (byte) 0;
            case "VERTICAL" -> (byte) 1;
            case "HORIZONTAL" -> (byte) 2;
            default -> (byte) 3;
        };
        int bgArgb = PaperCodecs.decodeArgbColor(hologramBackgroundColor, HologramDisplayOptions.DEFAULT_BACKGROUND);
        boolean useDefaultBg = hologramBackgroundColor != null && hologramBackgroundColor.trim().equalsIgnoreCase("default");
        float s = Float.isFinite(hologramScale) ? Math.max(0.1f, hologramScale) : 1.0f;
        int width = Math.max(40, Math.min(512, hologramLineWidth));
        int interp = Math.max(0, Math.min(20, hologramInterpolationDuration));
        return new HologramDisplayOptions(
                billboard, s, s, s, width, bgArgb, hologramTextOpacity,
                hologramShadow, hologramSeeThrough, useDefaultBg, (byte) 0,
                1.0f, HologramDisplayOptions.FULL_BRIGHT, interp, interp
        );
    }
}
