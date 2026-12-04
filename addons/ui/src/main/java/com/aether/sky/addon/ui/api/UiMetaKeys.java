package com.aether.sky.addon.ui.api;

import com.aether.sky.api.player.PlayerMetaKey;
import org.bukkit.NamespacedKey;

import java.util.Locale;

/**
 * Player metadata keys owned by {@code AS-UI}.
 */
public final class UiMetaKeys {

    public static final PlayerMetaKey<UiPreference> UI_PREFERENCE = new PlayerMetaKey<>(
            new NamespacedKey("as_ui", "ui_preference"),
            UiPreference.class,
            Enum::name,
            raw -> {
                if (raw == null) {
                    return UiPreference.AUTO;
                }
                try {
                    return UiPreference.valueOf(raw.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    return UiPreference.AUTO;
                }
            }
    );

    private UiMetaKeys() {
    }
}
