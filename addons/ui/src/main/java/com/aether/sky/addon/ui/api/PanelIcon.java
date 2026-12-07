package com.aether.sky.addon.ui.api;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Un-relocated icon descriptor used by addons contributing buttons or entries through {@link MenuExtensionRegistry}.
 */
public record PanelIcon(
        Material material,
        @Nullable Component name,
        List<Component> lore,
        boolean glow,
        @Nullable String skullOwnerName,
        @Nullable UUID skullOwnerId,
        List<Float> customModelFloats
) {
    public PanelIcon {
        material = material != null ? material : Material.STONE;
        lore = lore != null ? List.copyOf(lore) : List.of();
        customModelFloats = customModelFloats != null ? List.copyOf(customModelFloats) : List.of();
    }

    public static Builder builder(Material material) {
        return new Builder(material);
    }

    public static final class Builder {
        private final Material material;
        private @Nullable Component name;
        private final List<Component> lore = new ArrayList<>();
        private boolean glow;
        private @Nullable String skullOwnerName;
        private @Nullable UUID skullOwnerId;
        private List<Float> customModelFloats = List.of();

        private Builder(Material material) {
            this.material = Objects.requireNonNull(material, "material");
        }

        public Builder name(@Nullable Component name) {
            this.name = name;
            return this;
        }

        public Builder lore(List<Component> lines) {
            this.lore.clear();
            if (lines != null) {
                this.lore.addAll(lines);
            }
            return this;
        }

        public Builder addLore(Component line) {
            if (line != null) {
                this.lore.add(line);
            }
            return this;
        }

        public Builder glow(boolean glow) {
            this.glow = glow;
            return this;
        }

        public Builder skullOwnerName(@Nullable String skullOwnerName) {
            this.skullOwnerName = skullOwnerName;
            return this;
        }

        public Builder skullOwnerId(@Nullable UUID skullOwnerId) {
            this.skullOwnerId = skullOwnerId;
            return this;
        }

        public Builder customModelFloats(List<Float> customModelFloats) {
            this.customModelFloats = List.copyOf(customModelFloats);
            return this;
        }

        public PanelIcon build() {
            return new PanelIcon(material, name, lore, glow, skullOwnerName, skullOwnerId, customModelFloats);
        }
    }
}
