package com.aether.sky.api.player;

import com.aether.sky.api.visual.BorderColor;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable persisted player preferences, cached identity, and reset counter.
 */
public record PlayerProfile(
        UUID playerId,
        String lastName,
        BorderColor borderColor,
        boolean borderEnabled,
        boolean flyEnabled,
        UiPreference uiPreference,
        @Nullable String preferredLocale,
        int resetCount,
        Instant lastSeen
) {
    public PlayerProfile {
        Objects.requireNonNull(playerId, "playerId");
        lastName = lastName != null ? lastName : playerId.toString().substring(0, 8);
        borderColor = borderColor != null ? borderColor : BorderColor.BLUE;
        uiPreference = uiPreference != null ? uiPreference : UiPreference.AUTO;
        lastSeen = lastSeen != null ? lastSeen : Instant.now();
    }

    public static PlayerProfile defaults(UUID playerId, String lastName, BorderColor defaultBorder) {
        return new PlayerProfile(
                playerId,
                lastName,
                defaultBorder != null && defaultBorder != BorderColor.OFF ? defaultBorder : BorderColor.BLUE,
                defaultBorder != BorderColor.OFF,
                false,
                UiPreference.AUTO,
                null,
                0,
                Instant.now()
        );
    }

    public BorderColor effectiveBorderColor() {
        return borderEnabled ? borderColor : BorderColor.OFF;
    }
}
