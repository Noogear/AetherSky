package com.aether.sky.ui;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Declarative configuration for an entire chest menu (MiniMessage title, row-based 9-char layout,
 * and keyed item appearance definitions).
 */
public record MenuConfig(
        @Nullable String title,
        List<String> layout,
        Map<String, MenuItemConfig> items
) {
    public MenuConfig {
        layout = layout != null ? List.copyOf(layout) : List.of();
        items = items != null ? Collections.unmodifiableMap(new LinkedHashMap<>(items)) : Map.of();
    }

    public @Nullable MenuItemConfig item(String key) {
        return items.get(key);
    }
}
