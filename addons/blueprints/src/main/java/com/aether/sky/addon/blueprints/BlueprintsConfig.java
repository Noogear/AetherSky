package com.aether.sky.addon.blueprints;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;

/**
 * Configuration for {@code AS-Blueprints} ({@code plugins/AetherSky/addons/AS-blueprints/config.yml}).
 */
@Header({
        "AetherSky AS-Blueprints 蓝图与结构管理配置",
        "控制开局蓝图包预览、3D 微缩模型展示以及管理员 /asky schem 选区保存与粘贴行为。"
})
public record BlueprintsConfig(
        @Comment("使用测试粘贴命令时，默认是否忽略结构中的空气方块。")
        @Default("true") boolean defaultIgnoreAir,

        @Comment("使用测试粘贴命令时，默认是否复制结构中的实体。")
        @Default("true") boolean defaultCopyEntities,

        @Comment("使用测试粘贴命令时，默认是否复制结构中的生物群系数据。")
        @Default("true") boolean defaultCopyBiomes,

        @Comment("执行 /asky schem paste 时的默认水平旋转角度（0、90、180、270）。")
        @Default("0") int defaultRotationDegrees,

        @Comment("单次执行 /asky schem save 选区导出允许的最大方块总数。")
        @Range(min = 1000, max = 20000000)
        @Default("2000000") int maxCaptureBlocks,

        @Comment("执行 /asky schem save 并指定玩法模式时，是否直接保存到对应玩法扩展的 schematics/ 目录。")
        @Default("true") boolean saveToGameModeDirectory,

        @Comment("是否允许玩家预览空岛蓝图外观（/is island preview）。")
        @Default("true") boolean previewEnabled,

        @Comment("蓝图预览自动结束前的持续时长（秒）。")
        @Range(min = 5, max = 600)
        @Default("60") int previewDurationSeconds,

        @Comment("预览蓝图时允许渲染的最大非空气方块数量。")
        @Range(min = 100, max = 200000)
        @Default("50000") int previewMaxBlocks,

        @Comment("同时启用 AS-Visuals 与 PacketEvents 时，优先以原地缩放的 3D 微缩模型展示蓝图预览（未启用时自动回退为虚影预览）。")
        @Default("true") boolean previewUseHologramModel,

        @Comment("3D 微缩模型预览的目标展示尺寸（宽/高，单位：格）。")
        @Range(min = 1, max = 16)
        @Default("4") int previewModelTargetSize,

        @Comment("3D 微缩模型预览是否绕竖轴缓慢旋转展示。")
        @Default("true") boolean previewModelRotate,

        @Comment("单个 3D 微缩模型预览最多渲染的表面方块数量。")
        @Range(min = 50, max = 5000)
        @Default("1200") int previewMaxModelBlocks,

        @Comment("当 AS-Visuals 与 PacketEvents 未启用时，/asky schem 选区是否使用粒子边框轮廓展示。")
        @Default("true") boolean selectionParticleEnabled,

        @Comment("选区粒子边框轮廓的刷新间隔（tick，20 tick = 1 秒）。")
        @Range(min = 5, max = 100)
        @Default("20") int selectionParticleIntervalTicks,

        @Comment("启用 AS-Visuals 与 PacketEvents 时，选区六面半透明边界墙使用的原版方块材质名。")
        @Default("LIGHT_BLUE_STAINED_GLASS") String selectionWallMaterial,

        @Comment("管理员 /asky schem wand 选区工具使用的原版物品材质名。")
        @Default("GOLDEN_HOE") String selectionWandMaterial,

        @Comment("选区边框粒子颜色（十六进制 #RRGGBB 格式）。")
        @Default("#00B4FF") String selectionEdgeParticleColor,

        @Comment("选区原点锚点标记粒子颜色（十六进制 #RRGGBB 格式）。")
        @Default("#55FF55") String selectionOriginParticleColor,

        @Comment("选区每格边长上绘制的粒子密度。")
        @Range(min = 0.5, max = 10.0)
        @Default("3.0") double selectionEdgeParticleDensity,

        @Comment("未显式指定蓝图建岛时（如核心开启 player-lifecycle.create-island-on-first-login 首次进服自动建岛）默认使用的蓝图包 ID；留空使用玩法默认蓝图。")
        @Default("") String firstLoginDefaultBlueprint
) {
    public static final BlueprintsConfig DEFAULTS = new BlueprintsConfig(
            true, true, true, 0,
            2_000_000, true,
            true, 60, 50_000, true, 4, true, 1200,
            true, 20, "LIGHT_BLUE_STAINED_GLASS", "GOLDEN_HOE",
            "#00B4FF", "#55FF55", 3.0, ""
    );
}
