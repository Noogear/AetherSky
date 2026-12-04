package com.aether.sky.addon.ui.api;

import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Un-relocated entry data item produced by external addon data sources mounted into {@code AS-UI}.
 */
public record UiEntry(
        Map<String, Object> attrs,
        Map<String, Object> vars,
        Map<String, Component> componentVars,
        Map<String, List<String>> loreVars,
        @Nullable OfflinePlayer skullOwner
) {
    public UiEntry {
        attrs = attrs != null ? Collections.unmodifiableMap(new LinkedHashMap<>(attrs)) : Map.of();
        vars = vars != null ? Collections.unmodifiableMap(new LinkedHashMap<>(vars)) : Map.of();
        componentVars = componentVars != null ? Collections.unmodifiableMap(new LinkedHashMap<>(componentVars)) : Map.of();
        loreVars = loreVars != null ? Collections.unmodifiableMap(new LinkedHashMap<>(loreVars)) : Map.of();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final Map<String, Object> attrs = new LinkedHashMap<>();
        private final Map<String, Object> vars = new LinkedHashMap<>();
        private final Map<String, Component> componentVars = new LinkedHashMap<>();
        private final Map<String, List<String>> loreVars = new LinkedHashMap<>();
        private @Nullable OfflinePlayer skullOwner;

        public Builder attr(String key, @Nullable Object value) {
            if (key != null && value != null) {
                attrs.put(key, value);
            }
            return this;
        }

        public Builder var(String key, @Nullable Object value) {
            if (key != null && value != null) {
                vars.put(key, value);
            }
            return this;
        }

        public Builder componentVar(String key, @Nullable Component value) {
            if (key != null && value != null) {
                componentVars.put(key, value);
            }
            return this;
        }

        public Builder loreVar(String key, @Nullable List<String> lines) {
            if (key != null && lines != null) {
                loreVars.put(key, List.copyOf(lines));
            }
            return this;
        }

        public Builder skullOwner(@Nullable OfflinePlayer owner) {
            this.skullOwner = owner;
            return this;
        }

        public UiEntry build() {
            return new UiEntry(attrs, vars, componentVars, loreVars, skullOwner);
        }
    }
}
