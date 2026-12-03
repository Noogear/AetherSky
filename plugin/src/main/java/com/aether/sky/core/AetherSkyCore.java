package com.aether.sky.core;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.config.core.AetherDataLayout;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.core.world.IslandSnapshotServiceImpl;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandModifierService;
import com.aether.sky.api.spi.IslandScannerService;
import com.aether.sky.core.audit.AuditLogServiceImpl;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.diagnostics.DiagnosticsService;
import com.aether.common.update.GitHubUpdateChecker;
import com.aether.sky.core.maintenance.HousekeepingService;
import com.aether.sky.core.sync.ClusterPresenceService;
import com.aether.sky.core.sync.RedisClusterSyncBus;
import com.aether.sky.core.world.ChunkPregenService;
import com.aether.sky.core.world.RegionPurgeService;
import com.aether.sky.core.limit.QuotaResolverImpl;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.spi.DefaultIslandModifierService;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.island.IslandManager;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.permission.PermissionTemplateService;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.addon.AddonManagerImpl;
import com.aether.sky.core.blueprint.BlueprintServiceImpl;
import com.aether.sky.core.command.CommandRegistrarImpl;
import com.aether.sky.core.command.CoreAdminCommands;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.config.ProtectionRulesConfig;
import com.aether.sky.core.island.IslandManagerImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.listener.BlockProtectionListener;
import com.aether.sky.core.listener.DirtyChunkListener;
import com.aether.sky.core.listener.EntityProtectionListener;
import com.aether.sky.core.listener.EnvironmentProtectionListener;
import com.aether.sky.core.listener.InteractionProtectionListener;
import com.aether.sky.core.listener.IslandEnvironmentAndFlyListener;
import com.aether.sky.core.listener.MovementAndBorderListener;
import com.aether.sky.core.listener.PlayerActionProtectionListener;
import com.aether.sky.core.listener.PlayerLifecycleListener;
import com.aether.sky.core.listener.ProtectionHelper;
import com.aether.sky.core.listener.VersionedPaperProtectionRegistrar;
import com.aether.sky.core.listener.WorldBoundaryListener;
import com.aether.sky.core.listener.WorldSafeguardListener;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.player.TeamChatService;
import com.aether.sky.core.protection.ProtectionRuleRegistryImpl;
import com.aether.sky.core.storage.DatabaseBackupService;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import com.aether.sky.core.visual.DefaultVisualService;
import com.aether.sky.core.visual.IslandVisualManager;
import com.aether.sky.core.world.SchematicCaptureService;
import com.aether.sky.core.world.TeleportServiceImpl;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.core.world.WorldManagerImpl;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Central Paper/Folia runtime wiring all AetherSky infrastructure components.
 */
public final class AetherSkyCore implements AetherSkyProvider {

    private final Plugin plugin;
    private final AetherScheduler scheduler;
    private final ConfigManager configManager;
    private final ConfigHandle<CoreConfig> configHandle;
    private final ConfigHandle<ProtectionRulesConfig> protectionRulesHandle;
    private final MessageBundle messageBundle;
    private final AetherExecutorsImpl executors;
    private final HikariStorageEngine storage;
    private final PermissionRegistryImpl permissionRegistry;
    private final ProtectionRuleRegistryImpl protectionRules;
    private final ClusterSyncBus syncBus;
    private final SpatialIslandIndex spatialIndex;
    private final PermissionTemplateServiceImpl templateService;
    private final WorldManagerImpl worldManager;
    private final TeleportServiceImpl teleportService;
    private final DefaultVisualService visualService;
    private final CommandRegistrarImpl commandRegistrar;
    private final AddonManagerImpl addonManager;
    private final IslandManagerImpl islandManager;
    private final WorldEditEngine worldEditEngine;
    private final ProtectionHelper protectionHelper;
    private final PlayerDataServiceImpl playerDataService;
    private final TeamChatService teamChatService;
    private final IslandEnvironmentAndFlyListener environmentAndFlyListener;
    private final DatabaseBackupService backupService;
    private final SchematicCaptureService schematicCaptureService;
    private final BlueprintServiceImpl blueprintService;
    private final IslandVisualManager islandVisualManager;
    private volatile UiService uiService = UiService.NOOP;
    private volatile EconomyService economyService = EconomyService.NOOP;
    private final AuditLogServiceImpl auditLogService;
    private final CooldownServiceImpl cooldownService;
    private final DefaultIslandModifierService modifierService;
    private final QuotaResolverImpl quotaResolver;
    private final CoreProfiler profiler;
    private final DiagnosticsService diagnosticsService;
    private final IslandSnapshotServiceImpl snapshotService;
    private final RegionPurgeService regionPurgeService;
    private final ChunkPregenService chunkPregenService;
    private final ClusterPresenceService clusterPresenceService;
    private final HousekeepingService housekeepingService;
    private final GitHubUpdateChecker updateChecker;
    private @Nullable ScheduledTask housekeepingTask;
    private volatile IslandScannerService scannerService = IslandScannerService.NOOP;
    private volatile IslandBankService bankService = IslandBankService.NOOP;
    private volatile @Nullable Supplier<EconomyService> economyRediscoverer;
    private volatile @Nullable Runnable hooksRefresher;

    private @Nullable ScheduledTask flushTask;
    private @Nullable ScheduledTask coopSweepTask;
    private @Nullable ScheduledTask clusterPollTask;
    private @Nullable ScheduledTask autoPurgeTask;
    private @Nullable ScheduledTask autoBackupTask;
    private @Nullable AutoCloseable clusterSubscription;

    public AetherSkyCore(Plugin plugin, Function<AetherSkyCore, WorldEditEngine> engineFactory) throws Exception {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.scheduler = new AetherScheduler(this.plugin);

        Path dataDir = plugin.getDataPath();
        ResourceProvider coreResources = PaperDiagnostics.resourceProvider(plugin);

        this.configManager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        this.configHandle = configManager.load(CoreConfig.class, dataDir.resolve("config.yml"));
        PaperDiagnostics.flush(configHandle.lastDiagnostics(), plugin.getComponentLogger());
        CoreConfig cfg = configHandle.get();

        AetherDataLayout layout = AetherDataLayout.of(dataDir);
        Path rulesPath = layout.settingFile("protection_rules");
        if (Files.notExists(rulesPath)) {
            try (InputStream in = coreResources.open(layout.settingResource("protection_rules"))) {
                if (in != null) {
                    Files.createDirectories(rulesPath.getParent());
                    Files.copy(in, rulesPath);
                }
            } catch (Exception ignored) {
            }
        }
        this.protectionRulesHandle = configManager.load(ProtectionRulesConfig.class, rulesPath);
        PaperDiagnostics.flush(protectionRulesHandle.lastDiagnostics(), plugin.getComponentLogger());

        this.messageBundle = MessageBundle.builder(configManager, dataDir.resolve("lang"))
                .defaultLocale(cfg.locale())
                .defaults(coreResources, DirectoryConfig.DefaultSeedPolicy.FILL_MISSING, "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        this.executors = new AetherExecutorsImpl(
                cfg.performance().ioThreads(),
                cfg.performance().computeThreads()
        );
        this.storage = new HikariStorageEngine(cfg.database(), dataDir, executors.io());
        this.permissionRegistry = new PermissionRegistryImpl();
        this.protectionRules = new ProtectionRuleRegistryImpl();
        if (cfg.cluster().enabled() && cfg.cluster().effectiveTransport() == CoreConfig.ClusterTransport.REDIS) {
            this.syncBus = new RedisClusterSyncBus(
                    cfg.cluster().redisHost(),
                    cfg.cluster().redisPort(),
                    cfg.cluster().redisUsername(),
                    cfg.cluster().redisPassword(),
                    cfg.cluster().redisDatabase(),
                    cfg.cluster().redisUseTls(),
                    cfg.cluster().redisTimeoutMs(),
                    cfg.cluster().redisChannel(),
                    cfg.cluster().nodeId(),
                    executors.io()
            );
        } else if (cfg.cluster().enabled() && !storage.isSqlite()) {
            this.syncBus = new SqlClusterSyncBus(storage, cfg.cluster().nodeId(), cfg.cluster().retentionMinutes());
        } else {
            this.syncBus = new NoOpClusterSyncBus(cfg.cluster().nodeId());
        }
        this.spatialIndex = new SpatialIslandIndex();
        this.templateService = new PermissionTemplateServiceImpl(
                permissionRegistry,
                spatialIndex,
                storage,
                executors.io(),
                syncBus,
                configManager,
                dataDir.resolve("templates"),
                coreResources
        );
        this.worldManager = new WorldManagerImpl(plugin);
        this.worldManager.setIslandDefaults(() -> configHandle.get().islandDefaults());
        this.teleportService = new TeleportServiceImpl(plugin, () -> configHandle.get().playerLifecycle(), storage);
        this.visualService = new DefaultVisualService(plugin, () -> configHandle.get().protection());
        this.commandRegistrar = new CommandRegistrarImpl();
        this.addonManager = new AddonManagerImpl(
                plugin,
                dataDir.resolve("addons"),
                configManager,
                this,
                commandRegistrar,
                plugin.getComponentLogger(),
                () -> configHandle.get().effectiveAddons().logConfigDiagnostics()
        );
        this.worldEditEngine = Objects.requireNonNull(engineFactory.apply(this), "worldEditEngine");
        this.islandManager = new IslandManagerImpl(
                plugin,
                spatialIndex,
                permissionRegistry,
                templateService,
                storage,
                executors,
                this::worldEdit,
                id -> addonManager.getGameMode(id).orElse(null),
                cfg.performance().maxConcurrentCreations(),
                syncBus,
                () -> configHandle.get().islandDefaults(),
                () -> configHandle.get().playerLifecycle(),
                () -> configHandle.get().coop(),
                messageBundle,
                worldManager,
                teleportService
        );
        this.protectionHelper = new ProtectionHelper(
                spatialIndex,
                worldManager,
                messageBundle,
                () -> configHandle.get().performance().denyNoticeCooldownMs(),
                protectionRules,
                () -> configHandle.get().protection().allowOffIslandInteract(),
                () -> configHandle.get().protection().requireBypassToggle()
        );
        this.playerDataService = new PlayerDataServiceImpl(storage, () -> configHandle.get().protection());
        this.teleportService.setWarmupDependencies(messageBundle, worldManager);
        this.teleportService.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.islandManager.setPlayerDataService(playerDataService);
        this.islandManager.setMaintenanceConfig(() -> configHandle.get().maintenance());
        this.protectionHelper.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.teamChatService = new TeamChatService(spatialIndex, messageBundle);
        this.teamChatService.setCoopConfig(() -> configHandle.get().coop());
        this.environmentAndFlyListener = new IslandEnvironmentAndFlyListener(
                plugin, spatialIndex, worldManager, playerDataService, messageBundle, protectionHelper,
                () -> configHandle.get().limits(), () -> configHandle.get().playerLifecycle());
        this.environmentAndFlyListener.setProtectionConfig(() -> configHandle.get().protection());
        this.backupService = new DatabaseBackupService(storage, dataDir);
        this.schematicCaptureService = new SchematicCaptureService(
                plugin, dataDir, this::worldEdit, () -> configHandle.get().effectiveBlueprints(),
                visualService, messageBundle);
        this.blueprintService = new BlueprintServiceImpl(
                plugin, dataDir, addonManager, this::worldEdit,
                () -> configHandle.get().effectiveBlueprints(), messageBundle, visualService);
        this.islandVisualManager = new IslandVisualManager(
                plugin, spatialIndex, visualService, () -> configHandle.get().effectiveVisuals());
        this.visualService.bindPersistedManager(islandVisualManager, () -> configHandle.get().effectiveVisuals());
        this.islandManager.setBlueprintService(blueprintService);
        this.islandManager.setBlueprintConfig(() -> configHandle.get().effectiveBlueprints());
        this.islandManager.setEconomyConfig(() -> configHandle.get().effectiveEconomy());
        this.islandManager.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.islandManager.setEconomySupplier(this::economy);
        this.auditLogService = new AuditLogServiceImpl(storage);
        this.cooldownService = new CooldownServiceImpl(storage);
        this.modifierService = new DefaultIslandModifierService();
        this.quotaResolver = new QuotaResolverImpl(() -> configHandle.get().limits(), modifierService);
        this.profiler = new CoreProfiler();
        this.diagnosticsService = new DiagnosticsService(this, dataDir);
        this.protectionHelper.setProfiler(profiler);
        this.environmentAndFlyListener.setQuotaResolver(quotaResolver);
        this.environmentAndFlyListener.setProfiler(profiler);
        this.teamChatService.setSyncBus(syncBus);
        this.islandManager.setAuditLogService(auditLogService);
        this.islandManager.setProfiler(profiler);
        this.snapshotService = new IslandSnapshotServiceImpl(dataDir, this::worldEdit, () -> configHandle.get().maintenance(), auditLogService);
        this.islandManager.setQuotaResolver(quotaResolver);
        this.islandManager.setSnapshotService(snapshotService);
        this.protectionHelper.setProtectionConfig(() -> configHandle.get().protection());
        this.regionPurgeService = new RegionPurgeService(spatialIndex);
        this.chunkPregenService = new ChunkPregenService(plugin);
        this.clusterPresenceService = new ClusterPresenceService(syncBus);
        this.housekeepingService = new HousekeepingService(storage, auditLogService, cooldownService, () -> configHandle.get().maintenance(), profiler);
        this.updateChecker = new GitHubUpdateChecker("Noogear/AetherSky", plugin.getPluginMeta().getVersion(), executors.io());
    }

    public void startup() throws Exception {
        AetherSkyAPI.setProvider(this);
        Bukkit.getServicesManager().register(AetherSkyProvider.class, this, plugin, ServicePriority.Normal);
        try {
            Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, "BungeeCord");
        } catch (Throwable ignored) {
        }

        // 1. Discover & load addons (so custom permissions/settings are registered before hydration & rule binding)
        addonManager.discoverAndLoadAll(configHandle.get().effectiveAddons().extractBundledAddons());
        protectionRules.applyConfigOverrides(protectionRulesHandle.get(), permissionRegistry, plugin.getComponentLogger());

        // 2. Hydrate registry IDs, templates, and active islands from DB
        HikariStorageEngine.HydratedData hydrated = storage.hydrateAll(permissionRegistry);
        auditLogService.initializeSequenceSync();
        cooldownService.loadAllSync();
        storage.persistRegistryEntries(permissionRegistry.snapshotEntries()).join();
        permissionRegistry.setPersistenceHook(entry -> storage.persistRegistryEntries(java.util.List.of(entry)));

        templateService.loadHydrated(hydrated.templates(), hydrated.islands());
        playerDataService.loadHydrated(hydrated.players());
        teleportService.loadServerSpawn(hydrated.systemMeta());

        // 3. Enable addons (GameModeAddons first, then feature addons)
        addonManager.enableAll();
        blueprintService.syncFromAddons();

        // 4. Populate spatial index & spiral slot allocators for all registered game modes
        islandManager.loadHydrated(hydrated, addonManager.gameModes());

        // 5. Register core listeners & Brigadier commands
        var pm = Bukkit.getPluginManager();
        pm.registerEvents(worldManager, plugin);
        pm.registerEvents(teleportService, plugin);
        pm.registerEvents(teamChatService, plugin);
        pm.registerEvents(environmentAndFlyListener, plugin);
        pm.registerEvents(new BlockProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new InteractionProtectionListener(
                protectionHelper,
                () -> configHandle.get().protection().enableObsidianToLava(),
                () -> configHandle.get().effectiveFeedback()), plugin);
        pm.registerEvents(new EntityProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new EnvironmentProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new PlayerActionProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new WorldBoundaryListener(protectionHelper, teleportService, islandManager, () -> configHandle.get().protection()), plugin);
        var safeguard = new WorldSafeguardListener(worldManager, () -> configHandle.get().protection());
        pm.registerEvents(safeguard, plugin);
        VersionedPaperProtectionRegistrar.register(plugin, protectionHelper);
        var movementListener = new MovementAndBorderListener(
                spatialIndex, worldManager, visualService, messageBundle,
                teleportService, () -> configHandle.get().protection(), protectionHelper);
        movementListener.setExtendedDependencies(
                playerDataService, islandManager, environmentAndFlyListener,
                () -> configHandle.get().playerLifecycle(),
                () -> configHandle.get().effectiveFeedback(),
                this::economy);
        movementListener.setPlugin(plugin);
        islandManager.setRadiusChangedHook(movementListener::refreshBordersForIsland);
        pm.registerEvents(movementListener, plugin);
        var lifecycleListener = new PlayerLifecycleListener(
                plugin, storage, messageBundle, spatialIndex, worldManager,
                teleportService, () -> configHandle.get().playerLifecycle(),
                pid -> {
                    islandManager.handlePlayerQuitForCoops(pid);
                    protectionHelper.clearPlayerSession(pid);
                });
        lifecycleListener.setExtendedDependencies(playerDataService, islandManager, addonManager);
        pm.registerEvents(lifecycleListener, plugin);
        pm.registerEvents(new DirtyChunkListener(spatialIndex, storage), plugin);
        pm.registerEvents(blueprintService, plugin);
        pm.registerEvents(schematicCaptureService, plugin);
        pm.registerEvents(islandVisualManager, plugin);

        CoreAdminCommands.register(commandRegistrar, this);
        commandRegistrar.attachToLifecycle(plugin);

        // 6. Start periodic write-behind flush, coop sweep, cluster poll, housekeeping & auto-purge timers
        if (syncBus instanceof RedisClusterSyncBus redisSync) {
            this.clusterSubscription = redisSync.subscribe(this::handleClusterSyncMessage);
            redisSync.startSubscriber();
            plugin.getComponentLogger().info("Enabled Redis ClusterSyncBus (node={}).", redisSync.nodeId());
        } else if (syncBus instanceof SqlClusterSyncBus sqlSync) {
            sqlSync.initializeCursorSync();
            this.clusterSubscription = sqlSync.subscribe(this::handleClusterSyncMessage);
            plugin.getComponentLogger().info("Enabled SQL ClusterSyncBus (node={}, pollMs={}).",
                    sqlSync.nodeId(), Math.max(500L, configHandle.get().cluster().pollIntervalMs()));
        }
        reschedulePeriodicTasks();
        if (configHandle.get().maintenance().checkUpdates()) {
            updateChecker.checkAsync().thenAccept(latest -> {
                if (latest != null && !latest.equalsIgnoreCase(updateChecker.currentVersion())) {
                    plugin.getComponentLogger().info("A newer AetherSky release is available: {} (current: {}).",
                            latest, updateChecker.currentVersion());
                }
            });
        }

        // 7. Defer world binding & ready callback until Paper/Folia finishes loading bukkit.yml worlds
        scheduler.runGlobal(() -> {
            rediscoverEconomy();
            CoreConfig.EconomySection ecoCfg = configHandle.get().effectiveEconomy();
            if (!economyService.isAvailable()
                    && (Bukkit.getPluginManager().isPluginEnabled("Vault") || hasAnyConfiguredEconomyCost(ecoCfg))) {
                plugin.getComponentLogger().warn("Vault economy provider is not registered yet; economy charges will remain NOOP until a provider registers (or /aethersky reload).");
            }
            for (GameModeAddon gm : addonManager.gameModes()) {
                ensureGameModeWorld(gm.primaryWorldSpec());
                for (WorldSpec extra : gm.extraWorldSpecs()) {
                    ensureGameModeWorld(extra);
                }
            }
            addonManager.markReadyAll();
            Bukkit.getPluginManager().callEvent(new AetherSkyReadyEvent());
        });
    }

    private void handleClusterSyncMessage(ClusterSyncBus.SyncMessage msg) {
        switch (msg.action()) {
            case ISLAND_UPDATED, PERMISSION_CHANGED, ISLAND_DELETED -> {
                if (msg.islandId() != null) {
                    islandManager.reloadIslandFromStorage(msg.islandId());
                }
            }
            case TEMPLATE_UPDATED -> templateService.reloadPresets();
            case TEAM_CHAT -> {
                if (msg.islandId() != null && msg.payload() != null) {
                    teamChatService.deliverRemoteTeamMessage(msg.islandId(), msg.payload());
                }
            }
            case COOLDOWN_UPDATED -> cooldownService.loadAllSync();
            case PLAYER_PRESENCE -> {
                if (msg.targetPlayerId() != null && msg.payload() != null) {
                    clusterPresenceService.handleRemotePresence(msg.targetPlayerId(), msg.sourceNode(), msg.payload());
                }
            }
            case INVITE_SENT -> {
                if (msg.targetPlayerId() != null && msg.payload() != null) {
                    Player target = Bukkit.getPlayer(msg.targetPlayerId());
                    if (target != null && target.isOnline()) {
                        messageBundle.send(target, "cluster.invite-received",
                                net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("player", msg.payload()));
                    }
                }
            }
            case PLAYER_EVACUATED -> {
                if (msg.targetPlayerId() != null && msg.islandId() != null) {
                    Player online = Bukkit.getPlayer(msg.targetPlayerId());
                    if (online != null && online.isOnline()) {
                        spatialIndex.getIslandAt(online.getLocation())
                                .filter(here -> here.id().equals(msg.islandId()))
                                .ifPresent(here -> teleportService.teleportToSpawn(online).thenAccept(ok -> {
                                    if (ok) {
                                        messageBundle.send(online, "island.evacuated");
                                    }
                                }));
                    }
                }
            }
        }
    }

    private void ensureGameModeWorld(WorldSpec spec) {
        worldManager.ensureWorld(spec).whenComplete((w, err) -> {
            if (err != null) {
                plugin.getComponentLogger().warn("Could not initialize world '{}': {}", spec.worldName(), err.getMessage());
            } else {
                plugin.getComponentLogger().info("Bound Skyblock world '{}' ({})", w.getName(), w.getEnvironment());
            }
        });
    }

    public void shutdown() {
        if (housekeepingTask != null) {
            housekeepingTask.cancel();
            housekeepingTask = null;
        }
        if (syncBus instanceof RedisClusterSyncBus redisSync) {
            redisSync.close();
        }
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (coopSweepTask != null) {
            coopSweepTask.cancel();
            coopSweepTask = null;
        }
        if (clusterPollTask != null) {
            clusterPollTask.cancel();
            clusterPollTask = null;
        }
        if (autoPurgeTask != null) {
            autoPurgeTask.cancel();
            autoPurgeTask = null;
        }
        if (autoBackupTask != null) {
            autoBackupTask.cancel();
            autoBackupTask = null;
        }
        if (clusterSubscription != null) {
            try {
                clusterSubscription.close();
            } catch (Exception ignored) {
            }
            clusterSubscription = null;
        }
        try {
            scheduler.close();
        } catch (Throwable ignored) {
        }
        blueprintService.stopAllPreviews();
        visualService.overlays().shutdown();
        addonManager.disableAll();
        storage.close();
        executors.shutdown();
        Bukkit.getServicesManager().unregister(AetherSkyProvider.class, this);
        AetherSkyAPI.setProvider(null);
    }

    private synchronized void reschedulePeriodicTasks() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (coopSweepTask != null) {
            coopSweepTask.cancel();
            coopSweepTask = null;
        }
        if (clusterPollTask != null) {
            clusterPollTask.cancel();
            clusterPollTask = null;
        }
        if (housekeepingTask != null) {
            housekeepingTask.cancel();
            housekeepingTask = null;
        }
        if (autoPurgeTask != null) {
            autoPurgeTask.cancel();
            autoPurgeTask = null;
        }
        if (autoBackupTask != null) {
            autoBackupTask.cancel();
            autoBackupTask = null;
        }

        int flushSec = Math.max(1, configHandle.get().performance().writeBehindFlushSeconds());
        this.flushTask = scheduler.runAsyncTimer(
                task -> { storage.flushWriteBehindAsync(); profiler.recordDbFlush(); },
                flushSec,
                flushSec,
                TimeUnit.SECONDS
        );
        int coopSweepSec = Math.max(1, configHandle.get().coop().sweepIntervalSeconds());
        this.coopSweepTask = scheduler.runAsyncTimer(
                task -> islandManager.sweepExpiredCoops(),
                coopSweepSec,
                coopSweepSec,
                TimeUnit.SECONDS
        );
        if (syncBus instanceof SqlClusterSyncBus sqlSync) {
            long pollMs = Math.max(500L, configHandle.get().cluster().pollIntervalMs());
            this.clusterPollTask = scheduler.runAsyncTimer(
                    task -> {
                        sqlSync.pollOnce();
                        profiler.recordSyncPoll();
                        sqlSync.pruneExpired();
                    },
                    pollMs,
                    pollMs,
                    TimeUnit.MILLISECONDS
            );
        }
        long hkMinutes = Math.max(5L, configHandle.get().maintenance().housekeepingIntervalMinutes());
        this.housekeepingTask = scheduler.runAsyncTimer(
                task -> housekeepingService.runOnce(),
                hkMinutes,
                hkMinutes,
                TimeUnit.MINUTES
        );
        int autoPurgeDays = configHandle.get().maintenance().autoPurgeInactiveDays();
        if (autoPurgeDays > 0) {
            this.autoPurgeTask = scheduler.runAsyncTimer(
                    task -> islandManager.purgeInactiveIslands(java.time.Duration.ofDays(autoPurgeDays)),
                    10L,
                    360L,
                    TimeUnit.MINUTES
            );
        }
        int autoBackupMinutes = configHandle.get().maintenance().autoBackupIntervalMinutes();
        if (autoBackupMinutes > 0) {
            long interval = Math.max(1L, autoBackupMinutes);
            this.autoBackupTask = scheduler.runAsyncTimer(
                    task -> {
                        int retention = configHandle.get().maintenance().autoBackupRetention();
                        backupService.exportAutoBackup(retention).whenComplete((path, err) -> {
                            if (err != null) {
                                plugin.getComponentLogger().warn("Automatic database backup failed: {}", err.getMessage());
                            } else if (path != null) {
                                plugin.getComponentLogger().info("Created automatic database backup: {}", path.getFileName());
                            }
                        });
                    },
                    interval,
                    interval,
                    TimeUnit.MINUTES
            );
        }
    }

    public CompletableFuture<Void> reloadAll() {
        int prevMaxConcurrent = configHandle.get().performance().maxConcurrentCreations();
        return configHandle.reloadAsync(executors.io())
                .thenCompose(r -> {
                    PaperDiagnostics.flush(configHandle.lastDiagnostics(), plugin.getComponentLogger());
                    messageBundle.setDefaultLocale(configHandle.get().locale());
                    return protectionRulesHandle.reloadAsync(executors.io());
                })
                .thenCompose(r -> {
                    PaperDiagnostics.flush(protectionRulesHandle.lastDiagnostics(), plugin.getComponentLogger());
                    protectionRules.applyConfigOverrides(
                            protectionRulesHandle.get(), permissionRegistry, plugin.getComponentLogger());
                    return messageBundle.reloadAsync(executors.io());
                })
                .thenCompose(r -> templateService.reloadPresets())
                .thenCompose(r -> {
                    worldEditEngine.invalidateCache();
                    rediscoverEconomy();
                    reschedulePeriodicTasks();
                    var visCfg = configHandle.get().effectiveVisuals();
                    if (visualService.holograms() instanceof com.aether.sky.hook.packetevents.PacketHologramService phs) {
                        phs.setViewDistance(visCfg.hologramViewDistance());
                        phs.setDisplayOptions(visCfg.toHologramDisplayOptions());
                    }
                    if (visualService.npcs() instanceof com.aether.sky.hook.packetevents.PacketNpcService pns) {
                        pns.setViewDistance(visCfg.npcViewDistance());
                        pns.setDefaultEntityType(visCfg.npcDefaultEntityType());
                    }
                    Runnable hooks = this.hooksRefresher;
                    if (hooks != null) {
                        hooks.run();
                    }
                    int nextMaxConcurrent = configHandle.get().performance().maxConcurrentCreations();
                    if (nextMaxConcurrent != prevMaxConcurrent) {
                        plugin.getComponentLogger().warn(
                                "performance.max-concurrent-creations changed ({} -> {}); restart required for semaphore resize.",
                                prevMaxConcurrent, nextMaxConcurrent);
                    }
                    return addonManager.reloadAllAsync();
                })
                .thenRun(() -> {
                    blueprintService.syncFromAddons();
                    uiService.reload();
                });
    }

    public DefaultVisualService mutableVisuals() {
        return visualService;
    }

    public VoidChunkGenerator voidChunkGenerator() {
        return worldManager.voidChunkGenerator();
    }

    public CoreConfig config() {
        return configHandle.get();
    }

    public ConfigManager configManager() {
        return configManager;
    }

    @Override
    public Plugin plugin() {
        return plugin;
    }

    @Override
    public boolean isFolia() {
        return PaperRuntime.isFolia();
    }

    @Override
    public AetherExecutors executors() {
        return executors;
    }

    @Override
    public SpatialIndex spatial() {
        return spatialIndex;
    }

    @Override
    public IslandManager islands() {
        return islandManager;
    }

    @Override
    public TeleportService teleports() {
        return teleportService;
    }

    @Override
    public PermissionRegistry permissions() {
        return permissionRegistry;
    }

    @Override
    public PermissionTemplateService templates() {
        return templateService;
    }

    @Override
    public ProtectionRuleRegistry protectionRules() {
        return protectionRules;
    }

    @Override
    public ClusterSyncBus syncBus() {
        return syncBus;
    }

    @Override
    public WorldManager worlds() {
        return worldManager;
    }

    @Override
    public WorldEditEngine worldEdit() {
        return worldEditEngine;
    }

    @Override
    public AddonManager addons() {
        return addonManager;
    }

    @Override
    public VisualService visuals() {
        return visualService;
    }

    @Override
    public DatabaseService database() {
        return storage;
    }

    @Override
    public MessageBundle messages() {
        return messageBundle;
    }

    @Override
    public PlayerDataService players() {
        return playerDataService;
    }

    @Override
    public UiService ui() {
        return uiService;
    }

    @Override
    public BlueprintService blueprints() {
        return blueprintService;
    }

    @Override
    public EconomyService economy() {
        return economyService;
    }


    @Override
    public IslandSnapshotService snapshots() {
        return snapshotService;
    }

    @Override
    public AuditLogService auditLog() {
        return auditLogService;
    }

    @Override
    public CooldownService cooldowns() {
        return cooldownService;
    }

    @Override
    public QuotaResolver quotas() {
        return quotaResolver;
    }

    @Override
    public IslandScannerService scanner() {
        return scannerService;
    }

    @Override
    public IslandBankService bank() {
        return bankService;
    }

    @Override
    public IslandModifierService modifiers() {
        return modifierService;
    }

    public void installScannerService(@Nullable IslandScannerService scannerService) {
        this.scannerService = scannerService != null ? scannerService : IslandScannerService.NOOP;
    }

    public void installBankService(@Nullable IslandBankService bankService) {
        this.bankService = bankService != null ? bankService : IslandBankService.NOOP;
    }

    public CoreProfiler profiler() {
        return profiler;
    }

    public DiagnosticsService diagnostics() {
        return diagnosticsService;
    }

    public RegionPurgeService regionPurge() {
        return regionPurgeService;
    }

    public ChunkPregenService chunkPregen() {
        return chunkPregenService;
    }

    public ClusterPresenceService clusterPresence() {
        return clusterPresenceService;
    }

    public HousekeepingService housekeeping() {
        return housekeepingService;
    }

    public GitHubUpdateChecker updateChecker() {
        return updateChecker;
    }

    public void installUiService(UiService uiService) {
        this.uiService = uiService != null ? uiService : UiService.NOOP;
    }

    public void installEconomyService(EconomyService economyService) {
        this.economyService = economyService != null ? economyService : EconomyService.NOOP;
    }

    public void setEconomyRediscoverer(@Nullable Supplier<EconomyService> economyRediscoverer) {
        this.economyRediscoverer = economyRediscoverer;
    }

    public void setHooksRefresher(@Nullable Runnable hooksRefresher) {
        this.hooksRefresher = hooksRefresher;
    }

    public boolean rediscoverEconomy() {
        Supplier<EconomyService> rediscoverer = this.economyRediscoverer;
        if (rediscoverer != null) {
            try {
                installEconomyService(rediscoverer.get());
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("Economy rediscovery failed: {}", ex.getMessage());
            }
        }
        return economyService.isAvailable();
    }

    private static boolean hasAnyConfiguredEconomyCost(CoreConfig.EconomySection ecoCfg) {
        return ecoCfg.enabled() && (ecoCfg.createIslandCost() > 0.0
                || ecoCfg.resetIslandCost() > 0.0
                || ecoCfg.changeBiomeCost() > 0.0
                || ecoCfg.expandRadiusCostPerBlock() > 0.0
                || ecoCfg.createWarpCost() > 0.0
                || ecoCfg.createHomeCost() > 0.0);
    }

    public TeamChatService teamChat() {
        return teamChatService;
    }

    public IslandEnvironmentAndFlyListener environmentAndFly() {
        return environmentAndFlyListener;
    }

    public PlayerDataServiceImpl mutablePlayerData() {
        return playerDataService;
    }

    public IslandManagerImpl mutableIslands() {
        return islandManager;
    }

    public HikariStorageEngine mutableStorage() {
        return storage;
    }

    public PermissionRegistryImpl mutablePermissions() {
        return permissionRegistry;
    }

    public PermissionTemplateServiceImpl mutableTemplates() {
        return templateService;
    }

    public DatabaseBackupService backups() {
        return backupService;
    }

    public SchematicCaptureService schematicCapture() {
        return schematicCaptureService;
    }

    public BlueprintServiceImpl mutableBlueprints() {
        return blueprintService;
    }

    public IslandVisualManager islandVisuals() {
        return islandVisualManager;
    }

    @Override
    public boolean isBypassing(Player player) {
        return protectionHelper.hasEffectiveBypass(player);
    }

    @Override
    public boolean toggleBypass(Player player) {
        return protectionHelper.toggleBypass(player);
    }

    @Override
    public boolean toggleDebug(Player player) {
        return protectionHelper.toggleDiagnostic(player);
    }

    @Override
    public void syncPlayerFly(Player player) {
        environmentAndFlyListener.syncPlayerFlyNow(player);
    }

    @Override
    public boolean toggleTeamChat(Player player) {
        return teamChatService.toggleTeamChat(player.getUniqueId());
    }

    @Override
    public boolean sendTeamChat(Player player, com.aether.sky.api.island.Island island, String message) {
        return teamChatService.dispatchTeamMessage(player, island, message);
    }
}
