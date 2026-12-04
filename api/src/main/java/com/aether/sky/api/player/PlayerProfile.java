package com.aether.sky.api.player;

import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Slim immutable player identity &amp; locale record persisted in the core {@code players} table.
 * Addon-specific preferences (border, fly, UI mode, reset counters, etc.) live in {@link PlayerMetaContainer}.
 */
public record PlayerProfile(
        UUID playerId,
        String lastName,
        @Nullable String preferredLocale,
        Instant lastSeen
) {
    public PlayerProfile {
        Objects.requireNonNull(playerId, "playerId");
        lastName = lastName != null ? lastName : playerId.toString().substring(0, 8);
        lastSeen = lastSeen != null ? lastSeen : Instant.now();
    }

    public static PlayerProfile defaults(UUID playerId, String lastName) {
        return new PlayerProfile(playerId, lastName, null, Instant.now());
    }
}
