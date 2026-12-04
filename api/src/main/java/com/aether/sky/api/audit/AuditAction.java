package com.aether.sky.api.audit;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Built-in island lifecycle and management actions recorded by {@link AuditLogService}.
 * Addons may record open custom actions using {@link NamespacedKey} via
 * {@link AuditLogService#recordCustom(java.util.UUID, NamespacedKey, java.util.UUID, java.util.UUID, String)}.
 */
public enum AuditAction {
    CREATE,
    DELETE,
    RESTORE,
    RESET,
    MEMBER_JOIN,
    MEMBER_LEAVE,
    MEMBER_KICK,
    ROLE_CHANGE,
    BAN,
    UNBAN,
    OWNER_TRANSFER,
    RADIUS_CHANGE,
    COOP_GRANT,
    COOP_REVOKE,
    WARP_CREATE,
    WARP_DELETE,
    BIOME_CHANGE,
    SNAPSHOT_BACKUP,
    SNAPSHOT_RESTORE,
    CUSTOM;

    public NamespacedKey toNamespacedKey() {
        return new NamespacedKey("aethersky", name().toLowerCase(Locale.ROOT));
    }

    public static @Nullable AuditAction tryParse(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim();
        if (norm.startsWith("aethersky:")) {
            norm = norm.substring("aethersky:".length());
        }
        try {
            return AuditAction.valueOf(norm.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
