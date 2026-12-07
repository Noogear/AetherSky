package com.aether.sky.api.permission;

import java.util.Locale;

/**
 * Core server-wide permission nodes and shared permission bundles/roles.
 * Addon-specific permission nodes live inside each addon module and strictly follow
 * {@code aethersky.<addon>.*} (and numeric quotas {@code aethersky.<addon>.limit.<key>.<N>}).
 */
public final class SkyPermissions {
    private SkyPermissions() {
    }

    // Core player permissions
    public static final String PLAYER_PANEL = "aethersky.player.panel";
    public static final String PLAYER_CREATE = "aethersky.player.create";
    public static final String PLAYER_HOME = "aethersky.player.home";
    public static final String PLAYER_SETHOME = "aethersky.player.sethome";
    public static final String PLAYER_SPAWN = "aethersky.player.spawn";
    public static final String PLAYER_RESET = "aethersky.player.reset";
    public static final String PLAYER_DELETE = "aethersky.player.delete";
    public static final String PLAYER_INFO = "aethersky.player.info";
    public static final String PLAYER_LANG = "aethersky.player.lang";
    public static final String PLAYER_TEAM_VIEW = "aethersky.player.team.view";
    public static final String PLAYER_TEAM_INVITE = "aethersky.player.team.invite";
    public static final String PLAYER_TEAM_JOIN = "aethersky.player.team.join";
    public static final String PLAYER_TEAM_KICK = "aethersky.player.team.kick";
    public static final String PLAYER_TEAM_TRANSFER = "aethersky.player.team.transfer";
    public static final String PLAYER_COOP = "aethersky.player.coop";
    public static final String PLAYER_VISIT = "aethersky.player.visit";
    public static final String PLAYER_VISITORS = "aethersky.player.visitors";
    public static final String PLAYER_BAN = "aethersky.player.ban";
    public static final String PLAYER_SETTINGS = "aethersky.player.settings";
    public static final String PLAYER_ROLE = "aethersky.player.role";

    // Core perk & bypass permissions
    public static final String PERK_RENAME = "aethersky.perk.rename";
    public static final String PERK_BORDER = "aethersky.perk.border";
    public static final String PERK_SIZE_CHUNKS = "aethersky.perk.size-chunks";
    public static final String PERK_TEMPLATE = "aethersky.perk.template";
    public static final String BYPASS_PROTECTION = "aethersky.bypass.protection";
    public static final String BYPASS_WARMUP = "aethersky.bypass.warmup";
    public static final String BYPASS_COOLDOWN = "aethersky.bypass.cooldown";
    public static final String BYPASS_COST = "aethersky.bypass.cost";
    public static final String BYPASS_LIMITS = "aethersky.bypass.limits";

    // Core admin permissions
    public static final String ADMIN_INFO = "aethersky.admin.info";
    public static final String ADMIN_TP = "aethersky.admin.tp";
    public static final String ADMIN_AUDIT = "aethersky.admin.audit";
    public static final String ADMIN_MODERATE = "aethersky.admin.moderate";
    public static final String ADMIN_BYPASS_TOGGLE = "aethersky.admin.bypass.toggle";
    public static final String ADMIN_ISLAND_LIFECYCLE = "aethersky.admin.island.lifecycle";
    public static final String ADMIN_ISLAND_EDIT = "aethersky.admin.island.edit";
    public static final String ADMIN_SNAPSHOT = "aethersky.admin.snapshot";
    public static final String ADMIN_PLAYER = "aethersky.admin.player";
    public static final String ADMIN_SPAWN = "aethersky.admin.spawn";
    public static final String ADMIN_SYSTEM_RELOAD = "aethersky.admin.system.reload";
    public static final String ADMIN_SYSTEM_DIAGNOSTICS = "aethersky.admin.system.diagnostics";
    public static final String ADMIN_SYSTEM_MAINTENANCE = "aethersky.admin.system.maintenance";

    // Shared permission bundles & staff roles
    public static final String BUNDLE_PLAYER = "aethersky.bundle.player";
    public static final String BUNDLE_PERKS = "aethersky.bundle.perks";
    public static final String BUNDLE_BYPASS = "aethersky.bundle.bypass";
    public static final String ROLE_MOD = "aethersky.role.mod";
    public static final String ROLE_BUILDER = "aethersky.role.builder";
    public static final String ROLE_ADMIN = "aethersky.role.admin";
    public static final String ROLE_OPS = "aethersky.role.ops";
    public static final String ADMIN = "aethersky.admin";
    public static final String ALL_PLAYER = "aethersky.player.*";

    /**
     * Formats a dynamic numeric quota permission prefix: {@code aethersky.<addon>.limit.<quotaKey>.}.
     */
    public static String addonLimitPrefix(String addon, String quotaKey) {
        return "aethersky." + addon.trim().toLowerCase(Locale.ROOT)
                + ".limit." + quotaKey.trim().toLowerCase(Locale.ROOT) + ".";
    }

    /**
     * Formats the default blueprint unlock permission for a gameplay addon: {@code aethersky.<addon>.blueprint.<id>}.
     */
    public static String blueprintPermission(String addon, String bundleId) {
        return "aethersky." + addon.trim().toLowerCase(Locale.ROOT) + ".blueprint." + bundleId.trim();
    }
}
