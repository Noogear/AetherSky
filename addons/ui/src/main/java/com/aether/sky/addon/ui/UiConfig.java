package com.aether.sky.addon.ui;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import org.bukkit.Material;

/**
 * Configuration for {@code AS-UI} ({@code plugins/AetherSky/addons/AS-ui/config.yml}).
 */
@Header({
        "AetherSky AS-UI Addon Configuration",
        "Declarative chests, Paper 1.21.7+ Native Dialogs, and action hint previews."
})
public record UiConfig(
        @Comment("Prefer Paper 1.21.7+ Native Dialogs for text inputs and confirmations when user mode is AUTO")
        @Default("true")
        boolean preferDialog,

        @Comment("Currency/number decimal pattern (e.g. #,##0.##)")
        @Default("#,##0.##")
        String numberFormat,

        @Comment("Show monetary cost lines in blueprint selection menus")
        @Default("true")
        boolean showBlueprintCostInLore,

        @Comment("Show right-click preview hint lines in blueprint selection menus")
        @Default("true")
        boolean showBlueprintPreviewHint,

        @Comment("Min Y offset relative to player when previewing updated protection radius cuboid")
        @Range(min = -64, max = 0)
        @Default("-2")
        int radiusPreviewMinOffsetY,

        @Comment("Max Y offset relative to player when previewing updated protection radius cuboid")
        @Range(min = 1, max = 128)
        @Default("8")
        int radiusPreviewMaxOffsetY,

        @Comment("Duration (ticks) for protection radius visual preview cuboid")
        @Range(min = 20, max = 600)
        @Default("100")
        int radiusPreviewDurationTicks,

        @Comment("Block material displayed for protection radius cuboid previews")
        @Default("LIME_STAINED_GLASS")
        String radiusPreviewMaterial,

        @Comment("Default duration (minutes) added when clicking extend-coop in the GUI")
        @Range(min = 1, max = 1440)
        @Default("30")
        int coopQuickExtendMinutes
) {
    public static final UiConfig DEFAULTS = new UiConfig(
            true, "#,##0.##", true, true, -2, 8, 100, "LIME_STAINED_GLASS", 30
    );

    public String effectiveNumberFormat() {
        return numberFormat != null && !numberFormat.isBlank() ? numberFormat : "#,##0.##";
    }

    public Material effectiveRadiusPreviewMaterial() {
        if (radiusPreviewMaterial == null || radiusPreviewMaterial.isBlank()) {
            return Material.LIME_STAINED_GLASS;
        }
        Material m = Material.matchMaterial(radiusPreviewMaterial.trim());
        return m != null ? m : Material.LIME_STAINED_GLASS;
    }
}
