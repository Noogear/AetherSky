package com.aether.sky.addon.maps;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import org.jetbrains.annotations.Nullable;

/**
 * Configuration record for {@code AS-Maps} BlueMap island boundary marker integration.
 */
@Header({
        "AS-Maps 空岛地图扩展配置",
        "控制 BlueMap 网页地图上的 2D 空岛边界标记与标签样式。"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record MapsConfig(
        @Comment({"检测到 BlueMap 插件时，是否在网页地图上绘制空岛保护边界标记。"})
        @Default("true") boolean blueMapEnabled,

        @Comment({"BlueMap 中空岛标记图层的显示名称。"})
        @Default("AetherSky Islands") String blueMapMarkerSetLabel,

        @Comment({"已命名空岛在 BlueMap 上的标记显示格式（可用占位符：{island} 空岛名、{owner} 岛主名）。"})
        @Default("{island} ({owner})") String mapMarkerLabelTemplate,

        @Comment({"未命名空岛在 BlueMap 上的标记显示格式（可用占位符：{owner} 岛主名）。"})
        @Default("{owner}'s Island") String mapMarkerUntitledTemplate
) {

    public static final MapsConfig DEFAULTS = new MapsConfig(
            true,
            "AetherSky Islands",
            "{island} ({owner})",
            "{owner}'s Island"
    );

    public String effectiveBlueMapMarkerSetLabel() {
        return blueMapMarkerSetLabel != null && !blueMapMarkerSetLabel.isBlank()
                ? blueMapMarkerSetLabel.trim()
                : "AetherSky Islands";
    }

    public String effectiveMapMarkerLabel(@Nullable String islandName, @Nullable String ownerName) {
        String safeOwner = ownerName != null && !ownerName.isBlank() ? ownerName : "Unknown";
        if (islandName != null && !islandName.isBlank()) {
            String tpl = (mapMarkerLabelTemplate != null && !mapMarkerLabelTemplate.isBlank())
                    ? mapMarkerLabelTemplate : "{island} ({owner})";
            return tpl.replace("{island}", islandName.trim()).replace("{owner}", safeOwner);
        }
        String untitled = (mapMarkerUntitledTemplate != null && !mapMarkerUntitledTemplate.isBlank())
                ? mapMarkerUntitledTemplate : "{owner}'s Island";
        return untitled.replace("{owner}", safeOwner);
    }
}
