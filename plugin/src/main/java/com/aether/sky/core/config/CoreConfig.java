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
        MaintenanceSection maintenance,

        @Comment({"Vault economy charges for island actions (0 disables charge)."})
        EconomySection economy,

        @Comment({"Blueprint & schematic paste/capture defaults, island bounds clipping, and preview settings."})
        BlueprintSection blueprints,

        @Comment({"Packet-based hologram and island NPC limits, view distances, and default guide NPC."})
        VisualSection visuals,

        @Comment({"Addon loading, bundled addon auto-extraction, and configuration diagnostic logging."})
        AddonSection addons
) {

    public CoreConfig(
            Locale defaultLocale,
            DatabaseSection database,
            WorldEngineSection worldEngine,
            ProtectionSection protection,
            IslandDefaultsSection islandDefaults,
            CoopSection coop,
            PlayerLifecycleSection playerLifecycle,
            PerformanceSection performance,
            LimitsSection limits,
            ClusterSection cluster,
            MaintenanceSection maintenance
    ) {
        this(defaultLocale, database, worldEngine, protection, islandDefaults, coop,
                playerLifecycle, performance, limits, cluster, maintenance,
                EconomySection.DEFAULTS, BlueprintSection.DEFAULTS, VisualSection.DEFAULTS, AddonSection.DEFAULTS);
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
            @Default("10") int maxPoolSize,
            @Default("aethersky_") String tablePrefix
    ) {
        public int poolSize() { return maxPoolSize; }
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
        public WorldEngineSection(EngineMode mode, boolean allowFaweOnFolia, int nativeChunksPerTick, int clipboardCacheSize) {
            this(mode, allowFaweOnFolia, nativeChunksPerTick, clipboardCacheSize, 8);
        }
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
            Map<String, Boolean> worldDefaultSettings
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
                    true, true, false, false, SpawnRegion.DISABLED, Map.of());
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
            @Default("64") int radius
    ) {
        public static final SpawnRegion DISABLED = new SpawnRegion(false, "", 0, 0, 64);

        public boolean contains(String world, int blockX, int blockZ) {
            if (!enabled || world == null || worldName == null || worldName.isBlank() || !worldName.equals(world)) {
                return false;
            }
            return Math.abs(blockX - centerX) <= radius && Math.abs(blockZ - centerZ) <= radius;
        }
    }

    public record ClusterSection(
            @Default("false") boolean enabled,
            @Default("node-1") String nodeId,
            @Comment({"Cluster sync transport: SQL (changelog polling) or REDIS (low-latency Pub/Sub + SET NX PX locks)."})
            @Default("SQL") ClusterTransport transport,
            @Range(min = 500, max = 60000)
            @Default("3000") int pollIntervalMs,
            @Range(min = 5, max = 1440)
            @Default("60") int retentionMinutes,
            @Default("127.0.0.1") String redisHost,
            @Range(min = 1, max = 65535)
            @Default("6379") int redisPort,
            @Default("") String redisPassword,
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
            @Comment({"Check GitHub Releases asynchronously on startup for newer AetherSky versions."})
            @Default("true") boolean checkUpdates
    ) {
    }

    public record EconomySection(
            @Comment({"Enable Vault economy charges when Vault and an economy provider are present."})
            @Default("true") boolean enabled,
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
                true, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, "aethersky.economy.bypass", "$"
        );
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
            @Default("GOLDEN_HOE") String selectionWandMaterial
    ) {
        public static final BlueprintSection DEFAULTS = new BlueprintSection(
                true, true, true, 0, true, 2_000_000, true, 60, 50_000, true, 20, true,
                true, 4, true, 1200, "LIGHT_BLUE_STAINED_GLASS", "GOLDEN_HOE"
        );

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
                boolean saveToGameModeDirectory
        ) {
            this(defaultIgnoreAir, defaultCopyEntities, defaultCopyBiomes, defaultRotationDegrees,
                    clipToIslandBounds, maxCaptureBlocks, previewEnabled, previewDurationSeconds,
                    previewMaxBlocks, selectionParticleEnabled, selectionParticleIntervalTicks,
                    saveToGameModeDirectory, true, 4, true, 1200, "LIGHT_BLUE_STAINED_GLASS", "GOLDEN_HOE");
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
            @Default("is panel") String defaultIslandNpcCommand
    ) {
        public static final VisualSection DEFAULTS = new VisualSection(
                true, 5, 48.0, true, 3, 48.0, "is panel",
                false, "<gold><bold>Island Guide</bold></gold>", "", 2.5, 1.0, 0.5, "is panel"
        );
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
