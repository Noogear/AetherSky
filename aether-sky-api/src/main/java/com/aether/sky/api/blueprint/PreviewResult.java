package com.aether.sky.api.blueprint;

/**
 * Detailed outcome of starting a blueprint preview.
 */
public enum PreviewResult {
    STARTED,
    DISABLED,
    NO_PERMISSION,
    SCHEMATIC_MISSING,
    EMPTY_SCHEMATIC,
    PLAYER_UNAVAILABLE,
    ERROR;

    public boolean isStarted() {
        return this == STARTED;
    }
}
