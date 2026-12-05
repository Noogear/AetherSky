package com.aether.sky.addon.blueprints;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;

/**
 * Configuration for {@code AS-Blueprints} ({@code plugins/AetherSky/addons/AS-blueprints/config.yml}).
 */
@Header({
        "AetherSky AS-Blueprints Addon Configuration",
        "Blueprint bundles, client-side schematic previews, and /asky schem capture settings."
})
public record BlueprintsConfig(
        @Comment("Ignore air blocks by default when testing schematic pastes.")
        @Default("true") boolean defaultIgnoreAir,

        @Comment("Copy entities inside schematics by default when testing schematic pastes.")
        @Default("true") boolean defaultCopyEntities,

        @Comment("Copy biomes inside schematics by default when testing schematic pastes.")
        @Default("true") boolean defaultCopyBiomes,

        @Comment("Default Y-axis rotation in degrees (0, 90, 180, 270) for /asky schem paste.")
        @Default("0") int defaultRotationDegrees,

        @Comment("Maximum blocks allowed per /asky schem save cuboid capture.")
        @Range(min = 1000, max = 20000000)
        @Default("2000000") int maxCaptureBlocks,

        @Comment("Save /asky schem save files into the selected GameModeAddon schematics directory when specified.")
        @Default("true") boolean saveToGameModeDirectory,

        @Comment("Allow players to preview blueprint bundles with 3D models or ghost blocks (/is island preview).")
        @Default("true") boolean previewEnabled,

        @Comment("Duration in seconds before an active blueprint preview ends automatically.")
        @Range(min = 5, max = 600)
        @Default("60") int previewDurationSeconds,

        @Comment("Maximum non-air blocks rendered during a client-side blueprint preview.")
        @Range(min = 100, max = 200000)
        @Default("50000") int previewMaxBlocks,

        @Comment("Render blueprint previews as an in-place 3D scaled BlockDisplay model when AS-Visuals overlay is active.")
        @Default("true") boolean previewUseHologramModel,

        @Comment("Target width/height in blocks for the scaled 3D hologram preview model.")
        @Range(min = 1, max = 16)
        @Default("4") int previewModelTargetSize,

        @Comment("Slowly rotate the 3D hologram preview model around the Y axis.")
        @Default("true") boolean previewModelRotate,

        @Comment("Maximum surface blocks rendered inside a 3D hologram preview model.")
        @Range(min = 50, max = 5000)
        @Default("1200") int previewMaxModelBlocks,

        @Comment("Show particle cuboid outlines during /asky schem selection when overlays are unavailable.")
        @Default("true") boolean selectionParticleEnabled,

        @Comment("Tick interval between selection particle outline refreshes.")
        @Range(min = 5, max = 100)
        @Default("20") int selectionParticleIntervalTicks,

        @Comment("Block material used for 6-face selection wall overlays.")
        @Default("LIGHT_BLUE_STAINED_GLASS") String selectionWallMaterial,

        @Comment("Item material used for /asky schem wand.")
        @Default("GOLDEN_HOE") String selectionWandMaterial,

        @Comment("Dust particle color (hex #RRGGBB) used for schematic cuboid outline edges.")
        @Default("#00B4FF") String selectionEdgeParticleColor,

        @Comment("Dust particle color (hex #RRGGBB) used for schematic origin marker particles.")
        @Default("#55FF55") String selectionOriginParticleColor,

        @Comment("Particle density per block along selection cuboid edges.")
        @Range(min = 0.5, max = 10.0)
        @Default("3.0") double selectionEdgeParticleDensity,

        @Comment("Default blueprint bundle ID applied when creating an island with no explicit blueprint (e.g. first-login auto-create; blank = game mode default).")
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
