package com.aether.sky.api.player;

import com.aether.sky.api.visual.BorderColor;
import org.bukkit.NamespacedKey;

import java.util.Locale;

/**
 * Standard {@link PlayerMetaKey} definitions stored in {@code player_meta} via {@link PlayerDataService#meta(java.util.UUID)}.
 */
public final class PlayerMetaKeys {

    public static final PlayerMetaKey<BorderColor> BORDER_COLOR = new PlayerMetaKey<>(
            new NamespacedKey("aethersky", "border_color"),
            BorderColor.class,
            Enum::name,
            raw -> {
                try {
                    return BorderColor.valueOf(raw.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    return BorderColor.BLUE;
                }
            }
    );

    public static final PlayerMetaKey<Boolean> BORDER_ENABLED = PlayerMetaKey.ofBoolean(
            new NamespacedKey("aethersky", "border_enabled")
    );

    public enum IslandEntry { PANEL, HOME }

    public static final PlayerMetaKey<Boolean> HOME_ENTRY =
            PlayerMetaKey.ofBoolean(new NamespacedKey("aethersky", "home_entry"));

    private PlayerMetaKeys() {
    }
}
