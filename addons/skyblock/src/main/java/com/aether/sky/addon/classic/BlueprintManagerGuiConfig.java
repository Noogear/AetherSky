package com.aether.sky.addon.classic;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration model for {@code addons/AS-skyblock/blueprint-gui.yml}, making every title,
 * 9-column row layout, slot, and item appearance (material, amount, name, lore, glow, hideTooltip,
 * itemModel, customModelData, head, color, itemFlags, clickSound) configurable.
 */
@Header({
        "AS-skyblock Blueprint Manager GUI Configuration (blueprint-gui.yml)",
        "Customize titles, 9-char row layouts, slots, and item icons (including CustomModelData / ItemModel / Heads)."
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record BlueprintManagerGuiConfig(
        @Comment("List menu. Symbols: '.' = bundle entries, 'N' = new bundle, '<' = prev page, 'R' = reload, '>' = next page, 'X' = close, '#' = filler.")
        GuiLayoutSection listMenu,

        @Comment("Editor menu. Symbols: F=Info, N=Name, I=Icon, O=Overworld, H=Nether, E=End, C=Cost, P/P_off=Perm, S=Slot, U=MaxUses, D=Radius, G=Biome, Y=PasteY, V=PreviewFlag, A=Anchor, W=IgnoreAir, K=CopyEntities, T=CopyBiomes, J=Rotation, Q=PreviewNow, M=Delete, B=Back, '#'=Filler.")
        GuiLayoutSection editorMenu
) {
    public static final BlueprintManagerGuiConfig DEFAULTS = new BlueprintManagerGuiConfig(
            defaultListMenu(),
            defaultEditorMenu()
    );

    public BlueprintManagerGuiConfig {
        if (listMenu == null || (listMenu.layout().isEmpty() && listMenu.items().isEmpty())) {
            listMenu = defaultListMenu();
        }
        if (editorMenu == null || (editorMenu.layout().isEmpty() && editorMenu.items().isEmpty())) {
            editorMenu = defaultEditorMenu();
        }
    }

    public static GuiLayoutSection defaultListMenu() {
        Map<String, GuiItemSpec> items = new LinkedHashMap<>();
        items.put("#", new GuiItemSpec("GRAY_STAINED_GLASS_PANE", 1, " ", List.of(), false, true, null, null, null, null, List.of(), null));
        items.put("N", new GuiItemSpec("EMERALD_BLOCK", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("<", new GuiItemSpec("ARROW", 1, "<yellow><< <page>/<pages></yellow>", List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("R", new GuiItemSpec("SUNFLOWER", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put(">", new GuiItemSpec("ARROW", 1, "<yellow><next_page>/<pages> >></yellow>", List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("X", new GuiItemSpec("BARRIER", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("bundle_entry", new GuiItemSpec(null, 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        return new GuiLayoutSection(
                null,
                List.of(
                        ".........",
                        ".........",
                        ".........",
                        ".........",
                        "#########",
                        "N#<R#>##X"
                ),
                items
        );
    }

    public static GuiLayoutSection defaultEditorMenu() {
        Map<String, GuiItemSpec> items = new LinkedHashMap<>();
        items.put("#", new GuiItemSpec("BLACK_STAINED_GLASS_PANE", 1, " ", List.of(), false, true, null, null, null, null, List.of(), null));
        items.put("F", new GuiItemSpec(null, 1, null, List.of(), false, false, null, null, null, null, List.of(), null));
        items.put("N", new GuiItemSpec("NAME_TAG", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("I", new GuiItemSpec(null, 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("O", new GuiItemSpec("GRASS_BLOCK", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("H", new GuiItemSpec("NETHERRACK", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("E", new GuiItemSpec("END_STONE", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("C", new GuiItemSpec("GOLD_INGOT", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("P", new GuiItemSpec("REDSTONE_TORCH", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("P_off", new GuiItemSpec("LEVER", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("S", new GuiItemSpec("CHEST", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("U", new GuiItemSpec("REPEATER", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("D", new GuiItemSpec("PISTON", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("G", new GuiItemSpec("OAK_SAPLING", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("Y", new GuiItemSpec("LADDER", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("V", new GuiItemSpec("SPYGLASS", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("A", new GuiItemSpec("BEDROCK", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("W", new GuiItemSpec("GLASS", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("K", new GuiItemSpec("ARMOR_STAND", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("T", new GuiItemSpec("MOSS_BLOCK", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("J", new GuiItemSpec("COMPASS", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("Q", new GuiItemSpec("ENDER_EYE", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("M", new GuiItemSpec("TNT", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        items.put("B", new GuiItemSpec("OAK_DOOR", 1, null, List.of(), false, false, null, null, null, null, List.of(), "minecraft:ui.button.click"));
        return new GuiLayoutSection(
                null,
                List.of(
                        "####F####",
                        "#NIOHECP#",
                        "#SUDGYVA#",
                        "#WKTJ####",
                        "#########",
                        "Q###M###B"
                ),
                items
        );
    }

    public record GuiLayoutSection(
            @Nullable String title,
            List<String> layout,
            Map<String, GuiItemSpec> items
    ) {
        public GuiLayoutSection {
            layout = layout != null ? List.copyOf(layout) : List.of();
            items = items != null ? Collections.unmodifiableMap(new LinkedHashMap<>(items)) : Map.of();
        }

        public @Nullable GuiItemSpec item(String key) {
            return items.get(key);
        }
    }

    public record GuiItemSpec(
            @Nullable String material,
            @Default("1") int amount,
            @Nullable String name,
            @Nullable List<String> lore,
            @Default("false") boolean glow,
            @Default("false") boolean hideTooltip,
            @Nullable String itemModel,
            @Nullable Integer customModelData,
            @Nullable String head,
            @Nullable String color,
            @Nullable List<String> itemFlags,
            @Nullable String clickSound
    ) {
        public GuiItemSpec {
            amount = Math.max(1, Math.min(64, amount <= 0 ? 1 : amount));
            lore = lore != null ? List.copyOf(lore) : List.of();
            itemFlags = itemFlags != null ? List.copyOf(itemFlags) : List.of();
        }
    }
}
