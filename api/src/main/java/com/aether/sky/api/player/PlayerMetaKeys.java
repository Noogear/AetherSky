package com.aether.sky.api.player;

import com.aether.sky.api.visual.BorderColor;
import org.bukkit.NamespacedKey;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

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

    private static final ConcurrentHashMap<String, PlayerMetaKey<Integer>> RESET_COUNT_KEYS = new ConcurrentHashMap<>();

    /**
     * Returns the cached per-addon player metadata key tracking how many times a player has reset their island.
     */
    public static PlayerMetaKey<Integer> resetCount(String gameModeId) {
        String raw = (gameModeId == null || gameModeId.isBlank()) ? "default" : gameModeId;
        PlayerMetaKey<Integer> cached = RESET_COUNT_KEYS.get(raw);
        if (cached != null) {
            return cached;
        }
        String normalized = sanitizeKeySegment(raw);
        PlayerMetaKey<Integer> key = RESET_COUNT_KEYS.computeIfAbsent(normalized,
                k -> PlayerMetaKey.ofInt(new NamespacedKey("aethersky", "reset_count_" + k)));
        if (!raw.equals(normalized)) {
            RESET_COUNT_KEYS.putIfAbsent(raw, key);
        }
        return key;
    }

    private static String sanitizeKeySegment(String raw) {
        String trimmed = raw.trim();
        int len = trimmed.length();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char c = Character.toLowerCase(trimmed.charAt(i));
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.isEmpty() ? "default" : sb.toString();
    }

    private PlayerMetaKeys() {
    }
}
