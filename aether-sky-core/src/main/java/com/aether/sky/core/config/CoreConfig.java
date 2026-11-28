package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import com.aether.sky.api.visual.BorderColor;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Header({
        "AetherSky Core Configuration",
        "Native Paper & Folia Skyblock Infrastructure (1.21.4 - 26.3)"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record CoreConfig(
        @Comment({"Default language locale for core messages (e.g. en_US, zh_CN)."})
        @Default("en_US") Locale defaultLocale,

        @Comment({"Database backend and connection pool settings."})
        DatabaseSection database,

        @Comment({"World editing engine selection and Folia behavior."})
        WorldEngineSection worldEngine,

        @Comment({"Island protection, void teleport, border defaults, and cross-dimension portal behavior."})
        ProtectionSection protection,

        @Comment({"Default geometry, capacity limits, initial roles, templates, and settings for newly created islands."})
        IslandDefaultsSection islandDefaults,

        @Comment({"Temporary coop defaults, expiration countdown, and automatic offline revocation."})
        CoopSection coop,

        @Comment({"Player join/respawn routing, inventory clear policies, and safe teleport tuning."})
        PlayerLifecycleSection playerLifecycle,

        @Comment({"Performance tuning for async I/O, creation queue, and write-behind batching."})
        PerformanceSection performance,

        @Comment({"Basic per-island entity and high-frequency block caps (0 disables)."})
        LimitsSection limits,

        @Comment({"SQL incremental cluster synchronization across Velocity/Bungee backend nodes."})
        ClusterSection cluster,

        @Comment({"Soft-delete retention and inactive island auto-purge settings."})
        MaintenanceSection maintenance
) {

    public enum DatabaseType {
        SQLITE,
        MYSQL,
        MARIADB,
        POSTGRESQL
    }

    public enum EngineMode {
        AUTO,
        FAWE_ONLY,
        NATIVE_FOLIA
    }

    public record DatabaseSection(
            @Comment({"Supported backends: SQLITE, MYSQL, MARIADB, POSTGRESQL"})
            @Default("SQLITE") DatabaseType type,
            @Default("127.0.0.1") String host,
            @Range(min = 1, max = 65535)
            @Default("3306") int port,
            @Default("aethersky") String database,
            @Default("root") String username,
            @Default("") String password,
            @Range(min = 1, max = 64)
            @Default("10") int poolSize,
            @Default("aethersky_") String tablePrefix
    ) {
    }

    public record WorldEngineSection(
            @Comment({"AUTO uses FAWE on Paper and NativeFoliaWorldEngine on Folia."})
            @Default("AUTO") EngineMode mode,
            @Comment({"Set true ONLY if you installed a Folia-compatible FAWE fork."})
            @Default("false") boolean allowFaweOnFolia,
            @Range(min = 1, max = 64)
            @Default("4") int nativeChunksPerTick,
            @Range(min = 1, max = 128)
            @Default("16") int clipboardCacheSize
    ) {
    }

    public record ProtectionSection(
            @Comment({"Teleport players back to their island or spawn when falling below voidTeleportY in an island world."})
            @Default("true") boolean voidTeleportEnabled,
            @Range(min = -256, max = 320)
            @Default("-64") int voidTeleportY,
            @Comment({"Allow players without bypass permission to interact in void/buffer zones outside any island boundary."})
            @Default("false") boolean allowOffIslandInteract,
            @Comment({"Prevent players without bypass permission from walking outside an island boundary into the void buffer."})
            @Default("false") boolean restrictPlayerMovement,
            @Comment({"Enable routing through Nether/End portals to <world>_nether and <world>_the_end when those worlds exist."})
            @Default("false") boolean enablePortalRouting,
            @Comment({"Minimum delay in milliseconds between consecutive portal routings per player."})
            @Range(min = 250, max = 30000)
            @Default("1500") int portalCooldownMs,
            @Comment({"Default client border color shown upon entering an island (BLUE, GREEN, RED, OFF)."})
            @Default("BLUE") BorderColor defaultBorderColor,
            @Comment({"Allow players with BUCKET_USE permission to right-click obsidian with an empty bucket to scoop lava."})
            @Default("false") boolean enableObsidianToLava,
            @Comment({"Suppress vanilla structure generation and /locate searches in island worlds to prevent void-world lag."})
            @Default("true") boolean disableVanillaStructuresInIslandWorlds,
            @Comment({"Prevent vanilla Ender Dragon spawning in island End worlds."})
            @Default("true") boolean disableEndDragonInIslandEnd,
            @Comment({"Allow non-player entities to travel through portals inside island worlds."})
            @Default("false") boolean allowEntityPortals,
            @Comment({"When true, admins with aethersky.admin.bypass must run /asky bypass to activate bypass mode."})
            @Default("false") boolean requireBypassToggle
    ) {
        public ProtectionSection(
                boolean voidTeleportEnabled,
                int voidTeleportY,
                boolean allowOffIslandInteract,
                boolean restrictPlayerMovement,
                boolean enablePortalRouting,
                int portalCooldownMs,
                BorderColor defaultBorderColor,
                boolean enableObsidianToLava
        ) {
            this(voidTeleportEnabled, voidTeleportY, allowOffIslandInteract, restrictPlayerMovement,
                    enablePortalRouting, portalCooldownMs, defaultBorderColor, enableObsidianToLava,
                    true, true, false, false);
        }
    }

    public record IslandDefaultsSection(
            @Comment({"Default island Y coordinate when the GameModeAddon does not specify its own height."})
            @Range(min = -32, max = 280)
            @Default("100") int defaultCenterY,
            @Comment({"Maximum active islands allowed per game mode (0 disables the cap)."})
            @Range(min = 0, max = 10000000)
            @Default("0") int maxIslandsPerGameMode,
            @Comment({"Prevent an owner from deleting their island while other team members remain."})
            @Default("false") boolean preventDeletionWithMembers,
            @Comment({"Role name created by default for normal members on newly created islands."})
            @Default("member") String defaultMemberRoleName,
            @Comment({"Preset template key linked to the default member role on new islands."})
            @Default("roles/member") String defaultMemberPreset,
            @Comment({"Role name created by default for island administrators (co-owners) on newly created islands."})
            @Default("co_owner") String defaultAdminRoleName,
            @Comment({"Preset template key linked to the default co-owner role on new islands."})
            @Default("roles/co_owner") String defaultAdminPreset,
            @Comment({"Optional template key linked to guest permissions on newly created islands (leave blank to skip)."})
            @Default("roles/guest") String defaultGuestTemplate,
            @Comment({"Optional template key linked to environment settings on newly created islands (leave blank to skip)."})
            @Default("settings/default") String defaultSettingTemplate,
            @Comment({"Initial per-setting boolean overrides applied on newly created islands (e.g. fire_spread: false)."})
            Map<String, Boolean> defaultSettings,
            @Comment({"Bypass startup grid spacing mismatch safety check (dangerous on existing worlds!)."})
            @Default("false") boolean overrideSpacingSafetyCheck,
            @Comment({"Only paste Nether/End dimension schematics when a player first enters that dimension's portal."})
            @Default("true") boolean lazyPasteExtraDimensions,
            @Comment({"Maximum named warps allowed per island."})
            @Range(min = 0, max = 50)
            @Default("5") int maxWarps
    ) {
        public IslandDefaultsSection(
                int defaultCenterY,
                int maxIslandsPerGameMode,
                boolean preventDeletionWithMembers,
                String defaultMemberRoleName,
                String defaultMemberPreset,
                String defaultAdminRoleName,
                String defaultAdminPreset,
                String defaultGuestTemplate,
                String defaultSettingTemplate,
                Map<String, Boolean> defaultSettings
        ) {
            this(defaultCenterY, maxIslandsPerGameMode, preventDeletionWithMembers,
                    defaultMemberRoleName, defaultMemberPreset, defaultAdminRoleName, defaultAdminPreset,
                    defaultGuestTemplate, defaultSettingTemplate, defaultSettings, false, true, 5);
        }
    }

    public record CoopSection(
            @Comment({"Default template key applied to temporary coop grants when none is specified."})
            @Default("roles/coop") String defaultTemplate,
            @Comment({"Default coop duration in minutes (0 means no automatic timer unless offline revocation triggers)."})
            @Range(min = 0, max = 43200)
            @Default("60") int defaultDurationMinutes,
            @Comment({"Maximum coop duration a player may request in minutes (0 disables custom ceiling check)."})
            @Range(min = 0, max = 43200)
            @Default("1440") int maxDurationMinutes,
            @Comment({"Automatically revoke temporary coop grants when the island owner goes offline."})
            @Default("true") boolean revokeOnOwnerOffline,
            @Comment({"Automatically revoke temporary coop grants when all island members (owner and members) go offline."})
            @Default("false") boolean revokeOnAllMembersOffline,
            @Comment({"Automatically revoke temporary coop grants when the temporary helper goes offline."})
            @Default("false") boolean revokeOnCoopOffline,
            @Comment({"How often (in seconds) expired coop grants are swept and recompiled."})
            @Range(min = 1, max = 300)
            @Default("10") int sweepIntervalSeconds,
            @Comment({"Notify online helpers and island owners when a temporary coop expires or is revoked on disconnect."})
            @Default("true") boolean notifyOnExpire
    ) {
    }

    public record ClearPolicy(
            @Default("false") boolean clearInventory,
            @Default("false") boolean clearEnderChest,
            @Default("false") boolean clearExperience,
            @Default("false") boolean clearEffects,
            @Default("false") boolean resetHealth,
            @Default("false") boolean resetHunger
    ) {
        public ClearPolicy(boolean clearInventory, boolean clearEnderChest, boolean clearExperience) {
            this(clearInventory, clearEnderChest, clearExperience, false, false, false);
        }

        public boolean hasAnyClear() {
            return clearInventory || clearEnderChest || clearExperience || clearEffects || resetHealth || resetHunger;
        }
    }

    public record PlayerLifecycleSection(
            @Comment({"Cleanup applied when a player voluntarily leaves an island."})
            ClearPolicy onLeave,
            @Comment({"Cleanup applied when a player is kicked from an island."})
            ClearPolicy onKicked,
            @Comment({"Cleanup applied to online team members when their island is deleted."})
            ClearPolicy onDelete,
            @Comment({"Cleanup applied to online team members when their island is reset."})
            ClearPolicy onReset,
            @Comment({"Automatically teleport joining players back to their island if they belong to one."})
            @Default("false") boolean teleportOnJoinToOwnIsland,
            @Comment({"Respawn players at their island's default home when dying inside an island world."})
            @Default("true") boolean teleportOnRespawnToIsland,
            @Comment({"Vertical block search radius around target location when finding a safe teleport landing spot."})
            @Range(min = 1, max = 32)
            @Default("8") int safeTeleportSearchRadiusY,
            @Comment({"Respect a player's valid bed or respawn anchor spawn before falling back to island home."})
            @Default("true") boolean respectBedAndAnchorRespawn,
            @Comment({"Horizontal spiral search radius (blocks) around target when vertical search finds no safe spot."})
            @Range(min = 0, max = 16)
            @Default("4") int safeTeleportSearchRadiusXZ,
            @Comment({"Place a 1-block fallback platform if no safe landing spot exists (otherwise cancel unsafe teleport)."})
            @Default("false") boolean createFallbackPlatformOnUnsafe,
            @Comment({"Seconds players must stand still before home/visit/warp teleport executes (0 disables warmup)."})
            @Range(min = 0, max = 30)
            @Default("0") int teleportWarmupSeconds,
            @Comment({"Prevent players from executing teleports while falling inside an island world."})
            @Default("true") boolean preventTeleportWhenFalling,
            @Comment({"Automatically create a default island on a player's first join if they have none."})
            @Default("false") boolean createIslandOnFirstLogin,
            @Comment({"Maximum island resets allowed per player (0 = unlimited)."})
            @Range(min = 0, max = 1000)
            @Default("0") int maxResets,
            @Comment({"Island enter/exit notice slot: NONE, CHAT, ACTION_BAR, TITLE."})
            @Default("ACTION_BAR") String enterExitDisplayMode,
            @Comment({"Commands blocked for untrusted visitors on an island (without leading slash, e.g. sethome)."})
            List<String> visitorBlockedCommands,
            @Comment({"Commands blocked while falling in an island world (e.g. spawn, home)."})
            List<String> fallingBlockedCommands
    ) {
        public PlayerLifecycleSection(
                ClearPolicy onLeave,
                ClearPolicy onKicked,
                ClearPolicy onDelete,
                ClearPolicy onReset,
                boolean teleportOnJoinToOwnIsland,
                boolean teleportOnRespawnToIsland,
                int safeTeleportSearchRadiusY
        ) {
            this(onLeave, onKicked, onDelete, onReset,
                    teleportOnJoinToOwnIsland, teleportOnRespawnToIsland, safeTeleportSearchRadiusY,
                    true, 4, false, 0, true, false, 0, "ACTION_BAR", List.of(), List.of());
        }

        public PlayerLifecycleSection(
                ClearPolicy onLeave,
                ClearPolicy onKicked,
                ClearPolicy onDelete,
                ClearPolicy onReset,
                boolean teleportOnJoinToOwnIsland,
                boolean teleportOnRespawnToIsland,
                int safeTeleportSearchRadiusY,
                boolean respectBedAndAnchorRespawn,
                int safeTeleportSearchRadiusXZ,
                boolean createFallbackPlatformOnUnsafe
        ) {
            this(onLeave, onKicked, onDelete, onReset,
                    teleportOnJoinToOwnIsland, teleportOnRespawnToIsland, safeTeleportSearchRadiusY,
                    respectBedAndAnchorRespawn, safeTeleportSearchRadiusXZ, createFallbackPlatformOnUnsafe,
                    0, true, false, 0, "ACTION_BAR", List.of(), List.of());
        }
    }

    public record PerformanceSection(
            @Range(min = 1, max = 32)
            @Default("4") int maxConcurrentCreations,
            @Range(min = 1, max = 300)
            @Default("5") int writeBehindFlushSeconds,
            @Range(min = 1, max = 16)
            @Default("4") int ioThreads,
            @Range(min = 1, max = 16)
            @Default("4") int computeThreads,
            @Range(min = 500, max = 30000)
            @Default("2500") int denyNoticeCooldownMs
    ) {
    }

    public record LimitsSection(
            @Range(min = 0, max = 10000)
            @Default("0") int maxEntitiesPerIsland,
            @Range(min = 0, max = 10000)
            @Default("0") int maxHoppersPerIsland,
            @Range(min = 0, max = 10000)
            @Default("0") int maxSpawnersPerIsland,
            @Range(min = 0, max = 10000)
            @Default("0") int maxPistonsPerIsland
    ) {
    }

    public record ClusterSection(
            @Default("false") boolean enabled,
            @Default("node-1") String nodeId,
            @Range(min = 500, max = 60000)
            @Default("3000") int pollIntervalMs,
            @Range(min = 5, max = 1440)
            @Default("60") int retentionMinutes
    ) {
    }

    public record MaintenanceSection(
            @Default("true") boolean softDeleteEnabled,
            @Range(min = 1, max = 365)
            @Default("30") int softDeleteRetentionDays,
            @Range(min = 0, max = 3650)
            @Default("0") int autoPurgeInactiveDays
    ) {
    }
}
