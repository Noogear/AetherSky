package com.aether.sky.api.audit;

/**
 * Built-in island lifecycle and management actions recorded by {@link AuditLogService}.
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
    SNAPSHOT_RESTORE
}
