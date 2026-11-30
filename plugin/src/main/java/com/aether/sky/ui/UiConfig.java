package com.aether.sky.ui;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import org.bukkit.Material;
import org.bukkit.block.Biome;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Configuration model for {@code ui.yml}, controlling global AetherSky Sparrow-UI defaults.
 * Per-menu layouts, titles, and icons are defined declaratively in {@code menus/*.yml}.
 */
@Header({
        "AetherSky GUI Configuration (ui.yml)",
        "Global filler defaults, curated biomes, and blueprint display options.",
        "Individual menu layouts and icons are configured in menus/*.yml."
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record UiConfig(
        @Comment("Primary border filler material used around Sparrow-UI chest menus.")
        @Default("GRAY_STAINED_GLASS_PANE") Material fillerMaterial,

        @Comment("Secondary filler material used for headers and dividers in menus.")
        @Default("BLACK_STAINED_GLASS_PANE") Material secondaryFillerMaterial,

        @Comment({
                "6-row (9 chars per row) fallback layout pattern for the main /is panel.",
                "Keys: H=home/homes, M=members, P=perms, S=settings, W=warps, B=border, G=biome,",
                "O=coops, V=visitors, X=banlist, F=fly, N=rename/desc, T=templates, D=radius, R=reset, C=close."
        })
        List<String> mainPanelLayout,

        @Comment("Material mapping for main panel buttons keyed by name.")
        Map<String, Material> mainPanelIcons,

        @Comment("Ordered list of biome keys (e.g. plains, cherry_grove) displayed in /is biome.")
        List<String> curatedBiomes,

        @Comment("Optional Material overrides per biome key (e.g. PLAINS: GRASS_BLOCK) in /is biome.")
        Map<String, Material> biomeIcons,

        @Comment("Whether the /is create blueprint GUI displays Vault cost in item lore.")
        @Default("true") boolean showBlueprintCostInLore,

        @Comment("Whether the /is create blueprint GUI shows a right-click preview hint in item lore.")
        @Default("true") boolean showBlueprintPreviewHint
) {

    public static final UiConfig DEFAULTS = new UiConfig(
            Material.GRAY_STAINED_GLASS_PANE,
            Material.BLACK_STAINED_GLASS_PANE,
            defaultMainLayout(),
            Map.ofEntries(
                    Map.entry("home", Material.COMPASS),
                    Map.entry("homes", Material.RED_BED),
                    Map.entry("members", Material.PLAYER_HEAD),
                    Map.entry("perms", Material.WRITABLE_BOOK),
                    Map.entry("settings", Material.COMPARATOR),
                    Map.entry("warps", Material.ENDER_PEARL),
                    Map.entry("border", Material.BEACON),
                    Map.entry("biome", Material.GRASS_BLOCK),
                    Map.entry("coops", Material.CLOCK),
                    Map.entry("visitors", Material.SPYGLASS),
                    Map.entry("banlist", Material.BARRIER),
                    Map.entry("fly", Material.FEATHER),
                    Map.entry("rename", Material.NAME_TAG),
                    Map.entry("templates", Material.BOOKSHELF),
                    Map.entry("radius", Material.PISTON),
                    Map.entry("reset", Material.TNT),
                    Map.entry("close", Material.BARRIER)
            ),
            List.of(
                    "plains",
                    "forest",
                    "taiga",
                    "jungle",
                    "savanna",
                    "desert",
                    "snowy_plains",
                    "swamp",
                    "mushroom_fields",
                    "cherry_grove",
                    "meadow",
                    "beach",
                    "river",
                    "deep_ocean",
                    "nether_wastes",
                    "the_end"
            ),
            Map.ofEntries(
                    Map.entry("PLAINS", Material.GRASS_BLOCK),
                    Map.entry("FOREST", Material.OAK_SAPLING),
                    Map.entry("TAIGA", Material.SPRUCE_SAPLING),
                    Map.entry("JUNGLE", Material.JUNGLE_SAPLING),
                    Map.entry("SAVANNA", Material.ACACIA_SAPLING),
                    Map.entry("DESERT", Material.SAND),
                    Map.entry("SNOWY_PLAINS", Material.SNOW_BLOCK),
                    Map.entry("SWAMP", Material.MANGROVE_PROPAGULE),
                    Map.entry("MUSHROOM_FIELDS", Material.MYCELIUM),
                    Map.entry("CHERRY_GROVE", Material.CHERRY_SAPLING),
                    Map.entry("MEADOW", Material.DANDELION),
                    Map.entry("BEACH", Material.SANDSTONE),
                    Map.entry("RIVER", Material.CLAY),
                    Map.entry("DEEP_OCEAN", Material.PRISMARINE),
                    Map.entry("NETHER_WASTES", Material.NETHERRACK),
                    Map.entry("THE_END", Material.END_STONE)
            ),
            true,
            true
    );

    public UiConfig {
        if (fillerMaterial == null) fillerMaterial = Material.GRAY_STAINED_GLASS_PANE;
        if (secondaryFillerMaterial == null) secondaryFillerMaterial = Material.BLACK_STAINED_GLASS_PANE;
        if (mainPanelLayout == null || mainPanelLayout.isEmpty()) mainPanelLayout = DEFAULTS.mainPanelLayout;
        if (mainPanelIcons == null || mainPanelIcons.isEmpty()) mainPanelIcons = DEFAULTS.mainPanelIcons;
        if (curatedBiomes == null || curatedBiomes.isEmpty()) curatedBiomes = DEFAULTS.curatedBiomes;
        if (biomeIcons == null) biomeIcons = DEFAULTS.biomeIcons;
    }

    public Material icon(String key, Material fallback) {
        Material m = mainPanelIcons.get(key);
        return m != null ? m : fallback;
    }

    public Material biomeIcon(Biome biome) {
        if (biome == null) return Material.GRASS_BLOCK;
        Material custom = biomeIcons.get(biome.getKey().getKey().toUpperCase(Locale.ROOT));
        if (custom != null) return custom;
        custom = biomeIcons.get(biome.getKey().getKey());
        return custom != null ? custom : Material.GRASS_BLOCK;
    }

    public static List<String> defaultMainLayout() {
        return List.of(
                "#########",
                "#H.M.P.S#",
                "#W.B.G.O#",
                "#V.X.F.N#",
                "#.T.D.R.#",
                "####C####"
        );
    }
}
