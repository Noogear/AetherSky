package com.aether.sky.addon.ui;

import com.aether.runtime.PaperMaterials;
import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import org.bukkit.Material;

/**
 * Configuration for {@code AS-UI} ({@code plugins/AetherSky/addons/AS-ui/config.yml}).
 */
@Header({
        "AetherSky AS-UI 空岛图形界面扩展配置",
        "控制空岛控制面板菜单显示格式、保护边长可视化预览与二次确认交互方式。"
})
public record UiConfig(
        @Comment("菜单内金额与数字的显示格式（例如 #,##0.##）。")
        @Default("#,##0.##")
        String numberFormat,

        @Comment("在创建/重置空岛的蓝图选择菜单中是否显示蓝图费用说明。")
        @Default("true")
        boolean showBlueprintCostInLore,

        @Comment("在蓝图选择菜单中是否显示“右键预览蓝图”的操作提示。")
        @Default("true")
        boolean showBlueprintPreviewHint,

        @Comment("调整保护边长预览新范围框时，相对玩家脚下的最小垂直偏移量（单位：格）。")
        @Range(min = -64, max = 0)
        @Default("-2")
        int sizePreviewMinOffsetY,

        @Comment("调整保护边长预览新范围框时，相对玩家脚下的最大垂直偏移量（单位：格）。")
        @Range(min = 1, max = 128)
        @Default("8")
        int sizePreviewMaxOffsetY,

        @Comment("保护边长可视化范围预览的持续时长（tick，20 tick = 1 秒）。")
        @Range(min = 20, max = 600)
        @Default("100")
        int sizePreviewDurationTicks,

        @Comment("保护边长可视化范围预览所使用的原版方块材质名。")
        @Default("LIME_STAINED_GLASS")
        String sizePreviewMaterial,

        @Comment("在临时协助者（Coop）菜单中点击续期时，默认单次延长的时长（分钟）。")
        @Range(min = 1, max = 1440)
        @Default("30")
        int coopQuickExtendMinutes,

        @Comment("菜单二次确认与按钮交互设置。")
        Interaction ui
) {
    public record Interaction(
            @Comment("菜单内二次点击确认按钮的超时时间（秒）。")
            @Range(min = 1, max = 30)
            @Default("5")
            int slotStateTimeoutSeconds
    ) {
        private static final Interaction DEFAULTS = new Interaction(5);
    }

    public UiConfig {
        ui = ui != null ? ui : Interaction.DEFAULTS;
    }

    public static final UiConfig DEFAULTS = new UiConfig(
            "#,##0.##", true, true, -2, 8, 100, "LIME_STAINED_GLASS", 30, Interaction.DEFAULTS
    );

    public String effectiveNumberFormat() {
        return numberFormat != null && !numberFormat.isBlank() ? numberFormat : "#,##0.##";
    }

    public Material effectiveSizePreviewMaterial() {
        if (sizePreviewMaterial == null || sizePreviewMaterial.isBlank()) {
            return Material.LIME_STAINED_GLASS;
        }
        Material m = PaperMaterials.find(sizePreviewMaterial.trim());
        return m != null ? m : Material.LIME_STAINED_GLASS;
    }
}
