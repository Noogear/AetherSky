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
        "AS-Maps Configuration",
        "BlueMap 2D island boundary marker rendering"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record MapsConfig(
        @Comment({"Render island boundaries on BlueMap when BlueMap is installed."})
        @Default("true") boolean blueMapEnabled,

        @Comment({"Marker set display label used on BlueMap."})
        @Default("AetherSky Islands") String blueMapMarkerSetLabel,

        @Comment({"Marker label format for named islands on BlueMap (placeholders: {island}, {owner})."})
        @Default("{island} ({owner})") String mapMarkerLabelTemplate,

        @Comment({"Marker label format for unnamed islands on BlueMap (placeholder: {owner})."})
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
