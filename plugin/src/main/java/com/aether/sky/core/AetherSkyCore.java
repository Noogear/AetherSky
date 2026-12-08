package com.aether.sky.core;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.config.core.AetherDataLayout;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.item.CustomContentReloadBridge;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.yaml.YamlFormat;
import com.aether.extension.OperationResult;
import com.aether.extension.ServicePriority;
import com.aether.extension.ServiceRegistry;
import com.aether.text.AetherText;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.core.platform.ActionHintRegistryImpl;
import com.aether.sky.core.platform.IslandCommandRegistryImpl;
import com.aether.sky.core.platform.IslandContextResolverImpl;
import com.aether.sky.core.platform.PlaceholderRegistryImpl;
import com.aether.sky.core.world.IslandSnapshotServiceImpl;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.core.economy.CoreEconomyChargeListener;
import com.aether.sky.core.economy.CoreLedgerEconomyService;
import com.aether.economy.ledger.EconomyLedgerService;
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
import com.aether.sky.core.world.PersistentChunkGuard;
import com.aether.sky.core.world.PendingSlotDrainService;
import com.aether.sky.core.limit.QuotaResolverImpl;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.spi.DefaultIslandModifierService;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.island.IslandCoopService;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.IslandInviteService;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandMembershipService;
import com.aether.sky.api.island.IslandPermissionService;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.permission.PermissionTemplateService;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.protection.ProtectionRuleRegistry;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.addon.AddonManagerImpl;
import com.aether.sky.core.command.CoreAdminCommands;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.config.ProtectionRulesConfig;
import com.aether.sky.core.island.IslandCoopServiceImpl;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandGeometryServiceImpl;
import com.aether.sky.core.island.IslandInviteServiceImpl;
import com.aether.sky.core.island.IslandLifecycleServiceImpl;
import com.aether.sky.core.island.IslandMembershipServiceImpl;
import com.aether.sky.core.island.IslandPermissionServiceImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.listener.BlockProtectionListener;
import com.aether.sky.core.listener.DirtyChunkListener;
import com.aether.sky.core.listener.EntityProtectionListener;
import com.aether.sky.core.listener.EnvironmentProtectionListener;
import com.aether.sky.core.listener.InteractionProtectionListener;
import com.aether.sky.core.listener.MovementAndBorderListener;
import com.aether.sky.core.listener.PlayerActionProtectionListener;
import com.aether.sky.core.listener.PlayerLifecycleListener;
import com.aether.sky.core.listener.ProtectionHelper;
import com.aether.sky.core.listener.VisitorProtectionListener;
import com.aether.sky.core.listener.WorldBoundaryListener;
import com.aether.sky.core.listener.WorldSafeguardListener;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.protection.ProtectionRuleRegistryImpl;
import com.aether.sky.core.storage.DatabaseBackupService;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import com.aether.sky.core.visual.DefaultVisualService;
import com.aether.sky.core.world.TeleportServiceImpl;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.core.world.WorldManagerImpl;
import com.aether.protection.ProtectionProvider;
import com.aether.protection.RegionQuotaProvider;
import com.aether.sky.hook.compat.AetherSkyProtectionProvider;
import com.aether.sky.hook.compat.CompatHooksBridge;
import com.aether.sky.hook.compat.CoreRootPlaceholders;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Central Paper/Folia runtime wiring all AetherSky infrastructure components.
 */
public final class AetherSkyCore implements AetherSkyProvider {

    private final Plugin plugin;
    private final AetherScheduler scheduler;
    private final ConfigManager configManager;
    private CustomContentReloadBridge.Handle customContent;
    private final ConfigHandle<CoreConfig> configHandle;
    private final ConfigHandle<ProtectionRulesConfig> protectionRulesHandle;
    private final ConfigHandle<com.aether.sky.core.config.PricingConfig> pricingHandle;
    private final com.aether.sky.core.economy.StaticPricingEngine fallbackPricingEngine;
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
    private final ServiceRegistry serviceRegistry;
    private final ActionHintRegistryImpl actionHintRegistry;
    private final AddonManagerImpl addonManager;
    private final IslandContextResolverImpl contextResolver;
    private final com.aether.text.placeholder.registry.CompiledExpansion placeholderExpansion;
    private final CoreRootPlaceholders corePlaceholders;
    private final PlaceholderRegistryImpl placeholderRegistry;
    private final IslandCommandRegistryImpl islandCommandRegistry;
    private final IslandCoreState islandState;
    private final IslandGeometryServiceImpl geometryService;
    private final IslandMembershipServiceImpl membershipService;
    private final IslandCoopServiceImpl coopService;
    private final IslandInviteServiceImpl inviteService;
    private final IslandPermissionServiceImpl islandPermissionService;
    private final IslandLifecycleServiceImpl lifecycleService;
    private final WorldEditEngine worldEditEngine;
    private final ProtectionHelper protectionHelper;
    private final PlayerDataServiceImpl playerDataService;
    private final VisitorProtectionListener visitorProtectionListener;
    private final DatabaseBackupService backupService;
    private final AuditLogServiceImpl auditLogService;
    private final CooldownServiceImpl cooldownService;
    private final DefaultIslandModifierService modifierService;
    private final QuotaResolverImpl quotaResolver;
    private final CoreProfiler profiler;
    private final DiagnosticsService diagnosticsService;
    private final IslandSnapshotServiceImpl snapshotService;
    private final ChunkPregenService chunkPregenService;
    private final PendingSlotDrainService slotDrain;
    private final ClusterPresenceService clusterPresenceService;
    private final HousekeepingService housekeepingService;
    private final GitHubUpdateChecker updateChecker;
    private final AetherSkyProtectionProvider ecosystemProtectionProvider;
    private @Nullable com.aether.hook.permission.UnifiedPermissionService unifiedPermissions;
    private @Nullable ScheduledTask housekeepingTask;
    private volatile IslandScannerService scannerService = IslandScannerService.NOOP;
    private volatile IslandBankService bankService = IslandBankService.NOOP;

    private @Nullable ScheduledTask flushTask;
    private @Nullable ScheduledTask coopSweepTask;
    private @Nullable ScheduledTask clusterPollTask;
    private @Nullable ScheduledTask autoPurgeTask;
    private @Nullable ScheduledTask autoBackupTask;
    private @Nullable AutoCloseable clusterSubscription;

    public AetherSkyCore(Plugin plugin, Function<AetherSkyCore, WorldEditEngine> engineFactory) throws Exception {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        AetherText.setPlugin(this.plugin);
        this.scheduler = new AetherScheduler(this.plugin);

        Path dataDir = plugin.getDataPath();
        ResourceProvider coreResources = PaperDiagnostics.resourceProvider(plugin);

        this.configManager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        this.configHandle = configManager.fork()
                .unknownKeys(com.aether.config.bind.UnknownKeyPolicy.ERROR)
                .strictMode(true)
                .build().load(CoreConfig.class, dataDir.resolve("config.yml"));
        PaperDiagnostics.flush(configHandle.lastDiagnostics(), plugin.getComponentLogger());
        CoreConfig cfg = configHandle.get();
        AetherText.setPalette(cfg.effectiveTheme().toPalette());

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
        Path pricingPath = dataDir.resolve("pricing.yml");
        if (Files.notExists(pricingPath)) {
            try (InputStream in = coreResources.open("pricing.yml")) {
                if (in != null) {
                    Files.createDirectories(pricingPath.getParent());
                    Files.copy(in, pricingPath);
                }
            } catch (Exception ignored) {
            }
        }
        this.pricingHandle = configManager.load(com.aether.sky.core.config.PricingConfig.class, pricingPath);
        PaperDiagnostics.flush(pricingHandle.lastDiagnostics(), plugin.getComponentLogger());
        this.fallbackPricingEngine = new com.aether.sky.core.economy.StaticPricingEngine(
                pricingHandle.get(),
                () -> Bukkit.getServer() == null ? null : Bukkit.getServicesManager().load(EconomyLedgerService.class)
        );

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
        this.serviceRegistry = ServiceRegistry.create();
        this.serviceRegistry.register(BorderService.class, this.visualService.borders(), "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(EconomyService.class,
                new CoreLedgerEconomyService(this,
                        () -> Bukkit.getServer() == null ? null : Bukkit.getServicesManager().load(EconomyLedgerService.class),
                        configHandle::get),
                "core", ServicePriority.LOW);
        this.actionHintRegistry = new ActionHintRegistryImpl();
        this.addonManager = new AddonManagerImpl(
                plugin,
                dataDir.resolve("addons"),
                configManager,
                this,
                plugin.getComponentLogger(),
                () -> configHandle.get().effectiveAddons().logConfigDiagnostics()
        );
        this.contextResolver = new IslandContextResolverImpl(spatialIndex, addonManager);
        this.placeholderExpansion = com.aether.hook.placeholder.AetherPlaceholders.register(
                plugin, "aethersky", cfg.effectiveHooks().placeholderApiEnabled());
        this.placeholderRegistry = new PlaceholderRegistryImpl(placeholderExpansion,
                new com.aether.sky.api.placeholder.SkyContextKeys(contextResolver, spatialIndex, this::placeholderLocale));
        applyPlaceholderHooks(cfg.effectiveHooks());
        this.islandCommandRegistry = new IslandCommandRegistryImpl(addonManager, plugin, messageBundle);
        this.islandCommandRegistry.registerSharedSuggestions(this);
        this.worldEditEngine = Objects.requireNonNull(engineFactory.apply(this), "worldEditEngine");
        this.islandState = new IslandCoreState(
                plugin,
                executors,
                scheduler,
                spatialIndex,
                storage,
                permissionRegistry,
                templateService,
                this::worldEdit,
                id -> addonManager.activeGameMode().filter(gm -> gm.gameModeId().equals(id)).orElse(null),
                syncBus,
                cfg.performance().maxConcurrentCreations(),
                messageBundle,
                worldManager,
                teleportService
        );
        this.islandState.setPlaceholderRegistry(placeholderRegistry);
        this.islandState.setIslandDefaults(() -> configHandle.get().islandDefaults());
        this.islandState.setLifecycleConfig(() -> configHandle.get().playerLifecycle());
        this.islandState.setCoopConfig(() -> configHandle.get().coop());
        this.islandState.setMaintenanceConfig(() -> configHandle.get().maintenance());
        this.islandState.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.islandState.setPasteDefaultsConfig(() -> configHandle.get().effectiveWorldEngine());

        this.geometryService = new IslandGeometryServiceImpl(islandState);
        this.membershipService = new IslandMembershipServiceImpl(islandState);
        this.coopService = new IslandCoopServiceImpl(islandState);
        this.inviteService = new IslandInviteServiceImpl(islandState, membershipService);
        this.islandPermissionService = new IslandPermissionServiceImpl(islandState, membershipService);
        this.lifecycleService = new IslandLifecycleServiceImpl(islandState, geometryService);

        this.serviceRegistry.register(IslandLifecycleService.class, this.lifecycleService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(IslandMembershipService.class, this.membershipService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(IslandCoopService.class, this.coopService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(IslandInviteService.class, this.inviteService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(IslandGeometryService.class, this.geometryService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(IslandPermissionService.class, this.islandPermissionService, "core", ServicePriority.LOWEST);

        this.protectionHelper = new ProtectionHelper(
                spatialIndex,
                worldManager,
                messageBundle,
                () -> configHandle.get().performance().denyNoticeCooldownMs(),
                protectionRules,
                () -> configHandle.get().protection().allowOffIslandInteract(),
                () -> configHandle.get().protection().requireBypassToggle()
        );
        this.islandState.setOperationDeniedTracer(protectionHelper::emitOperationDeniedTrace);
        this.playerDataService = new PlayerDataServiceImpl(storage);
        this.playerDataService.setLocaleChangeListener(id -> placeholderRegistry.invalidatePlayer(id, "core"));
        this.messageBundle.setLocaleResolver(player -> playerDataService.findById(player.getUniqueId())
                .map(com.aether.sky.api.player.PlayerProfile::parsedPreferredLocale)
                .orElse(null));
        this.teleportService.setWarmupDependencies(messageBundle, worldManager);
        this.teleportService.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.islandState.setPlayerDataService(playerDataService);
        this.protectionHelper.setFeedbackConfig(() -> configHandle.get().effectiveFeedback());
        this.visitorProtectionListener = new VisitorProtectionListener(
                spatialIndex, worldManager, messageBundle, protectionHelper,
                () -> configHandle.get().playerLifecycle());
        this.backupService = new DatabaseBackupService(storage, dataDir);
        this.islandState.setBlueprintServiceSupplier(this::blueprints);
        this.auditLogService = new AuditLogServiceImpl(storage);
        this.cooldownService = new CooldownServiceImpl(storage);
        this.islandState.setCooldownServiceSupplier(this::cooldowns);
        this.modifierService = new DefaultIslandModifierService();
        this.quotaResolver = new QuotaResolverImpl(modifierService);
        this.serviceRegistry.register(IslandModifierService.class, this.modifierService, "core", ServicePriority.LOWEST);
        this.serviceRegistry.register(QuotaResolver.class, this.quotaResolver, "core", ServicePriority.LOWEST);
        this.profiler = new CoreProfiler();
        this.diagnosticsService = new DiagnosticsService(this, dataDir);
        this.protectionHelper.setProfiler(profiler);
        this.islandState.setAuditLogService(auditLogService);
        this.islandState.setProfiler(profiler);
        this.snapshotService = new IslandSnapshotServiceImpl(dataDir, this::worldEdit, () -> configHandle.get().maintenance(), auditLogService);
        this.islandState.setQuotaResolver(quotaResolver);
        this.islandState.setSnapshotService(snapshotService);
        this.protectionHelper.setProtectionConfig(() -> configHandle.get().protection());
        var persistentChunkGuard = new PersistentChunkGuard(scheduler, () -> configHandle.get().protection());
        this.islandState.setPersistentChunkGuard(persistentChunkGuard);
        this.chunkPregenService = new ChunkPregenService(plugin, persistentChunkGuard);
        this.slotDrain = new PendingSlotDrainService(islandState, storage, persistentChunkGuard, syncBus,
                this::worldEdit, executors.io());
        this.clusterPresenceService = new ClusterPresenceService(syncBus);
        this.housekeepingService = new HousekeepingService(storage, auditLogService, cooldownService, () -> configHandle.get().maintenance(), profiler);
        this.updateChecker = new GitHubUpdateChecker("Noogear/AetherSky", plugin.getPluginMeta().getVersion(), executors.io());
        this.ecosystemProtectionProvider = new AetherSkyProtectionProvider(protectionHelper, worldManager, spatialIndex);
        this.corePlaceholders = new CoreRootPlaceholders(this);
        corePlaceholders.register(placeholderRegistry);
    }

    public void startup() throws Exception {
        AetherSkyAPI.setProvider(this);
        Bukkit.getServicesManager().register(AetherSkyProvider.class, this, plugin, org.bukkit.plugin.ServicePriority.Normal);
        Bukkit.getServicesManager().register(ProtectionProvider.class, ecosystemProtectionProvider, plugin, org.bukkit.plugin.ServicePriority.Normal);
        Bukkit.getServicesManager().register(RegionQuotaProvider.class, ecosystemProtectionProvider, plugin, org.bukkit.plugin.ServicePriority.Normal);
        Bukkit.getServicesManager().register(com.aether.economy.pricing.PricingEngineSPI.class, fallbackPricingEngine, plugin, org.bukkit.plugin.ServicePriority.Low);
        try {
            Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, "BungeeCord");
        } catch (Throwable ignored) {
        }


        // 1. Discover & load addons (so custom permissions/settings are registered before hydration & rule binding)
        addonManager.discoverAndLoadAll();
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

        // 3. Enable addons (GameModeAddon first, then feature addons)
        CoreIslandPlayerCommands.installBaselineSubcommands(islandCommandRegistry, this);
        addonManager.enableAll();
        customContent = CustomContentReloadBridge.attach(plugin);
        addonManager.activeGameMode().ifPresent(gm ->
                CoreIslandPlayerCommands.registerGameModeRoot(islandCommandRegistry, this, gm));

        // 4. Populate spatial index & spiral slot allocator for the active game mode
        islandState.loadHydrated(hydrated, addonManager.activeGameMode().orElse(null));
        templateService.resyncPresetsIfNeeded();

        // 5. Register core listeners & Brigadier commands
        var pm = Bukkit.getPluginManager();
        var coreCharges = new CoreEconomyChargeListener(
                () -> configHandle.get().effectiveEconomy(), this::economy, messageBundle);
        coreCharges.registerHints(actionHintRegistry);
        registerResetLimitHint();
        pm.registerEvents(coreCharges, plugin);
        pm.registerEvents(worldManager, plugin);
        pm.registerEvents(teleportService, plugin);
        pm.registerEvents(visitorProtectionListener, plugin);
        pm.registerEvents(new BlockProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new InteractionProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new EntityProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new EnvironmentProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new PlayerActionProtectionListener(protectionHelper), plugin);
        pm.registerEvents(new WorldBoundaryListener(protectionHelper, teleportService, geometryService, () -> configHandle.get().protection()), plugin);
        var safeguard = new WorldSafeguardListener(worldManager, () -> configHandle.get().protection());
        pm.registerEvents(safeguard, plugin);
        var movementListener = new MovementAndBorderListener(
                spatialIndex, worldManager, visualService, messageBundle,
                teleportService, () -> configHandle.get().protection(), protectionHelper);
        movementListener.setExtendedDependencies(
                playerDataService, geometryService, contextResolver,
                () -> configHandle.get().playerLifecycle(),
                () -> configHandle.get().effectiveFeedback());
        movementListener.setPlugin(plugin);
        islandState.setSizeChangedHook(movementListener::refreshBordersForIsland);
        pm.registerEvents(movementListener, plugin);
        com.aether.packet.AetherNettyIngress.installBootstrap(plugin);
        var spatialEngine = com.aether.runtime.spatial.AsyncSpatialEngine.sharedOrLocal(plugin);
        spatialEngine.subscribeAsync(plugin, 0.0, 0L, null, pose -> movementListener.onAsyncPose(spatialEngine, pose));
        var lifecycleListener = new PlayerLifecycleListener(
                plugin, storage, messageBundle, spatialIndex, worldManager,
                teleportService, () -> configHandle.get().playerLifecycle(),
                pid -> {
                    coopService.handlePlayerQuitForCoops(pid);
                    protectionHelper.clearPlayerSession(pid);
                    quotaResolver.invalidatePlayer(pid);
                });
        lifecycleListener.setExtendedDependencies(playerDataService, lifecycleService, addonManager, contextResolver);
        pm.registerEvents(lifecycleListener, plugin);
        pm.registerEvents(new DirtyChunkListener(spatialIndex), plugin);
        pm.registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onLocaleChange(org.bukkit.event.player.PlayerLocaleChangeEvent event) {
                placeholderRegistry.invalidatePlayer(event.getPlayer().getUniqueId(), "core");
            }
        }, plugin);

        CoreAdminCommands.register(this);
        islandCommandRegistry.attachToLifecycle(plugin);
        this.unifiedPermissions = new com.aether.hook.permission.UnifiedPermissionService(plugin);
        this.unifiedPermissions.onPermissionRecalculate(pid -> {
            quotaResolver.invalidatePlayer(pid);
            placeholderRegistry.invalidatePlayer(pid, null);
        });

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
            addonManager.activeGameMode().ifPresent(gm -> {
                ensureGameModeWorld(gm.primaryWorldSpec());
                for (WorldSpec extra : gm.extraWorldSpecs()) {
                    ensureGameModeWorld(extra);
                }
            });
            addonManager.markReadyAll();
            plugin.getLogger().info("Economy provider=" + economy().providerName()
                    + ", failClosed=" + economy().isFailClosed());
            Bukkit.getPluginManager().callEvent(new AetherSkyReadyEvent());
        });
    }

    private void registerResetLimitHint() {
        actionHintRegistry.register(ActionHintRegistry.RESET_ISLAND, "core", ac -> {
            Player p = ac.player();
            if (p == null || p.hasPermission(SkyPermissions.BYPASS_LIMITS)) {
                return null;
            }
            GameModeAddon gm = ac.gameMode();
            if (gm == null) {
                gm = addonManager.activeGameMode().orElse(null);
            }
            if (gm == null || gm.maxResets() <= 0) {
                return null;
            }
            int maxResets = quotas().resolveQuota(p, ac.island(), gm.gameModeId(), "resets", gm.maxResets());
            if (maxResets <= 0) {
                return null;
            }
            int used = playerDataService.meta(p.getUniqueId())
                    .getOrDefault(PlayerMetaKeys.resetCount(gm.gameModeId()), 0);
            boolean exhausted = used >= maxResets;
            var line = messageBundle.render(messageBundle.resolveLocale(p),
                    exhausted ? "player-cmd.reset-hint-exhausted" : "player-cmd.reset-hint-remaining",
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("used", String.valueOf(used)),
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("max", String.valueOf(maxResets)));
            return new ActionHintRegistry.ActionHint("core", null, null, null, line, exhausted);
        });
    }

    private void handleClusterSyncMessage(ClusterSyncBus.SyncMessage msg) {
        switch (msg.action()) {
            case ISLAND_UPDATED, PERMISSION_CHANGED, ISLAND_DELETED -> {
                if (msg.islandId() != null) {
                    islandState.reloadIslandFromStorage(msg.islandId());
                }
            }
            case TEMPLATE_UPDATED -> templateService.reloadPresets();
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
        slotDrain.stop();
        if (customContent != null) {
            customContent.close();
            customContent = null;
        }
        if (unifiedPermissions != null) {
            try {
                unifiedPermissions.close();
            } catch (Exception ignored) {
            }
            unifiedPermissions = null;
        }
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
        addonManager.disableAll();
        try {
            auditLogService.close();
        } catch (Throwable ignored) {
        }
        storage.close();
        executors.shutdown();
        Bukkit.getServicesManager().unregister(com.aether.economy.pricing.PricingEngineSPI.class, fallbackPricingEngine);
        Bukkit.getServicesManager().unregister(ProtectionProvider.class, ecosystemProtectionProvider);
        Bukkit.getServicesManager().unregister(RegionQuotaProvider.class, ecosystemProtectionProvider);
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
                task -> {
                    coopService.sweepExpiredCoops();
                    inviteService.purgeExpired();
                },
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
                    task -> lifecycleService.purgeInactiveIslands(java.time.Duration.ofDays(autoPurgeDays)),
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
                    AetherText.setPalette(configHandle.get().effectiveTheme().toPalette());
                    messageBundle.setDefaultLocale(configHandle.get().locale());
                    return protectionRulesHandle.reloadAsync(executors.io());
                })
                .thenCompose(r -> {
                    PaperDiagnostics.flush(protectionRulesHandle.lastDiagnostics(), plugin.getComponentLogger());
                    protectionRules.applyConfigOverrides(
                            protectionRulesHandle.get(), permissionRegistry, plugin.getComponentLogger());
                    return pricingHandle.reloadAsync(executors.io());
                })
                .thenCompose(r -> {
                    PaperDiagnostics.flush(pricingHandle.lastDiagnostics(), plugin.getComponentLogger());
                    fallbackPricingEngine.reload(pricingHandle.get());
                    return messageBundle.reloadAsync(executors.io());
                })
                .thenCompose(r -> templateService.reloadPresets())
                .thenCompose(r -> {
                    worldEditEngine.invalidateCache();
                    quotaResolver.clearCache();
                    applyPlaceholderHooks(configHandle.get().effectiveHooks());
                    corePlaceholders.clearLabels();
                    placeholderRegistry.invalidateGlobal(null);
                    CompatHooksBridge.reconcile(plugin, configHandle.get().effectiveHooks());
                    reschedulePeriodicTasks();
                    int nextMaxConcurrent = configHandle.get().performance().maxConcurrentCreations();
                    if (nextMaxConcurrent != prevMaxConcurrent) {
                        plugin.getComponentLogger().warn(
                                "performance.max-concurrent-creations changed ({} -> {}); restart required for semaphore resize.",
                                prevMaxConcurrent, nextMaxConcurrent);
                    }
                    return addonManager.reloadAllAsync();
                });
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
    public IslandLifecycleService lifecycle() {
        return lifecycleService;
    }

    @Override
    public IslandMembershipService membership() {
        return membershipService;
    }

    @Override
    public IslandCoopService coops() {
        return coopService;
    }

    @Override
    public IslandInviteService invites() {
        return inviteService;
    }

    @Override
    public IslandGeometryService geometry() {
        return geometryService;
    }

    @Override
    public IslandPermissionService islandPermissions() {
        return islandPermissionService;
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
        return serviceRegistry.find(VisualService.class).orElse(visualService);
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
        return serviceRegistry.find(UiService.class).orElse(UiService.NOOP);
    }

    @Override
    public BlueprintService blueprints() {
        return serviceRegistry.find(BlueprintService.class).orElse(BlueprintService.NOOP);
    }

    @Override
    public EconomyService economy() {
        return serviceRegistry.find(EconomyService.class).orElse(EconomyService.NOOP);
    }

    @Override
    public IslandSnapshotService snapshots() {
        return serviceRegistry.find(IslandSnapshotService.class).orElse(snapshotService);
    }

    @Override
    public AuditLogService auditLog() {
        return serviceRegistry.find(AuditLogService.class).orElse(auditLogService);
    }

    @Override
    public CooldownService cooldowns() {
        return serviceRegistry.find(CooldownService.class).orElse(cooldownService);
    }

    @Override
    public QuotaResolver quotas() {
        return serviceRegistry.find(QuotaResolver.class).orElse(quotaResolver);
    }

    @Override
    public IslandScannerService scanner() {
        return serviceRegistry.find(IslandScannerService.class).orElse(scannerService);
    }

    @Override
    public IslandBankService bank() {
        return serviceRegistry.find(IslandBankService.class).orElse(bankService);
    }

    @Override
    public IslandModifierService modifiers() {
        return serviceRegistry.find(IslandModifierService.class).orElse(modifierService);
    }

    @Override
    public ServiceRegistry services() {
        return serviceRegistry;
    }

    @Override
    public ActionHintRegistry actionHints() {
        return actionHintRegistry;
    }

    @Override
    public PlaceholderRegistry placeholders() {
        return placeholderRegistry;
    }

    private Locale placeholderLocale(@Nullable org.bukkit.OfflinePlayer player) {
        if (player == null) return messageBundle.defaultLocale();
        var preferred = playerDataService.getOrDefault(player.getUniqueId()).parsedPreferredLocale();
        if (preferred != null) return preferred;
        var online = player instanceof Player p ? p : player.getPlayer();
        return online == null ? messageBundle.defaultLocale() : online.locale();
    }

    private void applyPlaceholderHooks(CoreConfig.HooksSection hooks) {
        placeholderExpansion.setExportToPapi(hooks.placeholderApiEnabled());
        var policy = hooks.parseExternalPlaceholders() ? com.aether.text.placeholder.registry.PlaceholderPolicy.ALL
                : com.aether.text.placeholder.registry.PlaceholderPolicy.LOCAL_ONLY;
        messageBundle.setPlaceholderPolicy(policy);
        com.aether.hook.placeholder.AetherPlaceholders.setPolicy(plugin, policy);
    }

    @Override
    public IslandCommandRegistry commandRegistry() {
        return islandCommandRegistry;
    }

    @Override
    public IslandContextResolver contextResolver() {
        return contextResolver;
    }

    public void installScannerService(@Nullable IslandScannerService scannerService) {
        this.scannerService = scannerService != null ? scannerService : IslandScannerService.NOOP;
        replaceCoreService(IslandScannerService.class, scannerService);
    }

    public void installBankService(@Nullable IslandBankService bankService) {
        this.bankService = bankService != null ? bankService : IslandBankService.NOOP;
        replaceCoreService(IslandBankService.class, bankService);
    }

    public CoreProfiler profiler() {
        return profiler;
    }

    public DiagnosticsService diagnostics() {
        return diagnosticsService;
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

    private <T> void replaceCoreService(Class<T> type, @Nullable T instance) {
        for (ServiceRegistry.Registration<?> reg : serviceRegistry.snapshotAll()) {
            if (reg.type() == type && "core".equals(reg.ownerId())) {
                serviceRegistry.unregister(reg);
            }
        }
        if (instance != null) {
            serviceRegistry.register(type, instance, "core", ServicePriority.LOW);
        }
    }

    public VisitorProtectionListener visitorProtection() {
        return visitorProtectionListener;
    }

    public PlayerDataServiceImpl mutablePlayerData() {
        return playerDataService;
    }

    public PendingSlotDrainService slotDrain() {
        return slotDrain;
    }

    public IslandCoreState islandState() {
        return islandState;
    }

    public IslandCommandRegistryImpl commandRegistryImpl() {
        return islandCommandRegistry;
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
    public boolean isDebugging(Player player) {
        return protectionHelper.isDiagnosticActive(player);
    }

    @Override
    public void traceOperationDenied(Player player, String operation, OperationResult<?> result) {
        protectionHelper.emitOperationDeniedTrace(player, operation, result);
    }
}
