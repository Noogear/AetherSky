package com.aether.sky.api.permission;

/**
 * Tri-state permission value stored in 2 bits per flag ({@code 00=INHERIT, 01=ALLOW, 10=DENY}).
 */
public enum TriState {
    INHERIT(0),
    ALLOW(1),
    DENY(2);

    private final int code;

    TriState(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public boolean toBoolean(boolean inheritedFallback) {
        return switch (this) {
            case ALLOW -> true;
            case DENY -> false;
            case INHERIT -> inheritedFallback;
        };
    }

    public static TriState fromBoolean(boolean allowed) {
        return allowed ? ALLOW : DENY;
    }

    public static TriState fromCode(int code) {
        return switch (code) {
            case 1 -> ALLOW;
            case 2 -> DENY;
            default -> INHERIT;
        };
    }
}
