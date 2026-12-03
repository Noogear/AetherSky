package com.aether.sky.core.config;

import com.aether.common.format.NumberFormatConfig;
import com.aether.database.DatabaseConfig;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.RequiresRestart;
import com.aether.config.annotation.Version;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.paper.ParticleSpec;
import com.aether.config.paper.SoundSpec;
import com.aether.hologram.HologramDisplayOptions;
import com.aether.sky.api.visual.BorderColor;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Header({
        "AetherSky Core Configuration",
        "Native Paper & Folia Skyblock Infrastructure (1.21.4 - 26.3)"
})
@Version(value = 3, key = "config-version", autoBackup = true)
public record CoreConfig(
        @Comment({"Default language locale for core messages (e.g. zh_CN, en_US)."})
        @Default("zh_CN") Locale locale,

        @Comment({"Core administrative command registration settings (restart required when changed)."})
        CommandSection commands,

        @Comment({"Optional third-party plugin hook toggles and customization."})
        HooksSection hooks,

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

        @Comment({"Basic per-island entity and high-frequency block caps (0 disables)."})
        LimitsSection limits,

        @Comment({"SQL incremental cluster synchronization across Velocity/Bungee backend nodes."})
        ClusterSection cluster,

        @Comment({"Soft-delete retention and inactive island auto-purge settings."})
        MaintenanceSection maintenance,

        @Comment({"Vault economy charges for island actions (0 disables charge)."})
        EconomySection economy,

        @Comment({"Blueprint & schematic paste/capture defaults, island bounds clipping, and preview settings."})
        BlueprintSection blueprints,

        @Comment({"Packet-based hologram and island NPC limits, view distances, and default guide NPC."})
        VisualSection visuals,

        @Comment({"Addon loading, bundled addon auto-extraction, and configuration diagnostic logging."})
        AddonSection addons,

        @Comment({"Configurable audio and particle feedback for island lifecycle, teleportation, protection, and visual edits."})
        FeedbackSection feedback,

        @Comment({"UI dialog/chest presentation defaults and formatted number/currency rules."})
        UiSection ui
) {

    public CoreConfig(
            Locale locale,
            CommandSection commands,
            HooksSection hooks,
            DatabaseConfig database,
            WorldEngineSection worldEngine,
            ProtectionSection protection,
            IslandDefaultsSection islandDefaults,
            CoopSection coop,
            PlayerLifecycleSection playerLifecycle,
            PerformanceSection performance,
            LimitsSection limits,
            ClusterSection cluster,
            MaintenanceSection maintenance,
            EconomySection economy,
            BlueprintSection blueprints,
            VisualSection visuals,
            AddonSection addons
    ) {
        this(
                locale, commands, hooks, database, worldEngine, protection, islandDefaults,
                coop, playerLifecycle, performance, limits, cluster, maintenance,
                economy, blueprints, visuals, addons, FeedbackSection.DEFAULTS, UiSection.DEFAULTS
        );
    }

    public FeedbackSection effectiveFeedback() {
        return feedback != null ? feedback : FeedbackSection.DEFAULTS;
    }

    public UiSection effectiveUi() {
        return ui != null ? ui : UiSection.DEFAULTS;
    }

    public CommandSection effectiveCommands() {
        return commands != null ? commands : CommandSection.DEFAULTS;
    }

    public HooksSection effectiveHooks() {
        return hooks != null ? hooks : HooksSection.DEFAULTS;
    }

    public EconomySection effectiveEconomy() {
        return economy != null ? economy : EconomySection.DEFAULTS;
    }

    public BlueprintSection effectiveBlueprints() {
        return blueprints != null ? blueprints : BlueprintSection.DEFAULTS;
    }

    public VisualSection effectiveVisuals() {
        return visuals != null ? visuals : VisualSection.DEFAULTS;
    }

    public AddonSection effectiveAddons() {
        return addons != null ? addons : AddonSection.DEFAULTS;
    }


    public enum EngineMode {
        AUTO,
        FAWE_ONLY,
        NATIVE_FOLIA
    }

    public enum ChargeTarget {
        ACTOR,
        OWNER
    }

    @RequiresRestart("Core admin command label and aliases")
    public record CommandSection(
            @Comment({"Primary administrative command label (without leading slash)."})
            @Default("aethersky") String adminCommand,
            @Comment({"Aliases for the administrative command."})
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
            if (adminAliases == null) {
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
            @RequiresRestart("PlaceholderAPI expansion registration")
            @Comment({"Register PlaceholderAPI expansion (%aethersky_*%) when PlaceholderAPI is installed."})
            @Default("true") boolean placeholderApiEnabled,
            @RequiresRestart("WorldGuard custom flag registration")
            @Comment({"Hook WorldGuard custom flag integration when WorldGuard is installed."})
            @Default("true") boolean worldGuardEnabled,
            @RequiresRestart("WorldGuard custom flag identifier")
            @Comment({"Custom WorldGuard state flag name registered by AetherSky."})
            @Default("aethersky-allow") String worldGuardFlagName,
            @Comment({"Render island boundaries on BlueMap when BlueMap is installed."})
            @Default("true") boolean blueMapEnabled,
            @Comment({"Marker set display label used on BlueMap."})
            @Default("AetherSky Islands") String blueMapMarkerSetLabel,
            @Comment({"Render island boundaries on Dynmap when Dynmap is installed."})
            @Default("true") boolean dynmapEnabled,
            @Comment({"Marker set display label used on Dynmap."})
            @Default("AetherSky Islands") String dynmapMarkerSetLabel,
            @Comment({"Check Essentials/CMI AFK status for island activity and fly rules."})
            @Default("true") boolean afkCheckEnabled,
            @Comment({"Hook ItemsAdder/Oraxen/Nexo/CraftEngine custom block & furniture protection events."})
            @Default("true") boolean customItemProtectionEnabled,
            @Comment({"Hook Vault Economy provider when Vault is installed."})
            @Default("true") boolean vaultEconomyEnabled,
            @Comment({"Marker label format for named islands on BlueMap/Dynmap (placeholders: {island}, {owner})."})
            @Default("{island} ({owner})") String mapMarkerLabelTemplate,
            @Comment({"Marker label format for unnamed islands on BlueMap/Dynmap (placeholder: {owner})."})
            @Default("{owner}'s Island") String mapMarkerUntitledTemplate
    ) {
        public HooksSection(
                boolean placeholderApiEnabled,
                boolean worldGuardEnabled,
                String worldGuardFlagName,
                boolean blueMapEnabled,
                String blueMapMarkerSetLabel,
                boolean dynmapEnabled,
                String dynmapMarkerSetLabel,
                boolean afkCheckEnabled,
                boolean customItemProtectionEnabled
        ) {
            this(
                    placeholderApiEnabled, worldGuardEnabled, worldGuardFlagName,
                    blueMapEnabled, blueMapMarkerSetLabel,
                    dynmapEnabled, dynmapMarkerSetLabel,
                    afkCheckEnabled, customItemProtectionEnabled,
                    true, "{island} ({owner})", "{owner}'s Island"
            );
        }

        public static final HooksSection DEFAULTS = new HooksSection(
                true, true, "aethersky-allow",
                true, "AetherSky Islands",
                true, "AetherSky Islands",
                true, true,
                true, "{island} ({owner})", "{owner}'s Island"
        );

        public String effectiveMapMarkerLabel(@Nullable String islandName, String ownerName) {
            String safeOwner = ownerName != null && !ownerName.isBlank() ? ownerName : "Unknown";
            if (islandName != null && !islandName.isBlank()) {
                String tpl = (mapMarkerLabelTemplate != null && !mapMarkerLabelTemplate.isBlank())
                        ? mapMarkerLabelTemplate : "{island} ({owner})";
                return tpl.replace("{island}", islandName.trim()).replace("{owner}", safeOwner);
            }
            String untitled = (mapMarkerUntitledTemplate != null && !mapMarkerUntitledTemplate.isBlank())
                    ? mapMarkerUntitledTemplate : "{owner}'s Island";
            return untitled.replace("{owner}", safeOwner);
        }

        public String effectiveWorldGuardFlagName() {
            return worldGuardFlagName != null && !worldGuardFlagName.isBlank()
                    ? worldGuardFlagName.trim() : "aethersky-allow";
        }

        public String effectiveBlueMapMarkerSetLabel() {
            return blueMapMarkerSetLabel != null && !blueMapMarkerSetLabel.isBlank()
                    ? blueMapMarkerSetLabel.trim() : "AetherSky Islands";
        }

        public String effectiveDynmapMarkerSetLabel() {
            return dynmapMarkerSetLabel != null && !dynmapMarkerSetLabel.isBlank()
                    ? dynmapMarkerSetLabel.trim() : "AetherSky Islands";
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
            @Default("8") int nativePasteTimeBudgetMs
    ) {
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
            @Comment({"Allow players with BUCKET_USE permission to right-click obsidian with an empty bucket to scoop lava."})
            @Default("false") boolean enableObsidianToLava,
            @Comment({"Suppress vanilla structure generation and /locate searches in island worlds to prevent void-world lag."})
            @Default("true") boolean disableVanillaStructuresInIslandWorlds,
            @Comment({"Prevent vanilla Ender Dragon spawning in island End worlds."})
            @Default("true") boolean disableEndDragonInIslandEnd,
            @Comment({"Allow non-player entities to travel through portals inside island worlds."})
            @Default("false") boolean allowEntityPortals,
            @Comment({"When true, admins with aethersky.admin.bypass must run /asky bypass to activate bypass mode."})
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
            @Comment({"Economy fee charged upon void rescue (0.0 disables fee)."})
            @Range(min = 0, max = 1000000)
            @Default("0.0") double voidRescueCost,
            @Comment({"Client world-border warning distance in blocks (0 disables red tint edge warning)."})
            @Range(min = 0, max = 64)
            @Default("0") int borderWarningDistance,
            @Comment({"Client world-border warning time in seconds (0 disables)."})
            @Range(min = 0, max = 300)
            @Default("0") int borderWarningTime,
            @Comment({"Client time ticks applied when an island's time-lock-day setting is enabled (0-24000, default 6000)."})
            @Range(min = 0, max = 24000)
            @Default("6000") long timeLockDayTicks,
            @Comment({"Client time ticks applied when an island's time-lock-night setting is enabled (0-24000, default 18000)."})
            @Range(min = 0, max = 24000)
            @Default("18000") long timeLockNightTicks
    ) {
        public ProtectionSection(
                boolean voidTeleportEnabled,
                int voidTeleportY,
                boolean allowOffIslandInteract,
                boolean restrictPlayerMovement,
                boolean enablePortalRouting,
                int portalCooldownMs,
                BorderColor defaultBorderColor,
                boolean enableObsidianToLava,
                boolean disableVanillaStructuresInIslandWorlds,
                boolean disableEndDragonInIslandEnd,
                boolean allowEntityPortals,
                boolean requireBypassToggle,
                SpawnRegion spawnRegion,
                Map<String, Boolean> worldDefaultSettings
        ) {
            this(
                    voidTeleportEnabled, voidTeleportY, allowOffIslandInteract, restrictPlayerMovement,
                    enablePortalRouting, portalCooldownMs, defaultBorderColor, enableObsidianToLava,
                    disableVanillaStructuresInIslandWorlds, disableEndDragonInIslandEnd, allowEntityPortals,
                    requireBypassToggle, spawnRegion, worldDefaultSettings,
                    VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0.0, 0, 0, 6000L, 18000L
            );
        }

        public static final ProtectionSection DEFAULTS = new ProtectionSection(
                true, -64, false, false, false, 1500, BorderColor.BLUE, false,
                true, true, false, false, SpawnRegion.DISABLED, Map.of(),
                VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0.0, 0, 0, 6000L, 18000L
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
            @Comment({"Maximum named warps allowed per island."})
            @Range(min = 0, max = 50)
            @Default("5") int maxWarps,
            @Comment({"Difficulty applied to auto-created Skyblock worlds (PEACEFUL, EASY, NORMAL, HARD; leave blank to keep server default)."})
            @Default("") String defaultWorldDifficulty,
            @Comment({"GameRules automatically applied to auto-created Skyblock worlds (e.g. doFireTick: 'false', doInsomnia: 'false')."})
            Map<String, String> defaultWorldGameRules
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
                Map<String, Boolean> defaultSettings,
                boolean overrideSpacingSafetyCheck,
                boolean lazyPasteExtraDimensions,
                int maxWarps
        ) {
            this(
                    defaultCenterY, maxIslandsPerGameMode, preventDeletionWithMembers,
                    defaultMemberRoleName, defaultMemberPreset, defaultAdminRoleName, defaultAdminPreset,
                    defaultGuestTemplate, defaultSettingTemplate, defaultSettings,
                    overrideSpacingSafetyCheck, lazyPasteExtraDimensions, maxWarps, "", Map.of()
            );
        }

        public static final IslandDefaultsSection DEFAULTS = new IslandDefaultsSection(
                100, 0, false,
                "member", "roles/member",
                "co-owner", "roles/co-owner",
                "roles/guest", "settings/default", Map.of(),
                false, true, 5, "", Map.of()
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
            @Default("true") boolean notifyOnExpire,
            @Comment({"Include active temporary coop helpers when delivering island team chat messages."})
            @Default("false") boolean includeCoopInTeamChat,
            @Comment({"Default duration (minutes) added when clicking extend-coop in the GUI or chat."})
            @Range(min = 1, max = 1440)
            @Default("30") int quickExtendMinutes
    ) {
        public CoopSection(
                String defaultTemplate,
                int defaultDurationMinutes,
                int maxDurationMinutes,
                boolean revokeOnOwnerOffline,
                boolean revokeOnAllMembersOffline,
                boolean revokeOnCoopOffline,
                int sweepIntervalSeconds,
                boolean notifyOnExpire
        ) {
            this(
                    defaultTemplate, defaultDurationMinutes, maxDurationMinutes,
                    revokeOnOwnerOffline, revokeOnAllMembersOffline, revokeOnCoopOffline,
                    sweepIntervalSeconds, notifyOnExpire, false, 30
            );
        }

        public static final CoopSection DEFAULTS = new CoopSection(
                "roles/coop", 60, 1440, true, false, false, 10, true, false, 30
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
            @Comment({"Maximum island resets allowed per player (0 = unlimited)."})
            @Range(min = 0, max = 1000)
            @Default("0") int maxResets,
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
            @Comment({"Target GameModeAddon ID used when createIslandOnFirstLogin triggers (blank = first loaded addon)."})
            @Default("") String firstLoginGameMode,
            @Comment({"Default blueprint ID used when createIslandOnFirstLogin triggers (blank = addon default)."})
            @Default("") String firstLoginDefaultBlueprint
    ) {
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
                boolean createFallbackPlatformOnUnsafe,
                int teleportWarmupSeconds,
                boolean preventTeleportWhenFalling,
                boolean createIslandOnFirstLogin,
                int maxResets,
                String enterExitDisplayMode,
                List<String> visitorBlockedCommands,
                List<String> fallingBlockedCommands
        ) {
            this(
                    onLeave, onKicked, onDelete, onReset,
                    teleportOnJoinToOwnIsland, teleportOnRespawnToIsland, safeTeleportSearchRadiusY,
                    respectBedAndAnchorRespawn, safeTeleportSearchRadiusXZ, createFallbackPlatformOnUnsafe,
                    teleportWarmupSeconds, preventTeleportWhenFalling, createIslandOnFirstLogin,
                    maxResets, enterExitDisplayMode, visitorBlockedCommands, fallingBlockedCommands,
                    200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                    true, true, 2.5f, "", ""
            );
        }

        public static final PlayerLifecycleSection DEFAULTS = new PlayerLifecycleSection(
                ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE, ClearPolicy.NONE,
                false, true, 8, true, 4, false, 0, true, false, 0, "ACTION_BAR", List.of(), List.of(),
                200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                true, true, 2.5f, "", ""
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

    public record LimitsSection(
            @Range(min = 0, max = 10000)
            @Default("0") int maxEntitiesPerIsland,
            @Comment({"Per-material block caps per island (e.g. HOPPER: 32, SPAWNER: 16, OBSERVER: 64). 0 or absent disables cap."})
            Map<String, Integer> blockLimits,
            @Comment({"Per-entity-type caps per island (e.g. VILLAGER: 20, ARMOR_STAND: 16). 0 or absent disables cap."})
            Map<String, Integer> entityLimits
    ) {
        public Map<String, Integer> effectiveBlockLimits() {
            return blockLimits != null ? blockLimits : Map.of();
        }

        public Map<String, Integer> effectiveEntityLimits() {
            return entityLimits != null ? entityLimits : Map.of();
        }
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

    public record EconomySection(
            @Comment({"Enable Vault economy charges when Vault and an economy provider are present."})
            @Default("true") boolean enabled,
            @Comment({"Who pays for paid island operations (setHome, setWarp, setBiome, expandRadius, reset): ACTOR or OWNER."})
            @Default("ACTOR") ChargeTarget chargeTarget,
            @Comment({"Base cost to create a new island (added on top of blueprint bundle cost)."})
            @Default("0.0") double createIslandCost,
            @Comment({"Base cost to reset an island."})
            @Default("0.0") double resetIslandCost,
            @Comment({"Cost to change an island biome."})
            @Default("0.0") double changeBiomeCost,
            @Comment({"Cost per block when expanding island protection radius."})
            @Default("0.0") double expandRadiusCostPerBlock,
            @Comment({"Cost to create a new island warp."})
            @Default("0.0") double createWarpCost,
            @Comment({"Cost to create a new named home (beyond default)."})
            @Default("0.0") double createHomeCost,
            @Comment({"Permission node exempting players from economy charges."})
            @Default("aethersky.economy.bypass") String bypassPermission,
            @Comment({"Fallback currency symbol when Vault formatting is unavailable."})
            @Default("$") String currencySymbol
    ) {
        public static final EconomySection DEFAULTS = new EconomySection(
                true, ChargeTarget.ACTOR, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, "aethersky.economy.bypass", "$"
        );

        public ChargeTarget effectiveChargeTarget() {
            return chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
        }
    }

    public record BlueprintSection(
            @Comment({"Ignore air blocks by default when pasting schematics."})
            @Default("true") boolean defaultIgnoreAir,
            @Comment({"Copy entities inside schematics by default."})
            @Default("true") boolean defaultCopyEntities,
            @Comment({"Copy biomes inside schematics by default."})
            @Default("true") boolean defaultCopyBiomes,
            @Comment({"Default Y-axis rotation in degrees (0, 90, 180, 270)."})
            @Default("0") int defaultRotationDegrees,
            @Comment({"Clip pasted blocks/entities strictly to the target island's protection radius and world Y bounds."})
            @Default("true") boolean clipToIslandBounds,
            @Comment({"Maximum blocks allowed per /asky schem save cuboid capture."})
            @Range(min = 1000, max = 20000000)
            @Default("2000000") int maxCaptureBlocks,
            @Comment({"Allow players to preview blueprint bundles with client-side ghost blocks."})
            @Default("true") boolean previewEnabled,
            @Comment({"Duration in seconds before an active blueprint preview ends automatically."})
            @Range(min = 5, max = 600)
            @Default("60") int previewDurationSeconds,
            @Comment({"Maximum non-air blocks rendered during a client-side blueprint preview."})
            @Range(min = 100, max = 200000)
            @Default("50000") int previewMaxBlocks,
            @Comment({"Show particle cuboid outlines during /asky schem selection."})
            @Default("true") boolean selectionParticleEnabled,
            @Comment({"Tick interval between selection particle outline refreshes."})
            @Range(min = 5, max = 100)
            @Default("20") int selectionParticleIntervalTicks,
            @Comment({"Save /asky schem save files into the selected GameModeAddon schematics directory when specified."})
            @Default("true") boolean saveToGameModeDirectory,
            @Comment({"Render blueprint previews as an in-place 3D scaled BlockDisplay hologram model (requires PacketEvents; falls back to chunk-safe ghost blocks)."})
            @Default("true") boolean previewUseHologramModel,
            @Comment({"Target width/height in blocks for the scaled 3D hologram preview model."})
            @Range(min = 1, max = 16)
            @Default("4") int previewModelTargetSize,
            @Comment({"Slowly rotate the 3D hologram preview model around the Y axis."})
            @Default("true") boolean previewModelRotate,
            @Range(min = 50, max = 5000)
            @Comment({"Maximum surface blocks rendered inside a 3D hologram preview model."})
            @Default("1200") int previewMaxModelBlocks,
            @Comment({"Block material used for the 6-face Dominion-style selection wall (PacketEvents BlockDisplay)."})
            @Default("LIGHT_BLUE_STAINED_GLASS") String selectionWallMaterial,
            @Comment({"Item material used for /asky schem wand."})
            @Default("GOLDEN_HOE") String selectionWandMaterial,
            @Comment({"Whether the /is create and /is reset blueprint GUI displays Vault cost in item lore."})
            @Default("true") boolean showBlueprintCostInLore,
            @Comment({"Whether the /is create and /is reset blueprint GUI shows a right-click preview hint in item lore."})
            @Default("true") boolean showBlueprintPreviewHint,
            @Comment({"Dust particle color (hex #RRGGBB) used for schematic cuboid outline edges."})
            @Default("#00B4FF") String selectionEdgeParticleColor,
            @Comment({"Dust particle color (hex #RRGGBB) used for schematic origin marker particles."})
            @Default("#55FF55") String selectionOriginParticleColor,
            @Comment({"Particle density per block along selection cuboid edges."})
            @Range(min = 0.5, max = 10.0)
            @Default("3.0") double selectionEdgeParticleDensity,
            @Comment({"Block material used for the radius expansion preview wall overlay."})
            @Default("LIME_STAINED_GLASS") String radiusPreviewMaterial,
            @Comment({"Duration in ticks (20 = 1s) that the radius expansion preview remains visible."})
            @Range(min = 20, max = 600)
            @Default("100") int radiusPreviewDurationTicks,
            @Comment({"Relative Y floor offset below player Y for the radius preview overlay."})
            @Range(min = -32, max = 0)
            @Default("-4") int radiusPreviewMinOffsetY,
            @Comment({"Relative Y ceiling offset above player Y for the radius preview overlay."})
            @Range(min = 1, max = 64)
            @Default("16") int radiusPreviewMaxOffsetY
    ) {
        public BlueprintSection(
                boolean defaultIgnoreAir,
                boolean defaultCopyEntities,
                boolean defaultCopyBiomes,
                int defaultRotationDegrees,
                boolean clipToIslandBounds,
                int maxCaptureBlocks,
                boolean previewEnabled,
                int previewDurationSeconds,
                int previewMaxBlocks,
                boolean selectionParticleEnabled,
                int selectionParticleIntervalTicks,
                boolean saveToGameModeDirectory,
                boolean previewUseHologramModel,
                int previewModelTargetSize,
                boolean previewModelRotate,
                int previewMaxModelBlocks,
                String selectionWallMaterial,
                String selectionWandMaterial,
                boolean showBlueprintCostInLore,
                boolean showBlueprintPreviewHint
        ) {
            this(
                    defaultIgnoreAir, defaultCopyEntities, defaultCopyBiomes, defaultRotationDegrees,
                    clipToIslandBounds, maxCaptureBlocks, previewEnabled, previewDurationSeconds,
                    previewMaxBlocks, selectionParticleEnabled, selectionParticleIntervalTicks,
                    saveToGameModeDirectory, previewUseHologramModel, previewModelTargetSize,
                    previewModelRotate, previewMaxModelBlocks, selectionWallMaterial, selectionWandMaterial,
                    showBlueprintCostInLore, showBlueprintPreviewHint,
                    "#00B4FF", "#55FF55", 3.0, "LIME_STAINED_GLASS", 100, -4, 16
            );
        }

        public static final BlueprintSection DEFAULTS = new BlueprintSection(
                true, true, true, 0, true, 2_000_000, true, 60, 50_000, true, 20, true,
                true, 4, true, 1200, "LIGHT_BLUE_STAINED_GLASS", "GOLDEN_HOE", true, true,
                "#00B4FF", "#55FF55", 3.0, "LIME_STAINED_GLASS", 100, -4, 16
        );

        public Material effectiveRadiusPreviewMaterial() {
            if (radiusPreviewMaterial != null && !radiusPreviewMaterial.isBlank()) {
                Material matched = Material.matchMaterial(radiusPreviewMaterial.trim().toUpperCase(Locale.ROOT));
                if (matched != null && (org.bukkit.Bukkit.getServer() == null || matched.isBlock())) {
                    return matched;
                }
            }
            return Material.LIME_STAINED_GLASS;
        }
    }

    public record VisualSection(
            @Comment({"Enable packet-based island holograms (requires PacketEvents)."})
            @Default("true") boolean hologramsEnabled,
            @Comment({"Maximum custom holograms allowed per island."})
            @Range(min = 0, max = 100)
            @Default("5") int maxHologramsPerIsland,
            @Comment({"View distance in blocks for packet-based holograms."})
            @Range(min = 8, max = 128)
            @Default("48.0") double hologramViewDistance,
            @Comment({"Line separator string used when creating multi-line holograms via commands."})
            @Default("|") String hologramLineDelimiter,
            @Comment({"Enable packet-based island NPCs (requires PacketEvents)."})
            @Default("true") boolean npcsEnabled,
            @Comment({"Maximum custom NPCs allowed per island."})
            @Range(min = 0, max = 50)
            @Default("3") int maxNpcsPerIsland,
            @Comment({"View distance in blocks for packet-based NPCs."})
            @Range(min = 8, max = 128)
            @Default("48.0") double npcViewDistance,
            @Comment({"Default player command dispatched when clicking an NPC without an explicit command."})
            @Default("is panel") String npcDefaultClickCommand,
            @Comment({"Spawn a default guide NPC on newly created islands when PacketEvents is active."})
            @Default("false") boolean defaultIslandNpcEnabled,
            @Default("<gold><bold>Island Guide</bold></gold>") String defaultIslandNpcName,
            @Default("") String defaultIslandNpcSkin,
            @Default("2.5") double defaultIslandNpcOffsetX,
            @Default("1.0") double defaultIslandNpcOffsetY,
            @Default("0.5") double defaultIslandNpcOffsetZ,
            @Default("is panel") String defaultIslandNpcCommand,
            @Comment({"Fallback PacketEvents EntityType spawned when an NPC has no player skin (e.g. VILLAGER, WANDERING_TRADER, ALLAY)."})
            @Default("VILLAGER") String npcDefaultEntityType,
            @Comment({"Default skin strategy for player /is npc spawn without explicit skin: OWNER or NONE."})
            @Default("OWNER") String npcDefaultSkinMode,
            @Comment({"Hologram billboard mode: FIXED, VERTICAL, HORIZONTAL, or CENTER."})
            @Default("CENTER") String hologramBillboard,
            @Comment({"Hologram background ARGB hex color (#40000000), 'transparent', or 'default'."})
            @Default("#40000000") String hologramBackgroundColor,
            @Range(min = -128, max = 127)
            @Default("-1") byte hologramTextOpacity,
            @Range(min = 40, max = 512)
            @Default("220") int hologramLineWidth,
            @Default("true") boolean hologramShadow,
            @Default("false") boolean hologramSeeThrough,
            @Range(min = 0.1, max = 5.0)
            @Default("1.0") float hologramScale,
            @Range(min = 0, max = 20)
            @Default("2") int hologramInterpolationDuration
    ) {
        public VisualSection(
                boolean hologramsEnabled,
                int maxHologramsPerIsland,
                double hologramViewDistance,
                String hologramLineDelimiter,
                boolean npcsEnabled,
                int maxNpcsPerIsland,
                double npcViewDistance,
                String npcDefaultClickCommand,
                boolean defaultIslandNpcEnabled,
                String defaultIslandNpcName,
                String defaultIslandNpcSkin,
                double defaultIslandNpcOffsetX,
                double defaultIslandNpcOffsetY,
                double defaultIslandNpcOffsetZ,
                String defaultIslandNpcCommand
        ) {
            this(
                    hologramsEnabled, maxHologramsPerIsland, hologramViewDistance, hologramLineDelimiter,
                    npcsEnabled, maxNpcsPerIsland, npcViewDistance, npcDefaultClickCommand,
                    defaultIslandNpcEnabled, defaultIslandNpcName, defaultIslandNpcSkin,
                    defaultIslandNpcOffsetX, defaultIslandNpcOffsetY, defaultIslandNpcOffsetZ, defaultIslandNpcCommand,
                    "VILLAGER", "OWNER", "CENTER", "#40000000", (byte) -1, 220, true, false, 1.0f, 2
            );
        }

        public static final VisualSection DEFAULTS = new VisualSection(
                true, 5, 48.0, "|", true, 3, 48.0, "is panel",
                false, "<gold><bold>Island Guide</bold></gold>", "", 2.5, 1.0, 0.5, "is panel",
                "VILLAGER", "OWNER", "CENTER", "#40000000", (byte) -1, 220, true, false, 1.0f, 2
        );

        public String effectiveHologramLineDelimiter() {
            return hologramLineDelimiter != null && !hologramLineDelimiter.isEmpty() ? hologramLineDelimiter : "|";
        }

        public HologramDisplayOptions toHologramDisplayOptions() {
            byte billboard = switch (hologramBillboard != null ? hologramBillboard.trim().toUpperCase(Locale.ROOT) : "CENTER") {
                case "FIXED" -> (byte) 0;
                case "VERTICAL" -> (byte) 1;
                case "HORIZONTAL" -> (byte) 2;
                default -> (byte) 3;
            };
            int bgArgb = PaperCodecs.decodeArgbColor(hologramBackgroundColor, HologramDisplayOptions.DEFAULT_BACKGROUND);
            boolean useDefaultBg = hologramBackgroundColor != null && hologramBackgroundColor.trim().equalsIgnoreCase("default");
            float s = Float.isFinite(hologramScale) ? Math.max(0.1f, hologramScale) : 1.0f;
            int width = Math.max(40, Math.min(512, hologramLineWidth));
            int interp = Math.max(0, Math.min(20, hologramInterpolationDuration));
            return new HologramDisplayOptions(
                    billboard, s, s, s, width, bgArgb, hologramTextOpacity,
                    hologramShadow, hologramSeeThrough, useDefaultBg, (byte) 0,
                    1.0f, HologramDisplayOptions.FULL_BRIGHT, interp, interp
            );
        }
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
            @Default("END_ROD;10;0.5;0.02") ParticleSpec radiusChangeParticle,
            @Default("minecraft:block.enchantment_table.use;0.8;1.1") SoundSpec biomeChangeSound,
            @Default("ENCHANT;16;0.5;0.2") ParticleSpec biomeChangeParticle,
            @Default("minecraft:item.bucket.fill_lava;0.9;1.0") SoundSpec obsidianToLavaSound,
            @Default("FLAME;8;0.3;0.02") ParticleSpec obsidianToLavaParticle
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
                ParticleSpec.parse("END_ROD;10;0.5;0.02"),
                SoundSpec.parse("minecraft:block.enchantment_table.use;0.8;1.1"),
                ParticleSpec.parse("ENCHANT;16;0.5;0.2"),
                SoundSpec.parse("minecraft:item.bucket.fill_lava;0.9;1.0"),
                ParticleSpec.parse("FLAME;8;0.3;0.02")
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
            if (biomeChangeSound == null) biomeChangeSound = SoundSpec.NONE;
            if (biomeChangeParticle == null) biomeChangeParticle = ParticleSpec.NONE;
            if (obsidianToLavaSound == null) obsidianToLavaSound = SoundSpec.NONE;
            if (obsidianToLavaParticle == null) obsidianToLavaParticle = ParticleSpec.NONE;
        }
    }

    public record UiSection(
            @Comment({"Default text-input / confirmation dialog preference when player uiPreference is AUTO."})
            @Default("true") boolean preferDialog,
            @Comment({"Compact/localized numeric and currency formatting configuration used by menus and PlaceholderAPI."})
            NumberFormatConfig numberFormat
    ) {
        public static final UiSection DEFAULTS = new UiSection(true, NumberFormatConfig.DEFAULT);

        public UiSection {
            if (numberFormat == null) numberFormat = NumberFormatConfig.DEFAULT;
        }

        public NumberFormatConfig effectiveNumberFormat() {
            return numberFormat != null ? numberFormat : NumberFormatConfig.DEFAULT;
        }
    }

    public record AddonSection(
            @Comment({"Automatically extract bundled official addons (e.g. AS-skyblock.jar) into plugins/AetherSky/addons/ on first startup."})
            @Default("true") boolean extractBundledAddons,
            @Comment({"Log configuration schema diagnostics produced when loading addon configs."})
            @Default("true") boolean logConfigDiagnostics
    ) {
        public static final AddonSection DEFAULTS = new AddonSection(true, true);
    }
}
