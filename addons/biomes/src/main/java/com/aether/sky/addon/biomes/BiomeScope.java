package com.aether.sky.addon.biomes;

import java.util.Locale;

/**
 * Spatial target mode for island biome replacement.
 */
public enum BiomeScope {
    /** Replaces the entire island protection area. */
    ISLAND,
    /** Replaces only the single chunk the actor stands in (clipped to island bounds). */
    CHUNK,
    /** Replaces a configurable square radius around the actor (clipped to island bounds). */
    RANGE;

    public static BiomeScope parseOrDefault(String raw, BiomeScope fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "CHUNK", "SINGLE_CHUNK" -> CHUNK;
            case "RANGE", "RADIUS", "AREA" -> RANGE;
            case "ISLAND", "ALL", "FULL" -> ISLAND;
            default -> fallback;
        };
    }
}
