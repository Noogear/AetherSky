package com.aether.sky.ui;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Configuration model for {@code ui.yml}, controlling AetherSky Sparrow-UI chest menus.
 */
@Header({
        "AetherSky GUI Configuration (ui.yml)",
        "Customize menu layouts, icons, filler materials, curated biomes, and blueprint display options."
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record UiConfig(
        @Comment("Primary border filler material used around Sparrow-UI chest menus.")
        @Default("GRAY_STAINED_GLASS_PANE") Material fillerMaterial,

        @Comment("Secondary filler material used for headers and dividers in menus.")
        @Default("BLACK_STAINED_GLASS_PANE") Material secondaryFillerMaterial,

        @Comment({
                "6-row (9 chars per row) layout pattern for the main /is panel.",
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
        @Default("true") boolean showBlueprintPreviewHint,

        @Comment("Declarative per-menu customization: title (MiniMessage), layout (9-char rows), and items (material, amount, name, lore, glow, hideTooltip, itemModel, customModelData, head, color, itemFlags, clickSound). Leave title/name/lore null to use active lang file.")
        Map<String, MenuConfig> menus
) {

    public UiConfig(
            Material fillerMaterial,
            Material secondaryFillerMaterial,
            List<String> mainPanelLayout,
            Map<String, Material> mainPanelIcons,
            List<String> curatedBiomes,
            Map<String, Material> biomeIcons,
            boolean showBlueprintCostInLore,
            boolean showBlueprintPreviewHint
    ) {
        this(fillerMaterial, secondaryFillerMaterial, mainPanelLayout, mainPanelIcons,
                curatedBiomes, biomeIcons, showBlueprintCostInLore, showBlueprintPreviewHint, defaultMenus());
    }
    public static final UiConfig DEFAULTS = new UiConfig(
            Material.GRAY_STAINED_GLASS_PANE,
            Material.BLACK_STAINED_GLASS_PANE,
            List.of(
                    "#########",
                    "#H.M.P.S#",
                    "#W.B.G.O#",
                    "#V.X.F.N#",
                    "#.T.D.R.#",
                    "####C####"
            ),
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
            true,
            defaultMenus()
    );

    public UiConfig {
        if (fillerMaterial == null) fillerMaterial = Material.GRAY_STAINED_GLASS_PANE;
        if (secondaryFillerMaterial == null) secondaryFillerMaterial = Material.BLACK_STAINED_GLASS_PANE;
        if (mainPanelLayout == null || mainPanelLayout.isEmpty()) mainPanelLayout = DEFAULTS.mainPanelLayout;
        if (mainPanelIcons == null || mainPanelIcons.isEmpty()) mainPanelIcons = DEFAULTS.mainPanelIcons;
        if (curatedBiomes == null || curatedBiomes.isEmpty()) curatedBiomes = DEFAULTS.curatedBiomes;
        if (biomeIcons == null) biomeIcons = DEFAULTS.biomeIcons;
        if (menus == null || menus.isEmpty()) menus = defaultMenus();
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

    public @Nullable MenuConfig menu(String id) {
        return menus != null ? menus.get(id) : null;
    }

    public @Nullable MenuItemConfig menuItem(String menuId, String key) {
        MenuConfig menu = menu(menuId);
        return menu != null ? menu.item(key) : null;
    }

    public static Map<String, MenuConfig> defaultMenus() {
        Map<String, MenuConfig> map = new LinkedHashMap<>();
        map.put("main", new MenuConfig(null, defaultMainLayout(), Map.ofEntries(
                Map.entry("#", MenuItemConfig.filler("BLACK_STAINED_GLASS_PANE")),
                Map.entry(".", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE")),
                Map.entry("H", MenuItemConfig.simple(null)),
                Map.entry("M", MenuItemConfig.simple(null)),
                Map.entry("P", MenuItemConfig.simple(null)),
                Map.entry("S", MenuItemConfig.simple(null)),
                Map.entry("W", MenuItemConfig.simple(null)),
                Map.entry("B", MenuItemConfig.simple(null)),
                Map.entry("G", MenuItemConfig.simple(null)),
                Map.entry("O", MenuItemConfig.simple(null)),
                Map.entry("V", MenuItemConfig.simple(null)),
                Map.entry("X", MenuItemConfig.simple(null)),
                Map.entry("F", MenuItemConfig.simple(null)),
                Map.entry("F_off", MenuItemConfig.simple("GRAY_DYE")),
                Map.entry("N", MenuItemConfig.simple(null)),
                Map.entry("T", MenuItemConfig.simple(null)),
                Map.entry("D", MenuItemConfig.simple(null)),
                Map.entry("R", MenuItemConfig.simple(null)),
                Map.entry("C", MenuItemConfig.simple(null))
        )));
        List<String> paged6 = List.of("L#######R", "#.......#", "#.......#", "#.......#", "#.......#", "###<B>###");
        Map<String, MenuItemConfig> pagedBase = Map.of(
                "#", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE"),
                "<", MenuItemConfig.simple("ARROW"),
                ">", MenuItemConfig.simple("ARROW"),
                "B", MenuItemConfig.simple("BARRIER")
        );
        map.put("create", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "entry", MenuItemConfig.simple(null),
                "locked_entry", MenuItemConfig.simple(null)
        ))));
        map.put("reset", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "entry", MenuItemConfig.simple(null),
                "locked_entry", MenuItemConfig.simple(null)
        ))));
        map.put("members", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("WRITABLE_BOOK"),
                "owner_entry", MenuItemConfig.simple("PLAYER_HEAD"),
                "entry", MenuItemConfig.simple("PLAYER_HEAD")
        ))));
        map.put("permissions", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("BOOK"),
                "allow", MenuItemConfig.simple("LIME_DYE"),
                "inherit", MenuItemConfig.simple("GRAY_DYE"),
                "deny", MenuItemConfig.simple("RED_DYE")
        ))));
        map.put("settings", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "enabled", MenuItemConfig.simple("LIME_CONCRETE"),
                "disabled", MenuItemConfig.simple("RED_CONCRETE")
        ))));
        map.put("warps", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("ANVIL"),
                "R", MenuItemConfig.simple("COMPASS"),
                "entry", MenuItemConfig.simple("ENDER_EYE"),
                "private_entry", MenuItemConfig.simple("ENDER_PEARL")
        ))));
        map.put("border", new MenuConfig(null, List.of("#########", "#.1.2.3.#", "##4###D##", "####B####"), Map.of(
                "#", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE"),
                ".", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE"),
                "1", MenuItemConfig.simple("BLUE_STAINED_GLASS"),
                "2", MenuItemConfig.simple("GREEN_STAINED_GLASS"),
                "3", MenuItemConfig.simple("RED_STAINED_GLASS"),
                "4", MenuItemConfig.simple("BARRIER"),
                "D", MenuItemConfig.simple(null),
                "B", MenuItemConfig.simple("ARROW")
        )));
        map.put("radius", new MenuConfig(null, List.of("####I####", "#123.456#", "##C###M##", "####B####"), Map.ofEntries(
                Map.entry("#", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE")),
                Map.entry(".", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE")),
                Map.entry("I", MenuItemConfig.simple(null)),
                Map.entry("1", MenuItemConfig.simple("RED_CONCRETE")),
                Map.entry("2", MenuItemConfig.simple("ORANGE_CONCRETE")),
                Map.entry("3", MenuItemConfig.simple("YELLOW_CONCRETE")),
                Map.entry("4", MenuItemConfig.simple("LIME_CONCRETE")),
                Map.entry("5", MenuItemConfig.simple("GREEN_CONCRETE")),
                Map.entry("6", MenuItemConfig.simple("EMERALD_BLOCK")),
                Map.entry("C", MenuItemConfig.simple("ANVIL")),
                Map.entry("M", MenuItemConfig.simple("GOLD_BLOCK")),
                Map.entry("B", MenuItemConfig.simple("ARROW"))
        )));
        map.put("homes", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple(null),
                "R", MenuItemConfig.simple("TNT"),
                "entry", MenuItemConfig.simple("LIGHT_BLUE_BED"),
                "main_entry", MenuItemConfig.simple("RED_BED")
        ))));
        map.put("biome", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "entry", MenuItemConfig.simple(null)
        ))));
        map.put("coops", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("WRITABLE_BOOK"),
                "entry", MenuItemConfig.simple("PLAYER_HEAD")
        ))));
        map.put("templates", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "preset_entry", MenuItemConfig.simple("WRITABLE_BOOK"),
                "entry", MenuItemConfig.simple("BOOK")
        ))));
        map.put("bans", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("ANVIL"),
                "entry", MenuItemConfig.simple("PLAYER_HEAD")
        ))));
        map.put("visitors", new MenuConfig(null, paged6, mergeItems(pagedBase, Map.of(
                "L", MenuItemConfig.simple("OAK_FENCE_GATE"),
                "L_locked", MenuItemConfig.simple("IRON_DOOR"),
                "R", MenuItemConfig.simple("TNT"),
                "entry", MenuItemConfig.simple("PLAYER_HEAD")
        ))));
        map.put("confirm", new MenuConfig(null, List.of("#########", "##Y###N##", "#########"), Map.of(
                "#", MenuItemConfig.filler("GRAY_STAINED_GLASS_PANE"),
                "Y", new MenuItemConfig("LIME_WOOL", 1, null, List.of(), true, false, null, null, null, null, List.of(), null),
                "N", MenuItemConfig.simple("RED_WOOL")
        )));
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, MenuItemConfig> mergeItems(Map<String, MenuItemConfig> base, Map<String, MenuItemConfig> extra) {
        Map<String, MenuItemConfig> merged = new LinkedHashMap<>(base);
        merged.putAll(extra);
        return Collections.unmodifiableMap(merged);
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
