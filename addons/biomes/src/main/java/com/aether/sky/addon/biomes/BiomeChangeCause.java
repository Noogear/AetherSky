package com.aether.sky.addon.biomes;

/**
 * Explicitly distinguishes player-initiated biome mutations from administrative or
 * system-driven lifecycle operations so economy charges, cooldowns, and player effects
 * never leak across responsibilities.
 */
public enum BiomeChangeCause {
    /** Initiated by a player via command or GUI (enforces permission, catalog, cooldown, cost). */
    PLAYER,
    /** Initiated by an administrator via {@code /asky biome ...} (bypasses player fees and cooldowns). */
    ADMIN,
    /** Triggered automatically by island creation/reset blueprint defaults (silent, free, no cooldown). */
    SYSTEM_BLUEPRINT;

    public boolean chargesEconomy() {
        return this == PLAYER;
    }

    public boolean enforcesCooldown() {
        return this == PLAYER;
    }

    public boolean enforcesCatalogRestrictions() {
        return this == PLAYER;
    }

    public boolean playsPlayerFeedback() {
        return this == PLAYER;
    }

    public boolean recordsAudit() {
        return this != SYSTEM_BLUEPRINT;
    }
}
