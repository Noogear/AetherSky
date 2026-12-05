package com.aether.sky.core.config;

import com.aether.database.DatabaseConfig;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.RequiresRestart;
import com.aether.config.annotation.Version;
import com.aether.config.paper.PaperCodecs;
import com.aether.economy.AetherEconomySPI.FundingPolicy;
import com.aether.text.ParticleSpec;
import com.aether.text.SoundSpec;
import com.aether.text.ThemePalette;
import com.aether.sky.api.visual.BorderColor;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Header({
        "AetherSky Core Configuration",
        "Native Paper & Folia Skyblock Infrastructure (1.21.4 - 26.3)"
})
@Version(value = 4, key = "config-version", autoBackup = true)
public record CoreConfig(
        @Comment({"Default language locale for core messages (e.g. zh_CN, en_US)."})
        @Default("zh_CN") Locale locale,

        @Comment({"Core administrative command registration settings (restart required when changed)."})
        CommandSection commands,

        @Comment({"Optional third-party plugin hook toggles and customization."})
        HooksSection hooks,

        EconomySection economy,

        @Comment({"Database backend and connection pool settings."})
        DatabaseConfig database,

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

        @Comment({"SQL incremental cluster synchronization across Velocity/Bungee backend nodes."})
        ClusterSection cluster,

        @Comment({"Soft-delete retention and inactive island auto-purge settings."})
        MaintenanceSection maintenance,

        @Comment({"Addon loading and configuration diagnostic logging."})
        AddonSection addons,

        @Comment({"Configurable audio and particle feedback for island lifecycle, teleportation, protection, and visual edits."})
        FeedbackSection feedback,

        @Comment({"Authoritative ecosystem ThemePalette synchronized across AetherSky, AetherMinions, AetherChests, and AetherPets."})
        ThemeSection theme
) {

    public ThemeSection effectiveTheme() {
        return theme != null ? theme : ThemeSection.DEFAULTS;
    }

    public FeedbackSection effectiveFeedback() {
        return feedback != null ? feedback : FeedbackSection.DEFAULTS;
    }

    public CommandSection effectiveCommands() {
        return commands != null ? commands : CommandSection.DEFAULTS;
    }

    public EconomySection effectiveEconomy() {
        return economy != null ? economy : EconomySection.DEFAULTS;
    }

    public HooksSection effectiveHooks() {
        return hooks != null ? hooks : HooksSection.DEFAULTS;
    }

    public WorldEngineSection effectiveWorldEngine() {
        return worldEngine != null ? worldEngine : WorldEngineSection.DEFAULTS;
    }

    public AddonSection effectiveAddons() {
        return addons != null ? addons : AddonSection.DEFAULTS;
    }


    public enum EngineMode {
        AUTO,
        FAWE_ONLY,
        NATIVE_FOLIA
    }

    @RequiresRestart("Core admin command label and aliases")
    public record CommandSection(
            @Comment({"Primary administrative command label (without leading slash)."})
            @Default("aethersky") String adminCommand,
            @Comment({"Aliases for the administrative command. An empty list uses the defaults (as, asky)."})
            List<String> adminAliases,
            @Comment({"Command description shown in /help."})
            @Default("AetherSky core administration command") String adminDescription
    ) {
        public static final CommandSection DEFAULTS = new CommandSection(
                "aethersky", List.of("as", "asky"), "AetherSky core administration command"
        );

        public String effectiveAdminCommand() {
            return adminCommand != null && !adminCommand.isBlank() ? adminCommand.trim() : "aethersky";
        }

        public List<String> effectiveAdminAliases() {
            if (adminAliases == null || adminAliases.isEmpty()) {
                return List.of("as", "asky");
            }
            return adminAliases.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .toList();
        }

        public String effectiveAdminDescription() {
            return adminDescription != null && !adminDescription.isBlank()
                    ? adminDescription.trim()
                    : "AetherSky core administration command";
        }
    }

    public record HooksSection(
            @Comment({"Register PlaceholderAPI expansion (%aethersky_*% and %rel_aethersky_*%) when PlaceholderAPI is installed."})
            @Default("true") boolean placeholderApiEnabled,
            @Comment({"Resolve external PlaceholderAPI placeholders (%...% / <papi:...>) inside messages, menus, and holograms."})
            @Default("true") boolean parseExternalPlaceholders,
            @Comment({"Short-TTL outbound cache in milliseconds for %aethersky_*% placeholders (event-invalidated on writes; 0 disables)."})
            @Range(min = 0, max = 30000, clamp = true)
            @Default("3000") long placeholderCacheTtlMs,
            @Comment({"Hook CraftEngine/ItemsAdder/Oraxen/Nexo custom block & furniture protection events."})
            @Default("true") boolean customItemProtectionEnabled,
            @Default("true") boolean vaultEconomyEnabled,
            @Default("false") boolean economyFailClosed
    ) {
        public static final HooksSection DEFAULTS = new HooksSection(true, true, 3000L, true, true, false);
    }


    public record EconomySection(
            @Default("true") boolean enabled,
            @Default("TREASURY_FIRST") FundingPolicy defaultFundingPolicy,
            @Default("$") String currencySymbol,
            @Default("#,##0.##") String numberFormat,
            @Default("false") boolean useVaultFormat,
            Costs costs
    ) {
        public static final EconomySection DEFAULTS = new EconomySection(
                true, FundingPolicy.TREASURY_FIRST, "$", "#,##0.##", false, Costs.ZERO);

        public record Costs(
                @Default("0.0") double createIsland,
                @Default("0.0") double resetIsland,
                @Default("0.0") double expandRadiusPerBlock,
                @Default("0.0") double createHome,
                @Default("0.0") double voidRescue
        ) {
            public static final Costs ZERO = new Costs(0, 0, 0, 0, 0);
        }
    }

    public record WorldEngineSection(
            @Comment({"AUTO uses FAWE on Paper and NativeFoliaWorldEngine on Folia."})
            @Default("AUTO") EngineMode mode,
            @Comment({"Set true ONLY if you installed a Folia-compatible FAWE fork."})
            @Default("false") boolean allowFaweOnFolia,
            @Range(min = 1, max = 64)
            @Default("4") int nativeChunksPerTick,
            @Range(min = 1, max = 128)
            @Default("16") int clipboardCacheSize,
            @Comment({"Per-tick millisecond budget for huge single-chunk native schematic slices (0 disables slicing)."})
            @Range(min = 0, max = 50)
            @Default("8") int nativePasteTimeBudgetMs,
            @Comment({"Ignore air blocks by default when pasting schematics."})
            @Default("true") boolean defaultIgnoreAir,
            @Comment({"Copy entities inside schematics by default."})
            @Default("true") boolean defaultCopyEntities,
            @Comment({"Copy biomes inside schematics by default."})
            @Default("true") boolean defaultCopyBiomes,
            @Comment({"Default Y-axis rotation in degrees (0, 90, 180, 270)."})
            @Default("0") int defaultRotationDegrees,
            @Comment({"Clip pasted blocks/entities strictly to the target island's protection radius and world Y bounds."})
            @Default("true") boolean clipToIslandBounds
    ) {
        public static final WorldEngineSection DEFAULTS = new WorldEngineSection(
                EngineMode.AUTO, false, 4, 16, 8,
                true, true, true, 0, true
        );
    }

    public enum VoidRescueMode {
        CURRENT_OR_OWN,
        OWN_ISLAND,
        CURRENT_ISLAND,
        SPAWN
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
            @Comment({"Suppress vanilla structure generation and /locate searches in island worlds to prevent void-world lag."})
            @Default("true") boolean disableVanillaStructuresInIslandWorlds,
            @Comment({"Prevent vanilla Ender Dragon spawning in island End worlds."})
            @Default("true") boolean disableEndDragonInIslandEnd,
            @Comment({"Allow non-player entities to travel through portals inside island worlds."})
            @Default("false") boolean allowEntityPortals,
            @Comment({"When true, admins with aethersky.bypass.protection must run /asky bypass to activate bypass mode."})
            @Default("false") boolean requireBypassToggle,
            @Comment({"Optional public spawn region inside an island world with peaceful visitor protection."})
            SpawnRegion spawnRegion,
            @Comment({"World-level default island setting overrides applied outside islands (e.g. pvp: false)."})
            Map<String, Boolean> worldDefaultSettings,
            @Comment({"Void rescue destination strategy: CURRENT_OR_OWN, OWN_ISLAND, CURRENT_ISLAND, or SPAWN."})
            @Default("CURRENT_OR_OWN") VoidRescueMode voidRescueMode,
            @Comment({"Only rescue trusted island members/coops (visitors fall or warp to spawn based on strategy)."})
            @Default("false") boolean voidRescueMembersOnly,
            @Comment({"Health damage applied upon void rescue (0.0 disables damage)."})
            @Range(min = 0, max = 20)
            @Default("0.0") double voidRescueDamage,
            @Comment({"Client world-border warning distance in blocks (0 disables red tint edge warning)."})
            @Range(min = 0, max = 64)
            @Default("0") int borderWarningDistance,
            @Comment({"Client world-border warning time in seconds (0 disables)."})
            @Range(min = 0, max = 300)
            @Default("0") int borderWarningTime
    ) {
        public static final ProtectionSection DEFAULTS = new ProtectionSection(
                true, -64, false, false, false, 1500, BorderColor.BLUE,
                true, true, false, false, SpawnRegion.DISABLED, Map.of(),
                VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0, 0
        );

        public VoidRescueMode effectiveVoidRescueMode() {
            return voidRescueMode != null ? voidRescueMode : VoidRescueMode.CURRENT_OR_OWN;
        }

        public SpawnRegion effectiveSpawnRegion() {
            return spawnRegion != null ? spawnRegion : SpawnRegion.DISABLED;
        }

        public Map<String, Boolean> effectiveWorldDefaultSettings() {
            return worldDefaultSettings != null ? worldDefaultSettings : Map.of();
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
            @Default("co-owner") String defaultAdminRoleName,
            @Comment({"Preset template key linked to the default co-owner role on new islands."})
            @Default("roles/co-owner") String defaultAdminPreset,
            @Comment({"Optional template key linked to guest permissions on newly created islands (leave blank to skip)."})
            @Default("roles/guest") String defaultGuestTemplate,
            @Comment({"Optional template key linked to environment settings on newly created islands (leave blank to skip)."})
            @Default("settings/default") String defaultSettingTemplate,
            @Comment({"Initial per-setting boolean overrides applied on newly created islands (e.g. fire-spread: false)."})
            Map<String, Boolean> defaultSettings,
            @Comment({"Bypass startup grid spacing mismatch safety check (dangerous on existing worlds!)."})
            @Default("false") boolean overrideSpacingSafetyCheck,
            @Comment({"Only paste Nether/End dimension schematics when a player first enters that dimension's portal."})
            @Default("true") boolean lazyPasteExtraDimensions,
            @Comment({"Default GameModeAddon ID used when resolving island context across multiple game modes outside an island world."})
            @Default("") String defaultGameMode,
            @Comment({"Difficulty applied to auto-created Skyblock worlds (PEACEFUL, EASY, NORMAL, HARD; leave blank to keep server default)."})
            @Default("") String defaultWorldDifficulty,
            @Comment({"GameRules automatically applied to auto-created Skyblock worlds (e.g. doFireTick: 'false', doInsomnia: 'false')."})
            Map<String, String> defaultWorldGameRules
    ) {
        public static final IslandDefaultsSection DEFAULTS = new IslandDefaultsSection(
                100, 0, false,
                "member", "roles/member",
                "co-owner", "roles/co-owner",
                "roles/guest", "settings/default", Map.of(),
                false, true, "", "", Map.of()
        );

        public Map<String, String> effectiveWorldGameRules() {
            return defaultWorldGameRules != null ? defaultWorldGameRules : Map.of();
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
        public static final CoopSection DEFAULTS = new CoopSection(
                "roles/coop", 60, 1440, true, false, false, 10, true
        );
    }

    public record ClearPolicy(
            @Default("false") boolean clearInventory,
            @Default("false") boolean clearEnderChest,
            @Default("false") boolean clearExperience,
            @Default("false") boolean clearEffects,
            @Default("false") boolean resetHealth,
            @Default("false") boolean resetHunger
    ) {
        public static final ClearPolicy NONE = new ClearPolicy(false, false, false, false, false, false);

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
            @Comment({"Island enter/exit notice slot: NONE, CHAT, ACTION_BAR, TITLE."})
            @Default("ACTION_BAR") String enterExitDisplayMode,
            @Comment({"Commands blocked for untrusted visitors on an island (without leading slash, e.g. sethome)."})
            List<String> visitorBlockedCommands,
            @Comment({"Commands blocked while falling in an island world (e.g. spawn, home)."})
            List<String> fallingBlockedCommands,
            @Comment({"Enter/exit TITLE fade-in duration in milliseconds."})
            @Range(min = 0, max = 5000)
            @Default("200") int enterTitleFadeInMs,
            @Comment({"Enter/exit TITLE stay duration in milliseconds."})
            @Range(min = 0, max = 10000)
            @Default("1800") int enterTitleStayMs,
            @Comment({"Enter/exit TITLE fade-out duration in milliseconds."})
            @Range(min = 0, max = 5000)
            @Default("400") int enterTitleFadeOutMs,
            @Comment({"Floor materials treated as hazardous when searching for a safe landing location (empty uses built-in defaults)."})
            List<String> safeTeleportHazardFloors,
            @Comment({"Feet/head materials treated as hazardous during safe teleport search (empty uses built-in defaults)."})
            List<String> safeTeleportHazardBody,
            @Comment({"Block placed under a player when createFallbackPlatformOnUnsafe creates an emergency landing block."})
            @Default("COBBLESTONE") String fallbackPlatformMaterial,
            @Comment({"Cancel active teleport warmup if the player moves to another block."})
            @Default("true") boolean cancelWarmupOnMove,
            @Comment({"Cancel active teleport warmup if the player takes damage."})
            @Default("true") boolean cancelWarmupOnDamage,
            @Comment({"Minimum fallDistance before falling restrictions/blocking trigger in island worlds."})
            @Range(min = 0.1, max = 64.0)
            @Default("2.5") float fallingThreshold,
            @Comment({"Target GameModeAddon ID used when createIslandOnFirstLogin triggers (blank = default game mode)."})
            @Default("") String firstLoginGameMode
    ) {
        public static final PlayerLifecycleSection DEFAULTS = new PlayerLifecycleSection(
                ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE,
                false, true, 8, true, 4, false, 0, true, false, "ACTION_BAR", List.of(), List.of(),
                200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                true, true, 2.5f, ""
        );
    }

    public record PerformanceSection(
            @RequiresRestart("Maximum concurrent island creation permits")
            @Range(min = 1, max = 32)
            @Default("4") int maxConcurrentCreations,
            @Range(min = 1, max = 300)
            @Default("5") int writeBehindFlushSeconds,
            @RequiresRestart("Async I/O worker pool size")
            @Range(min = 1, max = 16)
            @Default("4") int ioThreads,
            @RequiresRestart("Async compute worker pool size")
            @Range(min = 1, max = 16)
            @Default("4") int computeThreads,
            @Range(min = 500, max = 30000)
            @Default("2500") int denyNoticeCooldownMs
    ) {
    }

    public enum ClusterTransport {
        SQL,
        REDIS
    }

    public record SpawnRegion(
            @Default("false") boolean enabled,
            @Default("") String worldName,
            @Default("0") int centerX,
            @Default("0") int centerZ,
            @Range(min = 0, max = 2048)
            @Default("64") int radius,
            @Comment({"Permission keys allowed for visitors inside the spawn region (e.g. teleport_home, elytra_glide, portal_use, interact_block)."})
            List<String> allowedPermissions
    ) {
        public static final List<String> DEFAULT_ALLOWED_PERMISSIONS =
                List.of("teleport_home", "elytra_glide", "portal_use", "interact_block");

        public static final SpawnRegion DISABLED = new SpawnRegion(
                false, "", 0, 0, 64, DEFAULT_ALLOWED_PERMISSIONS
        );

        public List<String> effectiveAllowedPermissions() {
            return allowedPermissions != null ? allowedPermissions : DEFAULT_ALLOWED_PERMISSIONS;
        }

        public boolean contains(String world, int blockX, int blockZ) {
            if (!enabled || world == null || worldName == null || worldName.isBlank() || !worldName.equals(world)) {
                return false;
            }
            return Math.abs(blockX - centerX) <= radius && Math.abs(blockZ - centerZ) <= radius;
        }
    }

    public record ClusterSection(
            @RequiresRestart("Enable or disable cluster synchronization")
            @Default("false") boolean enabled,
            @RequiresRestart("Cluster node identifier")
            @Default("node-1") String nodeId,
            @RequiresRestart("Cluster sync transport")
            @Comment({"Cluster sync transport: SQL (changelog polling) or REDIS (low-latency Pub/Sub + SET NX PX locks)."})
            @Default("SQL") ClusterTransport transport,
            @Range(min = 500, max = 60000)
            @Default("3000") int pollIntervalMs,
            @Range(min = 5, max = 1440)
            @Default("60") int retentionMinutes,
            @RequiresRestart("Redis connection host")
            @Default("127.0.0.1") String redisHost,
            @RequiresRestart("Redis connection port")
            @Range(min = 1, max = 65535)
            @Default("6379") int redisPort,
            @RequiresRestart("Redis ACL username")
            @Comment({"Optional Redis 6+ ACL username (leave blank for legacy password-only AUTH)."})
            @Default("") String redisUsername,
            @RequiresRestart("Redis password")
            @Default("") String redisPassword,
            @RequiresRestart("Redis database index")
            @Comment({"Redis database index (0-15) selected after connecting."})
            @Range(min = 0, max = 15)
            @Default("0") int redisDatabase,
            @RequiresRestart("Redis TLS flag")
            @Comment({"Enable TLS/SSL for Redis connections."})
            @Default("false") boolean redisUseTls,
            @RequiresRestart("Redis timeout")
            @Comment({"Socket connect and command read timeout in milliseconds for Redis."})
            @Range(min = 500, max = 30000)
            @Default("3000") int redisTimeoutMs,
            @RequiresRestart("Redis pub/sub channel")
            @Default("aethersky:sync") String redisChannel
    ) {
        public ClusterTransport effectiveTransport() {
            return transport != null ? transport : ClusterTransport.SQL;
        }
    }

    public record MaintenanceSection(
            @Default("true") boolean softDeleteEnabled,
            @Range(min = 1, max = 365)
            @Default("30") int softDeleteRetentionDays,
            @Range(min = 0, max = 3650)
            @Default("0") int autoPurgeInactiveDays,
            @Comment({"Automatically capture a terrain schematic snapshot before resetting an island."})
            @Default("false") boolean autoSnapshotBeforeReset,
            @Comment({"Automatically capture a terrain schematic snapshot before deleting an island."})
            @Default("false") boolean autoSnapshotBeforeDelete,
            @Comment({"Maximum terrain snapshots retained per island (oldest pruned automatically; 0 disables pruning)."})
            @Range(min = 0, max = 50)
            @Default("5") int maxSnapshotsPerIsland,
            @Comment({"Audit log retention in days (0 disables automatic audit pruning)."})
            @Range(min = 0, max = 3650)
            @Default("90") int auditRetentionDays,
            @Comment({"Interval in minutes for periodic housekeeping (audit/cooldown/lock/tp cleanup)."})
            @Range(min = 5, max = 1440)
            @Default("60") int housekeepingIntervalMinutes,
            @Comment({"Interval in minutes for automatic database JSON snapshot backups (0 disables auto-backup)."})
            @Range(min = 0, max = 43200)
            @Default("0") int autoBackupIntervalMinutes,
            @Comment({"Maximum automatic database backup files retained in backups/ (oldest pruned automatically; 0 disables pruning)."})
            @Range(min = 0, max = 100)
            @Default("7") int autoBackupRetention,
            @Comment({"Check GitHub Releases asynchronously on startup for newer AetherSky versions."})
            @Default("true") boolean checkUpdates
    ) {
        public static final MaintenanceSection DEFAULTS = new MaintenanceSection(
                true, 30, 0, false, false, 5, 90, 60, 0, 7, true
        );
    }

    public record FeedbackSection(
            @Default("minecraft:ui.toast.challenge_complete;0.9;1.0") SoundSpec islandCreateSound,
            @Default("HAPPY_VILLAGER;12;0.5;0.05") ParticleSpec islandCreateParticle,
            @Default("minecraft:entity.player.levelup;0.8;1.1") SoundSpec islandResetSound,
            @Default("PORTAL;16;0.6;0.05") ParticleSpec islandResetParticle,
            @Default("minecraft:block.note_block.pling;0.6;1.2") SoundSpec teleportWarmupSound,
            @Default("minecraft:entity.enderman.teleport;0.7;1.0") SoundSpec teleportSuccessSound,
            @Default("minecraft:entity.villager.no;0.7;1.0") SoundSpec teleportCancelSound,
            @Default("PORTAL;12;0.4;0.05") ParticleSpec teleportParticle,
            @Default("minecraft:entity.enderman.teleport;0.8;1.2") SoundSpec voidRescueSound,
            @Default("CLOUD;12;0.4;0.04") ParticleSpec voidRescueParticle,
            @Default("minecraft:entity.villager.no;0.5;1.1") SoundSpec permissionDenySound,
            @Default("minecraft:entity.player.levelup;0.7;1.3") SoundSpec radiusChangeSound,
            @Default("END_ROD;10;0.5;0.02") ParticleSpec radiusChangeParticle
    ) {
        public static final FeedbackSection DEFAULTS = new FeedbackSection(
                SoundSpec.parse("minecraft:ui.toast.challenge_complete;0.9;1.0"),
                ParticleSpec.parse("HAPPY_VILLAGER;12;0.5;0.05"),
                SoundSpec.parse("minecraft:entity.player.levelup;0.8;1.1"),
                ParticleSpec.parse("PORTAL;16;0.6;0.05"),
                SoundSpec.parse("minecraft:block.note_block.pling;0.6;1.2"),
                SoundSpec.parse("minecraft:entity.enderman.teleport;0.7;1.0"),
                SoundSpec.parse("minecraft:entity.villager.no;0.7;1.0"),
                ParticleSpec.parse("PORTAL;12;0.4;0.05"),
                SoundSpec.parse("minecraft:entity.enderman.teleport;0.8;1.2"),
                ParticleSpec.parse("CLOUD;12;0.4;0.04"),
                SoundSpec.parse("minecraft:entity.villager.no;0.5;1.1"),
                SoundSpec.parse("minecraft:entity.player.levelup;0.7;1.3"),
                ParticleSpec.parse("END_ROD;10;0.5;0.02")
        );

        public FeedbackSection {
            if (islandCreateSound == null) islandCreateSound = SoundSpec.NONE;
            if (islandCreateParticle == null) islandCreateParticle = ParticleSpec.NONE;
            if (islandResetSound == null) islandResetSound = SoundSpec.NONE;
            if (islandResetParticle == null) islandResetParticle = ParticleSpec.NONE;
            if (teleportWarmupSound == null) teleportWarmupSound = SoundSpec.NONE;
            if (teleportSuccessSound == null) teleportSuccessSound = SoundSpec.NONE;
            if (teleportCancelSound == null) teleportCancelSound = SoundSpec.NONE;
            if (teleportParticle == null) teleportParticle = ParticleSpec.NONE;
            if (voidRescueSound == null) voidRescueSound = SoundSpec.NONE;
            if (voidRescueParticle == null) voidRescueParticle = ParticleSpec.NONE;
            if (permissionDenySound == null) permissionDenySound = SoundSpec.NONE;
            if (radiusChangeSound == null) radiusChangeSound = SoundSpec.NONE;
            if (radiusChangeParticle == null) radiusChangeParticle = ParticleSpec.NONE;
        }
    }

    public record AddonSection(
            @Comment({"Log configuration schema diagnostics produced when loading addon configs."})
            @Default("true") boolean logConfigDiagnostics
    ) {
        public static final AddonSection DEFAULTS = new AddonSection(true);
    }

    public record ThemeSection(
            @Default("#38BDF8") String primary,
            @Default("#5EEAD4") String accent,
            @Default("#4ADE80") String ok,
            @Default("#FACC15") String warn,
            @Default("#F87171") String err,
            @Default("#94A3B8") String muted,
            @Default("#FDE047") String cmd
    ) {
        public static final ThemeSection DEFAULTS = new ThemeSection(
                "#38BDF8", "#5EEAD4", "#4ADE80", "#FACC15", "#F87171", "#94A3B8", "#FDE047"
        );

        public ThemePalette toPalette() {
            return new ThemePalette(
                    ThemePalette.parseColor(primary, ThemePalette.DEFAULT.primary()),
                    ThemePalette.parseColor(accent, ThemePalette.DEFAULT.accent()),
                    ThemePalette.parseColor(ok, ThemePalette.DEFAULT.ok()),
                    ThemePalette.parseColor(warn, ThemePalette.DEFAULT.warn()),
                    ThemePalette.parseColor(err, ThemePalette.DEFAULT.err()),
                    ThemePalette.parseColor(muted, ThemePalette.DEFAULT.muted()),
                    ThemePalette.parseColor(cmd, ThemePalette.DEFAULT.cmd())
            );
        }
    }
}
