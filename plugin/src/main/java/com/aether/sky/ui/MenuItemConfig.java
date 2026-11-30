package com.aether.sky.ui;

import com.aether.config.annotation.Default;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Declarative configuration for a single chest GUI item (material, amount, MiniMessage name &amp; lore,
 * glow, tooltip hiding, 1.21+ item-model, custom-model-data, skull head source, color, item-flags, and click sound).
 */
public record MenuItemConfig(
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
    public MenuItemConfig {
        amount = Math.max(1, Math.min(64, amount <= 0 ? 1 : amount));
        lore = lore != null ? List.copyOf(lore) : List.of();
        itemFlags = itemFlags != null ? List.copyOf(itemFlags) : List.of();
    }

    public static MenuItemConfig simple(String material) {
        return new MenuItemConfig(material, 1, null, List.of(), false, false, null, null, null, null, List.of(), null);
    }

    public static MenuItemConfig filler(String material) {
        return new MenuItemConfig(material, 1, " ", List.of(), false, true, null, null, null, null, List.of(), null);
    }

    public static MenuItemConfig named(String material, @Nullable String name, List<String> lore, boolean glow) {
        return new MenuItemConfig(material, 1, name, lore, glow, false, null, null, null, null, List.of(), null);
    }
}
