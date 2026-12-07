package com.aether.sky.api.island;

import com.aether.extension.ErrorCode;

/**
 * Standard core {@link ErrorCode} constants emitted by AetherSky domain services and events.
 */
public final class SkyErrorCodes {

    private static final String NS = "aethersky";

    public static final ErrorCode ALREADY_HAS_ISLAND = ErrorCode.of(NS, "already_has_island");
    public static final ErrorCode MAX_ISLANDS_REACHED = ErrorCode.of(NS, "max_islands_reached");
    public static final ErrorCode CANCELLED = ErrorCode.of(NS, "cancelled");
    public static final ErrorCode WORLD_NOT_LOADED = ErrorCode.of(NS, "world_not_loaded");
    public static final ErrorCode GAMEMODE_NOT_LOADED = ErrorCode.of(NS, "gamemode_not_loaded");
    public static final ErrorCode RESET_IN_PROGRESS = ErrorCode.of(NS, "reset_in_progress");
    public static final ErrorCode ISLAND_HAS_MEMBERS = ErrorCode.of(NS, "island_has_members");
    public static final ErrorCode SCHEMATIC_NOT_FOUND = ErrorCode.of(NS, "schematic_not_found");
    public static final ErrorCode SIZE_OUT_OF_RANGE = ErrorCode.of(NS, "size_out_of_range");
    public static final ErrorCode HOME_OUT_OF_BOUNDS = ErrorCode.of(NS, "home_out_of_bounds");
    public static final ErrorCode MAX_HOMES_REACHED = ErrorCode.of(NS, "max_homes_reached");
    public static final ErrorCode INVITE_NOT_FOUND = ErrorCode.of(NS, "invite_not_found");
    public static final ErrorCode INVITE_EXPIRED = ErrorCode.of(NS, "invite_expired");
    public static final ErrorCode INVITE_SELF = ErrorCode.of(NS, "invite_self");
    public static final ErrorCode TEAM_FULL = ErrorCode.of(NS, "team_full");
    public static final ErrorCode TARGET_ALREADY_MEMBER = ErrorCode.of(NS, "target_already_member");
    public static final ErrorCode TARGET_BANNED = ErrorCode.of(NS, "target_banned");
    public static final ErrorCode TARGET_NOT_COOP = ErrorCode.of(NS, "target_not_coop");
    public static final ErrorCode MAX_COOP_DURATION_EXCEEDED = ErrorCode.of(NS, "max_coop_duration_exceeded");
    public static final ErrorCode UNKNOWN_TEMPLATE = ErrorCode.of(NS, "unknown_template");
    public static final ErrorCode INSUFFICIENT_FUNDS = ErrorCode.of(NS, "insufficient_funds");
    public static final ErrorCode BLUEPRINT_NOT_FOUND = ErrorCode.of(NS, "blueprint_not_found");
    public static final ErrorCode BLUEPRINT_NO_PERMISSION = ErrorCode.of(NS, "blueprint_no_permission");
    public static final ErrorCode BLUEPRINT_MAX_USES = ErrorCode.of(NS, "blueprint_max_uses");
    public static final ErrorCode RESET_BLUEPRINT_CHOICE_DISABLED = ErrorCode.of(NS, "reset_blueprint_choice_disabled");
    public static final ErrorCode COOLDOWN_ACTIVE = ErrorCode.of(NS, "cooldown_active");
    public static final ErrorCode MAX_RESETS_EXCEEDED = ErrorCode.of(NS, "max_resets_exceeded");
    public static final ErrorCode CLUSTER_LOCK_BUSY = ErrorCode.of(NS, "cluster_lock_busy");
    public static final ErrorCode PASTE_FAILED = ErrorCode.of(NS, "paste_failed");
    public static final ErrorCode INTERNAL_ERROR = ErrorCode.of(NS, "internal_error");

    public static final ErrorCode ECONOMY_UNAVAILABLE = ErrorCode.of(NS, "economy_unavailable");

    public static final ErrorCode BANK_CAP_REACHED = ErrorCode.of(NS, "bank_cap_reached");

    public static final ErrorCode BANK_NO_PERMISSION = ErrorCode.of(NS, "bank_no_permission");

    private SkyErrorCodes() {
    }
    public static final ErrorCode NO_AVAILABLE_SLOT = ErrorCode.of(NS, "no_available_slot");
    public static final ErrorCode PERSISTENT_CHUNK_PROTECTED = ErrorCode.of(NS, "persistent_chunk_protected");
    public static final ErrorCode SLOT_CLEAR_FAILED = ErrorCode.of(NS, "slot_clear_failed");
}
