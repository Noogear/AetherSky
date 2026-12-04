package com.aether.sky.core.island;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandBanEvent;
import com.aether.sky.api.event.IslandCoopChangeEvent;
import com.aether.sky.api.event.IslandExpelEvent;
import com.aether.sky.api.event.IslandHomeChangeEvent;
import com.aether.sky.api.event.IslandMemberJoinEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandPermissionChangeEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreDeleteEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.event.IslandSettingChangeEvent;
import com.aether.sky.api.event.IslandTransferOwnerEvent;
import com.aether.sky.api.event.IslandUnbanEvent;
import com.aether.sky.api.event.IslandWarpChangeEvent;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.event.IslandBiomeChangeEvent;
import com.aether.sky.api.event.IslandMemberRoleChangeEvent;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.island.Island;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCoopPolicy;
import com.aether.sky.api.island.IslandManager;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.core.blueprint.BlueprintServiceImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Async island lifecycle and state mutation manager backed by bounded creation concurrency,
 * {@link SpiralSlotAllocator}, {@link WorldEditEngine}, and {@link HikariStorageEngine}.
 */
public final class IslandManagerImpl implements IslandManager {

    static final int DEFAULT_CENTER_Y = 100;
    public static final IslandMetaKey<Boolean> KEY_PURGE_PROTECTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "purge_protected"));
    public static final IslandMetaKey<String> KEY_BUNDLE_ID =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "blueprint_bundle"));
    static final IslandMetaKey<Boolean> KEY_NETHER_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "nether_pasted"));
    static final IslandMetaKey<Boolean> KEY_END_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "end_pasted"));
    static final long ACTIVITY_PERSIST_THROTTLE_MS = 60_000L;

    final Plugin plugin;
    final @Nullable AetherScheduler scheduler;
    final SpatialIslandIndex spatialIndex;
    final PermissionRegistryImpl permissionRegistry;
    final PermissionTemplateServiceImpl templateService;
    final HikariStorageEngine storage;
    final AetherExecutors executors;
    final Supplier<WorldEditEngine> worldEditSupplier;
    final Function<String, GameModeAddon> gameModeLookup;
    final Semaphore creationLimiter;
    volatile ClusterSyncBus syncBus;
    final Supplier<CoreConfig.IslandDefaultsSection> islandDefaults;
    final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    final Supplier<CoreConfig.CoopSection> coopConfig;
    final @Nullable MessageBundle messages;
    final @Nullable WorldManager worldManager;
    final @Nullable TeleportService teleportService;
    volatile @Nullable PlayerDataService playerDataService;
    volatile @Nullable BlueprintServiceImpl blueprintService;
    volatile Supplier<CoreConfig.MaintenanceSection> maintenanceConfig =
            () -> CoreConfig.MaintenanceSection.DEFAULTS;
    volatile Supplier<CoreConfig.BlueprintSection> blueprintConfig =
            () -> CoreConfig.BlueprintSection.DEFAULTS;
    volatile Supplier<CoreConfig.EconomySection> economyConfig =
            () -> CoreConfig.EconomySection.DEFAULTS;
    volatile Supplier<CoreConfig.FeedbackSection> feedbackConfig =
            () -> CoreConfig.FeedbackSection.DEFAULTS;
    volatile Supplier<EconomyService> economySupplier = () -> EconomyService.NOOP;
    volatile AuditLogService auditLogService = AuditLogService.NOOP;
    volatile QuotaResolver quotaResolver = QuotaResolver.NOOP;
    volatile IslandSnapshotService snapshotService = IslandSnapshotService.NOOP;
    volatile @Nullable CoreProfiler profiler;

    final Map<String, SpiralSlotAllocator> allocators = new ConcurrentHashMap<>();
    final Map<String, CompletableFuture<Void>> dimensionPasteInFlight = new ConcurrentHashMap<>();
    final Set<UUID> resetInFlight = ConcurrentHashMap.newKeySet();
    final Map<UUID, IslandImpl> softDeletedIslands = new ConcurrentHashMap<>();
    final Map<UUID, Long> lastActivityWriteMs = new ConcurrentHashMap<>();
    final Map<String, Integer> bundleUsageCounts = new ConcurrentHashMap<>();
    volatile Predicate<UUID> onlineChecker = id -> Bukkit.getServer() != null && Bukkit.getPlayer(id) != null;
    volatile @Nullable java.util.function.Consumer<Island> radiusChangedHook;
    final IslandLifecycleOps lifecycleOps = new IslandLifecycleOps(this);
    final IslandWorldAndLocationOps worldOps = new IslandWorldAndLocationOps(this);
    final IslandMemberAndCoopOps memberOps = new IslandMemberAndCoopOps(this);

    public IslandManagerImpl(
            Plugin plugin,
            SpatialIslandIndex spatialIndex,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            HikariStorageEngine storage,
            AetherExecutors executors,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, GameModeAddon> gameModeLookup,
            int maxConcurrentCreations
    ) {
        this(plugin, spatialIndex, permissionRegistry, templateService, storage, executors,
                worldEditSupplier, gameModeLookup, maxConcurrentCreations, new NoOpClusterSyncBus("local"),
                IslandManagerImpl::defaultIslandSection, IslandManagerImpl::defaultLifecycleSection,
                IslandManagerImpl::defaultCoopSection, null);
    }

    public IslandManagerImpl(
            Plugin plugin,
            SpatialIslandIndex spatialIndex,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            HikariStorageEngine storage,
            AetherExecutors executors,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, GameModeAddon> gameModeLookup,
            int maxConcurrentCreations,
            ClusterSyncBus syncBus
    ) {
        this(plugin, spatialIndex, permissionRegistry, templateService, storage, executors,
                worldEditSupplier, gameModeLookup, maxConcurrentCreations, syncBus,
                IslandManagerImpl::defaultIslandSection, IslandManagerImpl::defaultLifecycleSection,
                IslandManagerImpl::defaultCoopSection, null);
    }

    public IslandManagerImpl(
            Plugin plugin,
            SpatialIslandIndex spatialIndex,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            HikariStorageEngine storage,
            AetherExecutors executors,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, GameModeAddon> gameModeLookup,
            int maxConcurrentCreations,
            ClusterSyncBus syncBus,
            Supplier<CoreConfig.IslandDefaultsSection> islandDefaults,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig
    ) {
        this(plugin, spatialIndex, permissionRegistry, templateService, storage, executors,
                worldEditSupplier, gameModeLookup, maxConcurrentCreations, syncBus,
                islandDefaults, lifecycleConfig, IslandManagerImpl::defaultCoopSection, null);
    }

    public IslandManagerImpl(
            Plugin plugin,
            SpatialIslandIndex spatialIndex,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            HikariStorageEngine storage,
            AetherExecutors executors,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, GameModeAddon> gameModeLookup,
            int maxConcurrentCreations,
            ClusterSyncBus syncBus,
            Supplier<CoreConfig.IslandDefaultsSection> islandDefaults,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig,
            Supplier<CoreConfig.CoopSection> coopConfig,
            @Nullable MessageBundle messages
    ) {
        this(plugin, spatialIndex, permissionRegistry, templateService, storage, executors,
                worldEditSupplier, gameModeLookup, maxConcurrentCreations, syncBus,
                islandDefaults, lifecycleConfig, coopConfig, messages, null, null);
    }

    public IslandManagerImpl(
            Plugin plugin,
            SpatialIslandIndex spatialIndex,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            HikariStorageEngine storage,
            AetherExecutors executors,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, GameModeAddon> gameModeLookup,
            int maxConcurrentCreations,
            ClusterSyncBus syncBus,
            Supplier<CoreConfig.IslandDefaultsSection> islandDefaults,
            Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig,
            Supplier<CoreConfig.CoopSection> coopConfig,
            @Nullable MessageBundle messages,
            @Nullable WorldManager worldManager,
            @Nullable TeleportService teleportService
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.spatialIndex = spatialIndex;
        this.permissionRegistry = permissionRegistry;
        this.templateService = templateService;
        this.storage = storage;
        this.executors = executors;
        this.worldEditSupplier = worldEditSupplier;
        this.gameModeLookup = gameModeLookup;
        this.creationLimiter = new Semaphore(Math.max(1, maxConcurrentCreations));
        this.syncBus = syncBus;
        this.islandDefaults = islandDefaults;
        this.lifecycleConfig = lifecycleConfig;
        this.coopConfig = coopConfig;
        this.messages = messages;
        this.worldManager = worldManager;
        this.teleportService = teleportService;
    }

    private static CoreConfig.IslandDefaultsSection defaultIslandSection() {
        return CoreConfig.IslandDefaultsSection.DEFAULTS;
    }

    private static CoreConfig.PlayerLifecycleSection defaultLifecycleSection() {
        return CoreConfig.PlayerLifecycleSection.DEFAULTS;
    }

    private static CoreConfig.CoopSection defaultCoopSection() {
        return CoreConfig.CoopSection.DEFAULTS;
    }

    @Override
    public int coopQuickExtendMinutes() {
        CoreConfig.CoopSection cfg = coopConfig != null ? coopConfig.get() : null;
        return cfg != null ? Math.max(1, cfg.quickExtendMinutes()) : 30;
    }

    public void setOnlineCheckerForTesting(Predicate<UUID> onlineChecker) {
        this.onlineChecker = onlineChecker != null ? onlineChecker : id -> Bukkit.getServer() != null && Bukkit.getPlayer(id) != null;
    }

    public void setPlayerDataService(@Nullable PlayerDataService playerDataService) {
        this.playerDataService = playerDataService;
    }

    public void setMaintenanceConfig(Supplier<CoreConfig.MaintenanceSection> maintenanceConfig) {
        this.maintenanceConfig = maintenanceConfig != null
                ? maintenanceConfig
                : () -> CoreConfig.MaintenanceSection.DEFAULTS;
    }

    public void setBlueprintService(@Nullable BlueprintServiceImpl blueprintService) {
        this.blueprintService = blueprintService;
    }

    public void setBlueprintConfig(Supplier<CoreConfig.BlueprintSection> blueprintConfig) {
        this.blueprintConfig = blueprintConfig != null ? blueprintConfig : () -> CoreConfig.BlueprintSection.DEFAULTS;
    }

    public void setEconomyConfig(Supplier<CoreConfig.EconomySection> economyConfig) {
        this.economyConfig = economyConfig != null ? economyConfig : () -> CoreConfig.EconomySection.DEFAULTS;
    }

    public void setFeedbackConfig(Supplier<CoreConfig.FeedbackSection> feedbackConfig) {
        this.feedbackConfig = feedbackConfig != null
                ? feedbackConfig
                : () -> CoreConfig.FeedbackSection.DEFAULTS;
    }

    CoreConfig.FeedbackSection feedback() {
        CoreConfig.FeedbackSection fb = feedbackConfig.get();
        return fb != null ? fb : CoreConfig.FeedbackSection.DEFAULTS;
    }

    void playPlayerFeedback(
            @Nullable UUID playerId,
            com.aether.config.paper.SoundSpec sound,
            com.aether.config.paper.ParticleSpec particle
    ) {
        if (playerId == null || Bukkit.getServer() == null) {
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            return;
        }
        if (scheduler != null) {
            scheduler.runForEntity(player, () -> {
                if (player.isOnline()) {
                    sound.play(player);
                    particle.spawn(player, player.getLocation());
                }
            }, null);
        } else {
            sound.play(player);
            particle.spawn(player, player.getLocation());
        }
    }

    public void setQuotaResolver(@Nullable QuotaResolver quotaResolver) {
        this.quotaResolver = quotaResolver != null ? quotaResolver : QuotaResolver.NOOP;
    }

    public void setSnapshotService(@Nullable IslandSnapshotService snapshotService) {
        this.snapshotService = snapshotService != null ? snapshotService : IslandSnapshotService.NOOP;
    }

    public void setAuditLogService(@Nullable AuditLogService auditLogService) {
        this.auditLogService = auditLogService != null ? auditLogService : AuditLogService.NOOP;
    }

    public void setProfiler(@Nullable CoreProfiler profiler) {
        this.profiler = profiler;
    }

    void recordAudit(UUID islandId, AuditAction action, @Nullable UUID actorId, @Nullable UUID targetId, String detail) {
        try {
            auditLogService.record(islandId, action, actorId, targetId, detail);
        } catch (Throwable ignored) {
        }
    }

    public void setEconomySupplier(Supplier<EconomyService> economySupplier) {
        this.economySupplier = economySupplier != null ? economySupplier : () -> EconomyService.NOOP;
    }

    public void setRadiusChangedHook(@Nullable java.util.function.Consumer<Island> hook) {
        this.radiusChangedHook = hook;
    }

    public void setSyncBus(ClusterSyncBus syncBus) {
        if (syncBus != null) {
            this.syncBus = syncBus;
        }
    }

    public Collection<IslandImpl> softDeletedIslandsSnapshot() {
        return List.copyOf(softDeletedIslands.values());
    }

    public java.util.Optional<IslandImpl> findSoftDeleted(UUID islandId) {
        return java.util.Optional.ofNullable(softDeletedIslands.get(islandId));
    }

    public void loadHydrated(
            HikariStorageEngine.HydratedData data,
            Collection<GameModeAddon> gameModes
    ) {
        bundleUsageCounts.clear();
        for (Map.Entry<String, String> entry : data.systemMeta().entrySet()) {
            if (entry.getKey().startsWith("bundle_uses:")) {
                try {
                    bundleUsageCounts.put(entry.getKey(), Integer.parseInt(entry.getValue().trim()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        softDeletedIslands.clear();
        boolean overrideSpacing = islandDefaults.get().overrideSpacingSafetyCheck();
        for (GameModeAddon gm : gameModes) {
            String metaKey = "spacing:" + gm.gameModeId();
            String savedRaw = data.systemMeta().get(metaKey);
            Integer expectedSpacing = null;
            if (savedRaw != null && !savedRaw.isBlank()) {
                try {
                    expectedSpacing = Integer.parseInt(savedRaw.trim());
                } catch (NumberFormatException ignored) {
                }
            }
            if (expectedSpacing == null) {
                for (IslandImpl isl : data.islands()) {
                    if (isl.gameModeId().equals(gm.gameModeId())) {
                        expectedSpacing = isl.geometry().spacing();
                        break;
                    }
                }
            }
            if (expectedSpacing != null && expectedSpacing != gm.islandSpacing() && !overrideSpacing) {
                throw new IllegalStateException("Grid spacing mismatch for gameMode '" + gm.gameModeId()
                        + "': persisted spacing is " + expectedSpacing + ", configured is " + gm.islandSpacing()
                        + ". Refusing startup to prevent island grid corruption. "
                        + "Set island-defaults.override-spacing-safety-check: true to override.");
            }
            if (expectedSpacing == null || expectedSpacing != gm.islandSpacing()) {
                storage.setSystemMeta(metaKey, String.valueOf(gm.islandSpacing()));
            }
        }

        for (IslandImpl island : data.islands()) {
            island.setMetaChangeHook(storage::queueMetaChange);
            spatialIndex.index(island);
        }
        for (IslandImpl softDeleted : data.softDeletedIslands()) {
            softDeleted.setMetaChangeHook(storage::queueMetaChange);
            softDeletedIslands.put(softDeleted.id(), softDeleted);
        }
        for (GameModeAddon gm : gameModes) {
            SpiralSlotAllocator alloc = allocatorFor(gm.gameModeId());
            long savedNext = data.gridNextIndices().getOrDefault(gm.gameModeId(), 0L);
            List<Long> recycled = data.recycledSlots().getOrDefault(gm.gameModeId(), List.of());
            List<Long> occupied = new ArrayList<>();
            for (IslandImpl isl : data.islands()) {
                if (isl.gameModeId().equals(gm.gameModeId())) {
                    occupied.add(GridMath.pack(isl.geometry().gridX(), isl.geometry().gridZ()));
                }
            }
            for (IslandImpl isl : data.softDeletedIslands()) {
                if (isl.gameModeId().equals(gm.gameModeId())) {
                    occupied.add(GridMath.pack(isl.geometry().gridX(), isl.geometry().gridZ()));
                }
            }
            alloc.initialize(savedNext, recycled, occupied, gm.islandSpacing());
        }
    }

    public Collection<Island> softDeletedSnapshot() {
        return List.copyOf(softDeletedIslands.values());
    }

    public SpiralSlotAllocator allocatorFor(String gameModeId) {
        return allocators.computeIfAbsent(gameModeId, k -> new SpiralSlotAllocator());
    }

    @Override
    public CompletableFuture<Island> createIsland(UUID ownerId, GameModeAddon gameMode, @Nullable String schematicName) {
        return createIsland(ownerId, gameMode, schematicName, false);
    }

    public CompletableFuture<Island> createIsland(
            UUID ownerId,
            GameModeAddon gameMode,
            @Nullable String schematicName,
            boolean adminBypass
    ) {
        if (spatialIndex.getIslandByMember(ownerId, gameMode.gameModeId()).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Player already belongs to an island."));
        }
        CoreConfig.IslandDefaultsSection defaults = islandDefaults.get();
        int maxIslands = defaults.maxIslandsPerGameMode();
        if (maxIslands > 0) {
            long currentCount = spatialIndex.allActiveIslands().stream()
                    .filter(i -> i.gameModeId().equals(gameMode.gameModeId()))
                    .count();
            if (currentCount >= maxIslands) {
                return CompletableFuture.failedFuture(new IllegalStateException("MAX_ISLANDS_REACHED"));
            }
        }

        IslandPreCreateEvent pre = new IslandPreCreateEvent(ownerId, gameMode, schematicName, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Island creation cancelled."));
        }

        String worldName = gameMode.primaryWorldSpec().worldName();
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Island world '" + worldName + "' is not loaded."));
        }

        final boolean usesBlueprints = gameMode.supportsBlueprints();
        BlueprintBundle bundle = usesBlueprints ? resolveBundle(gameMode, pre.schematicName()) : null;
        if (usesBlueprints && !adminBypass && pre.schematicName() != null && !pre.schematicName().isBlank()
                && bundle == null && !gameMode.blueprintBundles().isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("BLUEPRINT_NOT_FOUND:" + pre.schematicName().trim()));
        }
        Player onlineOwner = Bukkit.getServer() != null ? Bukkit.getPlayer(ownerId) : null;
        if (!adminBypass && bundle != null && bundle.requirePermission() && Bukkit.getServer() != null
                && (onlineOwner == null
                || (!onlineOwner.hasPermission("aethersky.admin.bypass")
                && !onlineOwner.hasPermission(bundle.effectivePermission(gameMode.gameModeId()))))) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "BLUEPRINT_NO_PERMISSION:" + bundle.effectivePermission(gameMode.gameModeId())));
        }
        String usageKey = bundle != null ? "bundle_uses:" + ownerId + ":" + gameMode.gameModeId() + ":" + bundle.id() : null;
        if (!adminBypass && bundle != null && bundle.maxUses() > 0 && usageKey != null) {
            int used = bundleUsageCounts.getOrDefault(usageKey, 0);
            if (used >= bundle.maxUses() && (onlineOwner == null || !onlineOwner.hasPermission("aethersky.admin.bypass"))) {
                return CompletableFuture.failedFuture(new IllegalStateException("BLUEPRINT_MAX_USES:" + bundle.maxUses()));
            }
        }

        CoreConfig.EconomySection ecoCfg = economyConfig.get();
        EconomyService eco = economySupplier.get();
        double totalCost = ecoCfg.createIslandCost() + (bundle != null ? bundle.cost() : 0.0);
        boolean charged = false;
        if (!adminBypass && ecoCfg.enabled() && eco.isAvailable() && totalCost > 0.0
                && (onlineOwner == null || !onlineOwner.hasPermission(ecoCfg.bypassPermission()))) {
            if (!eco.has(ownerId, totalCost) || !eco.withdraw(ownerId, totalCost)) {
                return CompletableFuture.failedFuture(new IllegalStateException("INSUFFICIENT_FUNDS:" + eco.format(totalCost)));
            }
            charged = true;
        }
        final double chargedAmount = charged ? totalCost : 0.0;

        Path schem = usesBlueprints ? resolveSchematic(gameMode, pre.schematicName(), bundle) : null;
        final RadiusBounds radiusPolicy = worldOps.resolveCreationRadius(gameMode, bundle);
        SpiralSlotAllocator allocator = allocatorFor(gameMode.gameModeId());
        AtomicBoolean permitAcquired = new AtomicBoolean(false);
        AtomicBoolean permitReleased = new AtomicBoolean(false);
        Runnable releasePermit = () -> {
            if (permitAcquired.get() && permitReleased.compareAndSet(false, true)) {
                creationLimiter.release();
            }
        };

        return CompletableFuture.supplyAsync(() -> {
            creationLimiter.acquireUninterruptibly();
            permitAcquired.set(true);
            SpiralSlotAllocator.ClaimedSlot slot = null;
            IslandImpl island = null;
            boolean indexed = false;
            String clusterLockKey = "slot:" + gameMode.gameModeId();
            boolean clusterLockHeld = false;
            try {
                if (syncBus.isDistributed()) {
                    boolean acquired = ClusterLockCoordinator.acquireWithRetry(syncBus, clusterLockKey, Duration.ofSeconds(15), 5, 150L).join();
                    if (!acquired) {
                        throw new IllegalStateException("CLUSTER_LOCK_BUSY:" + clusterLockKey);
                    }
                    clusterLockHeld = true;
                }
                slot = allocator.claimNext();
                int spacing = gameMode.islandSpacing();
                int centerX = GridMath.gridToCenterBlock(slot.gridX(), spacing);
                Integer bundleHeight = bundle != null ? bundle.heightFor(World.Environment.NORMAL) : null;
                int centerY = bundleHeight != null
                        ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, bundleHeight))
                        : (gameMode.defaultIslandY() != Integer.MIN_VALUE
                                ? gameMode.defaultIslandY()
                                : defaults.defaultCenterY());
                int centerZ = GridMath.gridToCenterBlock(slot.gridZ(), spacing);

                final IslandImpl createdIsland = new IslandImpl(
                        UUID.randomUUID(),
                        gameMode.gameModeId(),
                        Instant.now(),
                        IslandStatus.CREATING,
                        slot.spiralIndex(),
                        worldName,
                        slot.gridX(),
                        slot.gridZ(),
                        centerX,
                        centerY,
                        centerZ,
                        spacing,
                        radiusPolicy.initial(),
                        radiusPolicy.max(),
                        ownerId,
                        permissionRegistry
                );
                island = createdIsland;
                island.setMetaChangeHook(storage::queueMetaChange);
                if (bundle != null) {
                    island.meta().set(KEY_BUNDLE_ID, bundle.id());
                }
                island.geometry().putHome("default", IslandPoint.of(worldName, centerX + 0.5, centerY + 1.0, centerZ + 0.5));

                // Create default member & admin roles on each new island, linked to configured presets
                String memberRoleName = nonBlankOr(defaults.defaultMemberRoleName(), "member");
                String memberPresetKey = nonBlankOr(defaults.defaultMemberPreset(), "roles/member");
                UUID memberRoleId = UUID.randomUUID();
                UUID memberPresetId = templateService.findTemplate(memberPresetKey, null)
                        .map(t -> t.id())
                        .orElse(null);
                island.membership().putRole(new IslandRole(memberRoleId, memberRoleName, 10, memberPresetId));

                String adminRoleName = nonBlankOr(defaults.defaultAdminRoleName(), "co-owner");
                String adminPresetKey = nonBlankOr(defaults.defaultAdminPreset(), "roles/co-owner");
                UUID adminRoleId = UUID.randomUUID();
                UUID adminPresetId = templateService.findTemplate(adminPresetKey, null)
                        .map(t -> t.id())
                        .orElse(null);
                island.membership().putRole(new IslandRole(adminRoleId, adminRoleName, 100, adminPresetId));

                if (defaults.defaultGuestTemplate() != null && !defaults.defaultGuestTemplate().isBlank()) {
                    templateService.findTemplate(defaults.defaultGuestTemplate(), null)
                            .ifPresent(t -> createdIsland.setGuestLinkedTemplateId(t.id()));
                }
                if (defaults.defaultSettingTemplate() != null && !defaults.defaultSettingTemplate().isBlank()) {
                    templateService.findTemplate(defaults.defaultSettingTemplate(), null)
                            .ifPresent(t -> createdIsland.setSettingLinkedTemplateId(t.id()));
                }
                if (defaults.defaultSettings() != null && !defaults.defaultSettings().isEmpty()) {
                    TriStateBitSet bits = island.settingOverrideBits();
                    for (Map.Entry<String, Boolean> entry : defaults.defaultSettings().entrySet()) {
                        if (entry.getValue() == null) {
                            continue;
                        }
                        var settingOpt = permissionRegistry.getSetting(entry.getKey());
                        if (settingOpt.isPresent()) {
                            int settingId = permissionRegistry.settingId(settingOpt.get());
                            bits = bits.with(settingId, TriState.fromBoolean(entry.getValue()));
                        }
                    }
                    island.setSettingOverrideBits(bits);
                }

                templateService.rebuildReverseLinks(island);
                island.recompilePermissions(templateService::getInternal);

                storage.insertIsland(island, allocator.currentNextIndex(), slot.recycled()).join();
                if (clusterLockHeld) { clusterLockHeld = false; syncBus.releaseLock(clusterLockKey); }
                spatialIndex.index(island);
                indexed = true;

                return new Object[]{island, slot};
            } catch (Throwable ex) {
                if (clusterLockHeld) { clusterLockHeld = false; syncBus.releaseLock(clusterLockKey); }
                releasePermit.run();
                if (indexed && island != null) {
                    spatialIndex.unindex(island);
                }
                if (slot != null) {
                    allocator.releaseSlot(slot.spiralIndex(), slot.gridX(), slot.gridZ());
                }
                if (chargedAmount > 0.0) {
                    eco.deposit(ownerId, chargedAmount);
                }
                if (plugin != null && plugin.getComponentLogger() != null) {
                    plugin.getComponentLogger().error("Island creation failed during allocation/persistence for owner {}", ownerId, ex);
                }
                throw ex instanceof RuntimeException re ? re : new RuntimeException("Island creation failed", ex);
            }
        }, executors.io()).thenCompose(pair -> {
            IslandImpl island = (IslandImpl) pair[0];
            SpiralSlotAllocator.ClaimedSlot slot = (SpiralSlotAllocator.ClaimedSlot) pair[1];
            if (!usesBlueprints || schem == null) {
                releasePermit.run();
                markPastedChunksDirty(island, worldName, null);
                island.identity().setStatus(IslandStatus.ACTIVE);
                storage.updateIslandStatus(island.id(), IslandStatus.ACTIVE);
                storage.queueDirtyChunksWrite(island);
                if (Bukkit.getServer() != null) {
                    PaperRuntime.callEventAsync(plugin, () -> new IslandPostCreateEvent(island, true));
                if (profiler != null) { profiler.recordIslandCreate(); }
                recordAudit(island.id(), AuditAction.CREATE, ownerId, null, "gamemode=" + gameMode.gameModeId());
                    Player creator = Bukkit.getPlayer(ownerId);
                    if (creator != null) {
                        scheduler.runForEntity(creator, () -> {
                            gameMode.onIslandCreated(island, creator);
                            CoreConfig.FeedbackSection fb = feedback();
                            fb.islandCreateSound().play(creator);
                            fb.islandCreateParticle().spawn(creator, creator.getLocation());
                        }, null);
                    } else {
                        gameMode.onIslandCreated(island, null);
                    }
                }
                syncBus.publishIslandUpdate(island.id());
                return CompletableFuture.completedFuture((Island) island);
            }
            CompletableFuture<PasteResult> pasteFuture;
            try {
                SchematicPasteOptions pasteOpts = buildPasteOptions(island, bundle, ownerId, world);
                pasteFuture = pasteSchematic(schem, world, island.geometry().centerX(), island.geometry().centerY(),
                        island.geometry().centerZ(), pasteOpts);
            } catch (Throwable syncErr) {
                pasteFuture = CompletableFuture.failedFuture(syncErr);
            }
            return pasteFuture.handle((res, err) -> {
                releasePermit.run();
                if (err != null) {
                    if (chargedAmount > 0.0) {
                        eco.deposit(ownerId, chargedAmount);
                    }
                    spatialIndex.unindex(island);
                    allocator.releaseSlot(slot.spiralIndex(), slot.gridX(), slot.gridZ());
                    storage.deleteIslandCompletely(island, slot.recycled());
                    throw new RuntimeException("Schematic paste failed for island " + island.id(), err);
                }
                markPastedChunksDirty(island, worldName, res);
                applyBundlePostPaste(island, world, ownerId, bundle, res);
                if (usageKey != null && bundle != null && bundle.maxUses() > 0) {
                    int nextUse = bundleUsageCounts.merge(usageKey, 1, Integer::sum);
                    storage.setSystemMeta(usageKey, String.valueOf(nextUse));
                }
                island.identity().setStatus(IslandStatus.ACTIVE);
                storage.updateIslandStatus(island.id(), IslandStatus.ACTIVE);
                storage.queueDirtyChunksWrite(island);

                if (!defaults.lazyPasteExtraDimensions()) {
                    ensureDimensionPasted(island, World.Environment.NETHER);
                    ensureDimensionPasted(island, World.Environment.THE_END);
                }

                if (Bukkit.getServer() != null) {
                    IslandPoint pasteOrigin = IslandPoint.of(worldName, island.geometry().centerX(),
                            island.geometry().centerY(), island.geometry().centerZ());
                    PaperRuntime.callEventAsync(plugin, () -> new IslandSchematicPasteEvent(
                            island, schem, bundle != null ? bundle.id() : null,
                            World.Environment.NORMAL, pasteOrigin, res, true));
                    PaperRuntime.callEventAsync(plugin, () -> new IslandPostCreateEvent(island, true));
                if (profiler != null) { profiler.recordIslandCreate(); }
                recordAudit(island.id(), AuditAction.CREATE, ownerId, null, "gamemode=" + gameMode.gameModeId());
                    Player creator = Bukkit.getPlayer(ownerId);
                    if (creator != null) {
                        scheduler.runForEntity(creator, () -> {
                            gameMode.onIslandCreated(island, creator);
                            CoreConfig.FeedbackSection fb = feedback();
                            fb.islandCreateSound().play(creator);
                            fb.islandCreateParticle().spawn(creator, creator.getLocation());
                        }, null);
                    } else {
                        gameMode.onIslandCreated(island, null);
                    }
                }
                syncBus.publishIslandUpdate(island.id());
                return (Island) island;
            });
        }).whenComplete((v, err) -> releasePermit.run());
    }

    @Override public CompletableFuture<Void> resetIsland(Island island, @Nullable Player actor, @Nullable String schematicName) { return lifecycleOps.resetIsland(island, actor, schematicName); }
    @Override public CompletableFuture<Void> deleteIsland(Island island) { return lifecycleOps.deleteIsland(island); }
    @Override public CompletableFuture<Void> hardDeleteIsland(Island island) { return lifecycleOps.hardDeleteIsland(island); }
    @Override public CompletableFuture<Boolean> undeleteIsland(UUID islandId) { return lifecycleOps.undeleteIsland(islandId); }
    @Override public CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold) { return lifecycleOps.purgeInactiveIslands(inactivityThreshold); }

    @Override public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point) { return worldOps.setHome(island, name, point, null); }
    @Override public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId) { return worldOps.setHome(island, name, point, actorId); }
    @Override public CompletableFuture<Boolean> deleteHome(Island island, String name) { return worldOps.deleteHome(island, name); }
    @Override public CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName) { return worldOps.renameHome(island, oldName, newName); }
    @Override public CompletableFuture<Void> resetHomesToDefault(Island island) { return worldOps.resetHomesToDefault(island); }
    @Override public CompletableFuture<Integer> evacuateVisitors(Island island) { return worldOps.evacuateVisitors(island); }
    @Override public CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment) { return worldOps.ensureDimensionPasted(island, environment); }
    @Override public CompletableFuture<Void> setBiome(Island island, Biome biome) { return worldOps.setBiome(island, biome); }
    @Override public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment) { return worldOps.setBiome(island, biome, environment, null); }
    @Override public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment, @Nullable UUID actorId) { return worldOps.setBiome(island, biome, environment, actorId); }
    @Override public CompletableFuture<Void> setName(Island island, @Nullable String name) { return worldOps.setName(island, name); }
    @Override public CompletableFuture<Void> setDescription(Island island, @Nullable String description) { return worldOps.setDescription(island, description); }
    @Override public CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic) { return worldOps.setWarp(island, name, location, isPublic, null); }
    @Override public CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic, @Nullable UUID actorId) { return worldOps.setWarp(island, name, location, isPublic, actorId); }
    @Override public CompletableFuture<Boolean> deleteWarp(Island island, String name) { return worldOps.deleteWarp(island, name); }
    @Override public Collection<IslandWarp> getWarps(Island island) { return worldOps.getWarps(island); }
    @Override public Collection<IslandWarp> allPublicWarps() { return worldOps.allPublicWarps(); }
    @Override public CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId) { return worldOps.expelPlayer(island, targetId); }
    @Override public void touchActivity(Island island) { worldOps.touchActivity(island); }
    public CompletableFuture<Boolean> reloadIslandFromStorage(UUID islandId) { return worldOps.reloadIslandFromStorage(islandId); }
    CompletableFuture<Void> clearAllIslandWorlds(IslandImpl impl, WorldEditEngine engine) { return worldOps.clearAllIslandWorlds(impl, engine); }
    @Override public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius) { return worldOps.setProtectionRadius(island, newRadius, null); }
    @Override public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId) { return worldOps.setProtectionRadius(island, newRadius, actorId); }
    @Override public RadiusBounds radiusBounds(Island island) { return worldOps.radiusBounds(island); }
    @Override public double radiusChangeCost(Island island, int newRadius) { return worldOps.radiusChangeCost(island, newRadius); }
    @Override public CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius) { return worldOps.setMaxRadius(island, newMaxRadius); }
    void refundEconomy(UUID payerId, double amount) { worldOps.refundEconomy(payerId, amount); }

    @Override public CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId) { return memberOps.addMember(island, playerId, roleId); }
    @Override public CompletableFuture<Void> removeMember(Island island, UUID playerId) { return memberOps.removeMember(island, playerId); }
    @Override public CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked) { return memberOps.removeMember(island, playerId, kicked); }
    @Override public CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId) { return memberOps.transferOwner(island, newOwnerId); }
    @Override public CompletableFuture<Void> banPlayer(Island island, UUID targetId) { return memberOps.banPlayer(island, targetId); }
    @Override public CompletableFuture<Void> unbanPlayer(Island island, UUID targetId) { return memberOps.unbanPlayer(island, targetId); }
    @Override public CompletableFuture<IslandRole> createRole(Island island, String name, int priority) { return memberOps.createRole(island, name, priority); }
    @Override public CompletableFuture<Void> deleteRole(Island island, UUID roleId) { return memberOps.deleteRole(island, roleId); }
    @Override public CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId) { return memberOps.assignRole(island, memberId, roleId); }
    @Override public CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState state) { return memberOps.setRolePermission(island, roleId, permission, state); }
    @Override public CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState state) { return memberOps.setMemberOverride(island, memberId, permission, state); }
    @Override public CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState state) { return memberOps.setGuestPermission(island, permission, state); }
    @Override public CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value) { return memberOps.setSetting(island, setting, value); }
    @Override public IslandCoopPolicy getEffectiveCoopPolicy(Island island) { return memberOps.getEffectiveCoopPolicy(island); }
    @Override public CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch) { return memberOps.updateCoopPolicy(island, patch); }
    @Override public CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options) { return memberOps.addCoop(island, targetId, grantedBy, options); }
    @Override public CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options) { return memberOps.updateCoop(island, targetId, options); }
    @Override public CompletableFuture<Boolean> removeCoop(Island island, UUID targetId) { return memberOps.removeCoop(island, targetId); }
    public int sweepExpiredCoops() { return memberOps.sweepExpiredCoops(); }
    public int handlePlayerQuitForCoops(UUID playerId) { return memberOps.handlePlayerQuitForCoops(playerId); }
    void evacuateOnlinePlayersInside(IslandImpl island) { memberOps.evacuateOnlinePlayersInside(island); }
    void evacuateOrQueuePlayer(IslandImpl island, UUID targetId) { memberOps.evacuateOrQueuePlayer(island, targetId); }
    void evacuatePlayer(Player player) { memberOps.evacuatePlayer(player); }
    boolean isInsideIsland(Player player, IslandImpl island) { return memberOps.isInsideIsland(player, island); }
    void applyClearPolicyToTeam(IslandImpl island, CoreConfig.ClearPolicy policy) { memberOps.applyClearPolicyToTeam(island, policy); }
    void applyClearPolicy(UUID playerId, CoreConfig.ClearPolicy policy) { memberOps.applyClearPolicy(playerId, policy); }
    public static void applyClearToOnlinePlayer(Player online, CoreConfig.ClearPolicy policy) { IslandMemberAndCoopOps.applyClearToOnlinePlayer(online, policy); }

    CompletableFuture<PasteResult> pasteSchematic(
            Path schem,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    ) {
        BlueprintServiceImpl bp = this.blueprintService;
        if (bp != null) {
            return bp.pasteUsingParsersOrEngine(schem, world, originX, originY, originZ, options);
        }
        return worldEditSupplier.get().paste(schem, world, originX, originY, originZ, options);
    }

    SchematicPasteOptions buildPasteOptions(
            IslandImpl island,
            @Nullable BlueprintBundle bundle,
            UUID actorId,
            @Nullable World world
    ) {
        CoreConfig.BlueprintSection cfg = blueprintConfig.get();
        SchematicPasteOptions base = bundle != null && bundle.pasteOptions() != null
                ? bundle.pasteOptions()
                : new SchematicPasteOptions(
                        cfg.defaultIgnoreAir(),
                        cfg.defaultCopyEntities(),
                        cfg.defaultCopyBiomes(),
                        cfg.defaultRotationDegrees(),
                        null,
                        Map.of()
                );
        String ownerName = memberOps.resolveName(island.owner());
        String actorName = memberOps.resolveName(actorId);
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("<owner>", ownerName);
        placeholders.put("[owner]", ownerName);
        placeholders.put("<player>", actorName);
        placeholders.put("[player]", actorName);
        placeholders.put("<island_id>", island.id().toString());
        if (bundle != null) {
            placeholders.put("<bundle>", bundle.id());
        }
        base = base.withSignPlaceholders(placeholders);
        if (cfg.clipToIslandBounds()) {
            int r = island.geometry().protectionRadius();
            int minY = world != null ? world.getMinHeight() : Integer.MIN_VALUE;
            int maxY = world != null ? world.getMaxHeight() - 1 : Integer.MAX_VALUE;
            return base.withBounds(new SchematicPasteOptions.ClipBounds(
                    island.geometry().centerX() - r,
                    island.geometry().centerX() + r,
                    minY,
                    maxY,
                    island.geometry().centerZ() - r,
                    island.geometry().centerZ() + r
            ));
        }
        return base;
    }

    void markPastedChunksDirty(IslandImpl island, String worldName, @Nullable PasteResult res) {
        island.dirtyChunks().markDirty(worldName, island.geometry().centerX() >> 4, island.geometry().centerZ() >> 4);
        if (res != null && !res.affectedChunks().isEmpty()) {
            for (long packed : res.affectedChunks()) {
                island.dirtyChunks().markDirty(worldName, (int) (packed >> 32), (int) packed);
            }
        }
    }

    @SuppressWarnings("UnstableApiUsage")
    void applyBundlePostPaste(
            IslandImpl island,
            World world,
            UUID actorId,
            @Nullable BlueprintBundle bundle,
            PasteResult res
    ) {
        if (bundle == null) {
            return;
        }
        Integer bundleHeight = bundle.heightFor(World.Environment.NORMAL);
        int baseY = bundleHeight != null
                ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, bundleHeight))
                : island.geometry().centerY();
        double offX = bundle.spawnOffsetX();
        double offY = bundle.spawnOffsetY();
        double offZ = bundle.spawnOffsetZ();
        if (bundle.detectBedrockAnchor() && res.anchorOffset() != null && offX == 0.0 && offZ == 0.0) {
            offX = res.anchorOffset()[0] + 0.5;
            offY = res.anchorOffset()[1] + 1.0;
            offZ = res.anchorOffset()[2] + 0.5;
        } else {
            offX = offX == 0.0 ? 0.5 : offX;
            offZ = offZ == 0.0 ? 0.5 : offZ;
        }
        IslandPoint customHome = new IslandPoint(
                world.getName(),
                island.geometry().centerX() + offX,
                baseY + offY,
                island.geometry().centerZ() + offZ,
                bundle.spawnYaw(),
                bundle.spawnPitch()
        );
        island.geometry().putHome("default", customHome);
        storage.updateHomes(island.id(), island.geometry().homes());

        if (bundle.defaultBiome() != null && !bundle.defaultBiome().isBlank() && Bukkit.getServer() != null) {
            NamespacedKey key = NamespacedKey.fromString(bundle.defaultBiome().trim().toLowerCase(java.util.Locale.ROOT));
            if (key != null) {
                Biome b = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
                if (b != null) {
                    setBiome(island, b);
                }
            }
        }

        if (!bundle.postPasteCommands().isEmpty() && Bukkit.getServer() != null) {
            String actorName = memberOps.resolveName(actorId);
            String ownerName = memberOps.resolveName(island.owner());
            for (String rawCmd : bundle.postPasteCommands()) {
                if (rawCmd == null || rawCmd.isBlank()) {
                    continue;
                }
                String cmd = rawCmd.trim()
                        .replace("<player>", actorName)
                        .replace("[player]", actorName)
                        .replace("<owner>", ownerName)
                        .replace("[owner]", ownerName)
                        .replace("<uuid>", actorId.toString())
                        .replace("<bundle>", bundle.id())
                        .replace("<island_id>", island.id().toString())
                        .replace("<world>", world.getName())
                        .replace("<x>", String.valueOf(island.geometry().centerX()))
                        .replace("<y>", String.valueOf(baseY))
                        .replace("<z>", String.valueOf(island.geometry().centerZ()));
                boolean asPlayer = false;
                if (cmd.startsWith("[SUDO]")) {
                    cmd = cmd.substring(6).trim();
                    asPlayer = true;
                } else if (cmd.startsWith("[PLAYER]")) {
                    cmd = cmd.substring(8).trim();
                    asPlayer = true;
                }
                if (cmd.startsWith("/")) {
                    cmd = cmd.substring(1);
                }
                final String finalCmd = cmd;
                if (asPlayer) {
                    Player p = Bukkit.getPlayer(actorId);
                    if (p != null) {
                        scheduler.runForEntity(p, () -> Bukkit.dispatchCommand(p, finalCmd), null);
                    }
                } else {
                    scheduler.runGlobal(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCmd));
                }
            }
        }
    }

    @Nullable BlueprintBundle resolveBundle(GameModeAddon gm, @Nullable String name) {
        BlueprintServiceImpl bp = this.blueprintService;
        if (bp != null) {
            Optional<BlueprintBundle> found = bp.getBundle(gm.gameModeId(), name);
            if (found.isPresent()) {
                return found.get();
            }
        }
        return gm.blueprintBundle(name).orElse(null);
    }

    static String nonBlankOr(@Nullable String candidate, String fallback) {
        return candidate != null && !candidate.isBlank() ? candidate : fallback;
    }

    Path resolveSchematic(GameModeAddon gm, @Nullable String name, @Nullable BlueprintBundle bundle) {
        Path base = gm.schematicsDirectory().toAbsolutePath().normalize();
        if (bundle != null) {
            String rel = bundle.schematicFor(World.Environment.NORMAL);
            if (rel != null && !rel.isBlank()) {
                Path candidate = base.resolve(rel.trim()).normalize();
                if (candidate.startsWith(base) && !candidate.equals(base) && Files.isRegularFile(candidate)) {
                    return candidate;
                }
                if (blueprintService != null) {
                    Optional<Path> fallback = blueprintService.resolveSchematicFile(gm.gameModeId(), rel);
                    if (fallback.isPresent()) {
                        return fallback.get();
                    }
                }
            }
        }
        if (name != null && !name.isBlank() && gm.blueprintBundles().isEmpty()) {
            Path p = gm.availableSchematics().get(name);
            if (p != null) {
                return p;
            }
            if (blueprintService != null) {
                Optional<Path> resolved = blueprintService.resolveSchematicFile(gm.gameModeId(), name);
                if (resolved.isPresent()) {
                    return resolved.get();
                }
            }
        }
        return gm.defaultSchematic();
    }

    static IslandImpl requireImpl(Island island) {
        if (island instanceof IslandImpl impl) {
            return impl;
        }
        throw new IllegalArgumentException("Unsupported Island implementation: " + island.getClass().getName());
    }

}
