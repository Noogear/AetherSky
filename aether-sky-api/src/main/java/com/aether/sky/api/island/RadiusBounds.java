package com.aether.sky.api.island;

/**
 * Resolved protection-radius policy: lowest allowed radius, the radius a new island starts with,
 * and the highest radius the island may ever be expanded to.
 *
 * <p>All values are protection radii in blocks measured from the island center (inclusive), so the
 * protected area is {@code 2 * radius + 1} blocks wide.</p>
 */
public record RadiusBounds(int min, int initial, int max) {

    public RadiusBounds {
        max = Math.max(1, max);
        min = Math.max(1, Math.min(min, max));
        initial = Math.max(min, Math.min(initial, max));
    }

    /**
     * Largest radius that keeps two neighbouring islands on a grid with the given spacing from overlapping.
     */
    public static int spacingCap(int spacing) {
        return Math.max(1, (spacing - 1) / 2);
    }

    /**
     * Clamps the configured values so that {@code 1 <= min <= initial <= max <= spacingCap(spacing)}.
     */
    public static RadiusBounds resolve(int min, int initial, int max, int spacing) {
        int cap = spacingCap(spacing);
        int boundedMax = Math.max(1, Math.min(max, cap));
        return new RadiusBounds(min, initial, boundedMax);
    }

    public boolean contains(int radius) {
        return radius >= min && radius <= max;
    }

    public int clamp(int radius) {
        return Math.max(min, Math.min(max, radius));
    }
}
