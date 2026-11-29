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
import com.aether.sky.core.PaperRuntime;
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

    private static final int DEFAULT_CENTER_Y = 100;
    public static final IslandMetaKey<Boolean> KEY_PURGE_PROTECTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "purge_protected"));
    public static final IslandMetaKey<String> KEY_BUNDLE_ID =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "blueprint_bundle"));
    private static final IslandMetaKey<Boolean> KEY_NETHER_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "nether_pasted"));
    private static final IslandMetaKey<Boolean> KEY_END_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "end_pasted"));
    private static final long ACTIVITY_PERSIST_THROTTLE_MS = 60_000L;

    private final Plugin plugin;
    private final SpatialIslandIndex spatialIndex;
    private final PermissionRegistryImpl permissionRegistry;
    private final PermissionTemplateServiceImpl templateService;
    private final HikariStorageEngine storage;
    private final AetherExecutors executors;
    private final Supplier<WorldEditEngine> worldEditSupplier;
    private final Function<String, GameModeAddon> gameModeLookup;
    private final Semaphore creationLimiter;
    private volatile ClusterSyncBus syncBus;
    private final Supplier<CoreConfig.IslandDefaultsSection> islandDefaults;
    private final Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig;
    private final Supplier<CoreConfig.CoopSection> coopConfig;
    private final @Nullable MessageBundle messages;
    private final @Nullable WorldManager worldManager;
    private final @Nullable TeleportService teleportService;
    private volatile @Nullable PlayerDataService playerDataService;
    private volatile @Nullable BlueprintServiceImpl blueprintService;
    private volatile Supplier<CoreConfig.MaintenanceSection> maintenanceConfig =
            () -> new CoreConfig.MaintenanceSection(true, 30, 0, false, false, 5, 90, 60, true);
    private volatile Supplier<CoreConfig.BlueprintSection> blueprintConfig =
            () -> CoreConfig.BlueprintSection.DEFAULTS;
    private volatile Supplier<CoreConfig.EconomySection> economyConfig =
            () -> CoreConfig.EconomySection.DEFAULTS;
    private volatile Supplier<EconomyService> economySupplier = () -> EconomyService.NOOP;
    private volatile AuditLogService auditLogService = AuditLogService.NOOP;
    private volatile QuotaResolver quotaResolver = QuotaResolver.NOOP;
    private volatile IslandSnapshotService snapshotService = IslandSnapshotService.NOOP;
    private volatile @Nullable CoreProfiler profiler;

    private final Map<String, SpiralSlotAllocator> allocators = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Void>> dimensionPasteInFlight = new ConcurrentHashMap<>();
    private final Set<UUID> resetInFlight = ConcurrentHashMap.newKeySet();
    private final Map<UUID, IslandImpl> softDeletedIslands = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActivityWriteMs = new ConcurrentHashMap<>();
    private final Map<String, Integer> bundleUsageCounts = new ConcurrentHashMap<>();
    private volatile Predicate<UUID> onlineChecker = id -> Bukkit.getServer() != null && Bukkit.getPlayer(id) != null;
    private volatile @Nullable java.util.function.Consumer<Island> radiusChangedHook;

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
        return new CoreConfig.IslandDefaultsSection(
                DEFAULT_CENTER_Y, 0, false,
                "member", "roles/member",
                "co_owner", "roles/co_owner",
                "roles/guest", "settings/default", Map.of()
        );
    }

    private static CoreConfig.PlayerLifecycleSection defaultLifecycleSection() {
        var none = new CoreConfig.ClearPolicy(false, false, false);
        return new CoreConfig.PlayerLifecycleSection(none, none, none, none, false, true, 8);
    }

    private static CoreConfig.CoopSection defaultCoopSection() {
        return new CoreConfig.CoopSection("roles/coop", 60, 1440, true, false, false, 10, true);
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
                : () -> new CoreConfig.MaintenanceSection(true, 30, 0, false, false, 5, 90, 60, true);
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

    private void recordAudit(UUID islandId, AuditAction action, @Nullable UUID actorId, @Nullable UUID targetId, String detail) {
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
        final RadiusBounds radiusPolicy = resolveCreationRadius(gameMode, bundle);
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
                    boolean acquired = false;
                    for (int attempt = 0; attempt < 5; attempt++) {
                        if (Boolean.TRUE.equals(syncBus.tryAcquireLock(clusterLockKey, Duration.ofSeconds(15)).join())) {
                            acquired = true;
                            break;
                        }
                        try {
                            Thread.sleep(150L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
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

                String adminRoleName = nonBlankOr(defaults.defaultAdminRoleName(), "co_owner");
                String adminPresetKey = nonBlankOr(defaults.defaultAdminPreset(), "roles/co_owner");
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
                        creator.getScheduler().run(plugin, t -> gameMode.onIslandCreated(island, creator), null);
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
                        creator.getScheduler().run(plugin, t -> gameMode.onIslandCreated(island, creator), null);
                    } else {
                        gameMode.onIslandCreated(island, null);
                    }
                }
                syncBus.publishIslandUpdate(island.id());
                return (Island) island;
            });
        }).whenComplete((v, err) -> releasePermit.run());
    }

    @Override
    public CompletableFuture<Void> resetIsland(Island island, @Nullable Player actor, @Nullable String schematicName) {
        IslandImpl impl = requireImpl(island);
        if (!resetInFlight.add(impl.id())) {
            return CompletableFuture.failedFuture(new IllegalStateException("RESET_IN_PROGRESS"));
        }
        try {
            return doResetIsland(impl, actor, schematicName)
                    .whenComplete((v, err) -> resetInFlight.remove(impl.id()));
        } catch (Throwable ex) {
            resetInFlight.remove(impl.id());
            return CompletableFuture.failedFuture(ex);
        }
    }

    private CompletableFuture<Void> doResetIsland(IslandImpl impl, @Nullable Player actor, @Nullable String schematicName) {
        GameModeAddon gm = gameModeLookup.apply(impl.gameModeId());
        if (gm == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("GameMode not loaded: " + impl.gameModeId()));
        }
        int maxResets = lifecycleConfig.get().maxResets();
        if (actor != null && maxResets > 0 && !actor.hasPermission("aethersky.admin.bypass") && playerDataService != null) {
            int used = playerDataService.getOrDefault(actor.getUniqueId()).resetCount();
            if (used >= maxResets) {
                return CompletableFuture.failedFuture(new IllegalStateException("MAX_RESETS_EXCEEDED:" + maxResets));
            }
        }
        IslandPreResetEvent pre = new IslandPreResetEvent(impl, actor, schematicName, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        if (maintenanceConfig.get().autoSnapshotBeforeReset()) {
            try {
                snapshotService.createSnapshot(impl, "auto-reset-" + System.currentTimeMillis(), actor != null ? actor.getUniqueId() : impl.owner());
            } catch (Throwable ignored) {
            }
        }
        World world = Bukkit.getWorld(impl.geometry().primaryWorld());
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("World not loaded: " + impl.geometry().primaryWorld()));
        }

        final boolean usesBlueprints = gm.supportsBlueprints();
        String previousBundleId = impl.meta().get(KEY_BUNDLE_ID).orElse(null);
        String effectiveKey = (pre.schematicName() != null && !pre.schematicName().isBlank())
                ? pre.schematicName()
                : previousBundleId;
        BlueprintBundle bundle = usesBlueprints ? resolveBundle(gm, effectiveKey) : null;
        if (usesBlueprints && pre.schematicName() != null && !pre.schematicName().isBlank()
                && bundle == null && !gm.blueprintBundles().isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("BLUEPRINT_NOT_FOUND:" + pre.schematicName().trim()));
        }
        boolean switchedBundle = bundle != null && pre.schematicName() != null && !pre.schematicName().isBlank()
                && !bundle.id().equals(previousBundleId);

        if (bundle != null && bundle.requirePermission() && actor != null
                && !actor.hasPermission("aethersky.admin.bypass")
                && !actor.hasPermission(bundle.effectivePermission(gm.gameModeId()))) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "BLUEPRINT_NO_PERMISSION:" + bundle.effectivePermission(gm.gameModeId())));
        }
        String usageKey = (actor != null && bundle != null)
                ? "bundle_uses:" + actor.getUniqueId() + ":" + gm.gameModeId() + ":" + bundle.id()
                : null;
        if (switchedBundle && bundle.maxUses() > 0 && usageKey != null) {
            int used = bundleUsageCounts.getOrDefault(usageKey, 0);
            if (used >= bundle.maxUses() && !actor.hasPermission("aethersky.admin.bypass")) {
                return CompletableFuture.failedFuture(new IllegalStateException("BLUEPRINT_MAX_USES:" + bundle.maxUses()));
            }
        }

        WorldEditEngine engine = worldEditSupplier.get();

        if (!usesBlueprints) {
            double chargedAmount = chargeResetCost(actor, economyConfig.get().resetIslandCost());
            evacuateOnlinePlayersInside(impl);
            return clearAllIslandWorlds(impl, engine)
                    .handle((v, err) -> {
                        if (err != null) {
                            if (chargedAmount > 0.0 && actor != null) {
                                economySupplier.get().deposit(actor.getUniqueId(), chargedAmount);
                            }
                            throw new RuntimeException("Reset clear failed for island " + impl.id(), err);
                        }
                        return v;
                    })
                    .thenCompose(v -> {
                        applyClearPolicyToTeam(impl, lifecycleConfig.get().onReset());
                        impl.meta().remove(KEY_NETHER_PASTED);
                        impl.meta().remove(KEY_END_PASTED);
                        impl.membership().clearCoops();
                        impl.clearWarps();
                        templateService.rebuildReverseLinks(impl);
                        impl.recompilePermissions(templateService::getInternal);
                        impl.dirtyChunks().clearAll();
                        markPastedChunksDirty(impl, world.getName(), null);
                        storage.queueDirtyChunksWrite(impl);
                        if (actor != null && playerDataService != null) {
                            playerDataService.incrementResetCount(actor.getUniqueId());
                        }
                        touchActivity(impl);
                        return resetHomesToDefault(impl);
                    })
                    .thenAccept(ignored -> {
                        syncBus.publishIslandUpdate(impl.id());
                        if (Bukkit.getServer() != null) {
                            PaperRuntime.callEventAsync(plugin, () -> new IslandPostResetEvent(impl, true));
                recordAudit(impl.id(), AuditAction.RESET, actor != null ? actor.getUniqueId() : impl.owner(), null, schematicName != null ? schematicName : "default");
                            if (actor != null) {
                                actor.getScheduler().run(plugin, t -> gm.onIslandReset(impl, actor), null);
                            } else {
                                gm.onIslandReset(impl, null);
                            }
                        }
                    });
        }

        Path schem = resolveSchematic(gm, effectiveKey, bundle);
        if (schem == null || !Files.isRegularFile(schem) || !Files.isReadable(schem)) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "SCHEMATIC_NOT_FOUND:" + (effectiveKey != null ? effectiveKey : "default")));
        }

        UUID actorId = actor != null ? actor.getUniqueId() : impl.owner();
        SchematicPasteOptions pasteOpts = buildPasteOptions(impl, bundle, actorId, world);
        Integer bundleHeight = bundle != null ? bundle.heightFor(World.Environment.NORMAL) : null;
        int pasteY = bundleHeight != null
                ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, bundleHeight))
                : impl.geometry().centerY();

        boolean useCustomParser = blueprintService != null && blueprintService.hasCustomParser(schem);
        CompletableFuture<?> preflight = useCustomParser
                ? CompletableFuture.completedFuture(null)
                : engine.analyzeBlockCounts(schem);

        double totalResetCost = economyConfig.get().resetIslandCost() + (switchedBundle ? bundle.cost() : 0.0);

        return preflight.thenCompose(ignoredPreflight -> {
            final double chargedAmount = chargeResetCost(actor, totalResetCost);
            evacuateOnlinePlayersInside(impl);
            return clearAllIslandWorlds(impl, engine)
                    .handle((v, clearErr) -> {
                        if (clearErr != null) {
                            if (chargedAmount > 0.0 && actor != null) {
                                economySupplier.get().deposit(actor.getUniqueId(), chargedAmount);
                            }
                            throw new RuntimeException("Reset clear failed for island " + impl.id(), clearErr);
                        }
                        return v;
                    })
                    .thenCompose(v -> {
                        CompletableFuture<PasteResult> pasteFuture;
                        try {
                            pasteFuture = pasteSchematic(
                                    schem, world,
                                    impl.geometry().centerX(), pasteY, impl.geometry().centerZ(),
                                    pasteOpts);
                        } catch (Throwable syncErr) {
                            pasteFuture = CompletableFuture.failedFuture(syncErr);
                        }
                        return pasteFuture.<CompletableFuture<PasteResult>>handle((res, pasteErr) -> {
                            if (pasteErr == null) {
                                return CompletableFuture.completedFuture(res);
                            }
                            if (chargedAmount > 0.0 && actor != null) {
                                economySupplier.get().deposit(actor.getUniqueId(), chargedAmount);
                            }
                            BlueprintBundle prevBundle = previousBundleId != null ? resolveBundle(gm, previousBundleId) : null;
                            Path fallbackSchem = previousBundleId != null
                                    ? resolveSchematic(gm, previousBundleId, prevBundle)
                                    : gm.defaultSchematic();
                            if (fallbackSchem != null && !fallbackSchem.equals(schem)
                                    && Files.isRegularFile(fallbackSchem) && Files.isReadable(fallbackSchem)) {
                                Integer prevHeight = prevBundle != null ? prevBundle.heightFor(World.Environment.NORMAL) : null;
                                int fallbackY = prevHeight != null
                                        ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, prevHeight))
                                        : impl.geometry().centerY();
                                SchematicPasteOptions fallbackOpts = buildPasteOptions(impl, prevBundle, actorId, world);
                                return pasteSchematic(
                                        fallbackSchem, world,
                                        impl.geometry().centerX(), fallbackY, impl.geometry().centerZ(),
                                        fallbackOpts
                                ).<PasteResult>handle((fbRes, fbErr) -> {
                                    if (fbErr == null && fbRes != null) {
                                        markPastedChunksDirty(impl, world.getName(), fbRes);
                                        storage.queueDirtyChunksWrite(impl);
                                        if (plugin != null && plugin.getComponentLogger() != null) {
                                            plugin.getComponentLogger().warn("Reset paste failed for island {}; restored fallback schematic {}",
                                                    impl.id(), fallbackSchem.getFileName(), pasteErr);
                                        }
                                        throw new RuntimeException("Reset failed (restored previous island schematic) for island " + impl.id(), pasteErr);
                                    }
                                    if (plugin != null && plugin.getComponentLogger() != null) {
                                        plugin.getComponentLogger().error("Reset paste AND fallback restore failed for island {}", impl.id(), fbErr != null ? fbErr : pasteErr);
                                    }
                                    throw new RuntimeException("Reset failed for island " + impl.id(), pasteErr);
                                });
                            }
                            if (plugin != null && plugin.getComponentLogger() != null) {
                                plugin.getComponentLogger().error("Reset paste failed for island {}", impl.id(), pasteErr);
                            }
                            return CompletableFuture.<PasteResult>failedFuture(
                                    new RuntimeException("Reset failed for island " + impl.id(), pasteErr));
                        }).thenCompose(Function.identity());
                    })
                    .thenCompose(res -> {
                        applyClearPolicyToTeam(impl, lifecycleConfig.get().onReset());
                        impl.meta().remove(KEY_NETHER_PASTED);
                        impl.meta().remove(KEY_END_PASTED);
                        if (bundle != null) {
                            impl.meta().set(KEY_BUNDLE_ID, bundle.id());
                            if (switchedBundle && bundle.maxUses() > 0 && usageKey != null) {
                                int nextUse = bundleUsageCounts.merge(usageKey, 1, Integer::sum);
                                storage.setSystemMeta(usageKey, String.valueOf(nextUse));
                            }
                        }
                        impl.membership().clearCoops();
                        impl.clearWarps();
                        templateService.rebuildReverseLinks(impl);
                        impl.recompilePermissions(templateService::getInternal);
                        impl.dirtyChunks().clearAll();
                        markPastedChunksDirty(impl, world.getName(), res);
                        storage.queueDirtyChunksWrite(impl);
                        if (actor != null && playerDataService != null) {
                            playerDataService.incrementResetCount(actor.getUniqueId());
                        }
                        touchActivity(impl);
                        return resetHomesToDefault(impl).thenApply(ignored -> res);
                    })
                    .thenAccept(res -> {
                        applyBundlePostPaste(impl, world, actorId, bundle, res);
                        if (!islandDefaults.get().lazyPasteExtraDimensions()) {
                            ensureDimensionPasted(impl, World.Environment.NETHER);
                            ensureDimensionPasted(impl, World.Environment.THE_END);
                        }
                        syncBus.publishIslandUpdate(impl.id());
                        if (Bukkit.getServer() != null) {
                            IslandPoint pasteOrigin = IslandPoint.of(world.getName(), impl.geometry().centerX(),
                                    pasteY, impl.geometry().centerZ());
                            PaperRuntime.callEventAsync(plugin, () -> new IslandSchematicPasteEvent(
                                    impl, schem, bundle != null ? bundle.id() : null,
                                    World.Environment.NORMAL, pasteOrigin, res, true));
                            PaperRuntime.callEventAsync(plugin, () -> new IslandPostResetEvent(impl, true));
                recordAudit(impl.id(), AuditAction.RESET, actor != null ? actor.getUniqueId() : impl.owner(), null, schematicName != null ? schematicName : "default");
                            if (actor != null) {
                                actor.getScheduler().run(plugin, t -> gm.onIslandReset(impl, actor), null);
                            } else {
                                gm.onIslandReset(impl, null);
                            }
                        }
                    });
        });
    }

    private double chargeResetCost(@Nullable Player actor, double totalResetCost) {
        if (actor == null || totalResetCost <= 0.0) {
            return 0.0;
        }
        CoreConfig.EconomySection ecoCfg = economyConfig.get();
        EconomyService eco = economySupplier.get();
        if (!ecoCfg.enabled() || !eco.isAvailable() || actor.hasPermission(ecoCfg.bypassPermission())) {
            return 0.0;
        }
        if (!eco.has(actor.getUniqueId(), totalResetCost) || !eco.withdraw(actor.getUniqueId(), totalResetCost)) {
            throw new IllegalStateException("INSUFFICIENT_FUNDS:" + eco.format(totalResetCost));
        }
        return totalResetCost;
    }

    @Override
    public CompletableFuture<Void> deleteIsland(Island island) {
        IslandImpl impl = requireImpl(island);
        if (islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("ISLAND_HAS_MEMBERS"));
        }
        if (!maintenanceConfig.get().softDeleteEnabled()) {
            return hardDeleteIsland(impl);
        }
        IslandPreDeleteEvent pre = new IslandPreDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        if (maintenanceConfig.get().autoSnapshotBeforeDelete()) {
            try {
                snapshotService.createSnapshot(impl, "auto-delete-" + System.currentTimeMillis(), impl.owner());
            } catch (Throwable ignored) {
            }
        }
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.SOFT_DELETED);
        impl.identity().setDeletedAt(now);
        impl.membership().clearCoops();
        spatialIndex.unindex(impl);
        softDeletedIslands.put(impl.id(), impl);

        evacuateOnlinePlayersInside(impl);
        applyClearPolicyToTeam(impl, lifecycleConfig.get().onDelete());
        queueOfflineEvacuation(impl, impl.owner());
        for (IslandMember m : impl.membership().members()) {
            queueOfflineEvacuation(impl, m.playerId());
        }
        return storage.updateIslandStatus(impl.id(), IslandStatus.SOFT_DELETED)
                .thenCompose(v -> storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(),
                        impl.identity().lastActiveAt(), now))
                .thenRun(() -> {
                    syncBus.publishIslandDelete(impl.id());
                    PaperRuntime.callEventAsync(plugin, () -> new IslandPostDeleteEvent(impl, true));
        if (profiler != null) { profiler.recordIslandDelete(); }
        recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "deleted");
                });
    }

    @Override
    public CompletableFuture<Void> hardDeleteIsland(Island island) {
        IslandImpl impl = requireImpl(island);
        boolean alreadySoftDeleted = impl.identity().status() == IslandStatus.SOFT_DELETED;
        if (!alreadySoftDeleted) {
            if (islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException("ISLAND_HAS_MEMBERS"));
            }
            IslandPreDeleteEvent pre = new IslandPreDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync());
            PaperRuntime.callEvent(pre);
            if (pre.isCancelled()) {
                return CompletableFuture.completedFuture(null);
            }
            evacuateOnlinePlayersInside(impl);
            applyClearPolicyToTeam(impl, lifecycleConfig.get().onDelete());
            queueOfflineEvacuation(impl, impl.owner());
            for (IslandMember m : impl.membership().members()) {
                queueOfflineEvacuation(impl, m.playerId());
            }
        }
        impl.identity().setStatus(IslandStatus.DELETING);
        storage.updateIslandStatus(impl.id(), IslandStatus.DELETING);
        softDeletedIslands.remove(impl.id());

        CompletableFuture<Void> clearFuture = clearAllIslandWorlds(impl, worldEditSupplier.get());

        return clearFuture.thenCompose(v -> {
            impl.identity().setStatus(IslandStatus.DELETED);
            impl.membership().clearCoops();
            impl.clearWarps();
            spatialIndex.unindex(impl);
            allocatorFor(impl.gameModeId()).releaseSlot(impl.spiralIndex(), impl.geometry().gridX(), impl.geometry().gridZ());
            return storage.deleteIslandCompletely(impl, true).thenRun(() -> {
                syncBus.publishIslandDelete(impl.id());
                if (!alreadySoftDeleted) {
                    PaperRuntime.callEventAsync(plugin, () -> new IslandPostDeleteEvent(impl, true));
        if (profiler != null) { profiler.recordIslandDelete(); }
        recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "deleted");
                }
            });
        });
    }

    @Override
    public CompletableFuture<Boolean> undeleteIsland(UUID islandId) {
        IslandImpl impl = softDeletedIslands.get(islandId);
        if (impl == null) {
            return CompletableFuture.completedFuture(false);
        }
        if (spatialIndex.getIslandByMember(impl.owner(), impl.gameModeId()).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException("OWNER_ALREADY_HAS_ISLAND"));
        }
        softDeletedIslands.remove(islandId);
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.ACTIVE);
        impl.identity().setDeletedAt(null);
        impl.identity().setLastActiveAt(now);
        spatialIndex.index(impl);
        return storage.updateIslandStatus(impl.id(), IslandStatus.ACTIVE)
                .thenCompose(v -> storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(), now, null))
                .thenApply(v -> {
                    syncBus.publishIslandUpdate(impl.id());
                    recordAudit(impl.id(), AuditAction.RESTORE, impl.owner(), null, "undeleted");
                    return true;
                });
    }

    @Override
    public CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(inactivityThreshold);
        int softRetentionDays = Math.max(1, maintenanceConfig.get().softDeleteRetentionDays());
        Instant softCutoff = now.minus(Duration.ofDays(softRetentionDays));

        List<CompletableFuture<Void>> ops = new ArrayList<>();
        for (Island active : spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl)) {
                continue;
            }
            if (Boolean.TRUE.equals(impl.meta().get(KEY_PURGE_PROTECTED).orElse(false))) {
                continue;
            }
            if (impl.identity().lastActiveAt().isBefore(cutoff)) {
                ops.add(hardDeleteIsland(impl));
            }
        }
        for (IslandImpl soft : List.copyOf(softDeletedIslands.values())) {
            Instant delAt = soft.identity().deletedAt();
            if (delAt != null && delAt.isBefore(softCutoff)) {
                ops.add(hardDeleteIsland(soft));
            }
        }
        if (ops.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        int count = ops.size();
        return CompletableFuture.allOf(ops.toArray(CompletableFuture[]::new)).thenApply(v -> count);
    }

    @Override
    public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point) {
        IslandImpl impl = requireImpl(island);
        boolean isNewNamedHome = !"default".equalsIgnoreCase(name) && impl.geometry().home(name).isEmpty();
        final Optional<IslandPoint> prevHome = impl.geometry().home(name);
        final double charged;
        if (isNewNamedHome) {
            try {
                charged = withdrawOrThrow(impl.owner(), economyConfig.get().createHomeCost());
            } catch (IllegalStateException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        } else {
            charged = 0.0;
        }
        impl.geometry().putHome(name, point);
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.SET, name, point, PaperRuntime.isCurrentThreadAsync()));
        return storage.updateHomes(impl.id(), impl.geometry().homes()).whenComplete((v, err) -> {
            if (err != null) {
                if (prevHome.isPresent()) {
                    impl.geometry().putHome(name, prevHome.get());
                } else {
                    impl.geometry().removeHome(name);
                }
                refundEconomy(impl.owner(), charged);
            } else {
                syncBus.publishIslandUpdate(impl.id());
            }
        });
    }

    @Override
    public CompletableFuture<Boolean> deleteHome(Island island, String name) {
        IslandImpl impl = requireImpl(island);
        if ("default".equalsIgnoreCase(name)) {
            return CompletableFuture.completedFuture(false);
        }
        boolean removed = impl.geometry().removeHome(name);
        if (!removed) {
            return CompletableFuture.completedFuture(false);
        }
        syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.DELETE, name, null, PaperRuntime.isCurrentThreadAsync()));
        return storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    @Override
    public CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName) {
        IslandImpl impl = requireImpl(island);
        if ("default".equalsIgnoreCase(oldName) || newName == null || newName.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        IslandPoint existing = impl.geometry().home(oldName).orElse(null);
        if (existing == null || impl.geometry().home(newName).isPresent()) {
            return CompletableFuture.completedFuture(false);
        }
        impl.geometry().removeHome(oldName);
        impl.geometry().putHome(newName, existing);
        syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RENAME, newName, existing, PaperRuntime.isCurrentThreadAsync()));
        return storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    @Override
    public CompletableFuture<Void> resetHomesToDefault(Island island) {
        IslandImpl impl = requireImpl(island);
        impl.geometry().clearHomes();
        IslandPoint defPt = IslandPoint.of(
                impl.geometry().primaryWorld(),
                impl.geometry().centerX() + 0.5,
                impl.geometry().centerY() + 1.0,
                impl.geometry().centerZ() + 0.5
        );
        impl.geometry().putHome("default", defPt);
        syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RESET, "default", defPt, PaperRuntime.isCurrentThreadAsync()));
        return storage.updateHomes(impl.id(), impl.geometry().homes());
    }

    @Override
    public CompletableFuture<Integer> evacuateVisitors(Island island) {
        IslandImpl impl = requireImpl(island);
        if (Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(0);
        }
        int evacuated = 0;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!impl.membership().isTrusted(online.getUniqueId())
                    && !online.hasPermission("aethersky.admin.bypass")
                    && isInsideIsland(online, impl)) {
                evacuatePlayer(online);
                if (messages != null) {
                    messages.send(online, "island.evacuated");
                }
                evacuated++;
            }
        }
        return CompletableFuture.completedFuture(evacuated);
    }

    @Override
    public CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment) {
        if (environment == World.Environment.NORMAL) {
            return CompletableFuture.completedFuture(null);
        }
        IslandImpl impl = requireImpl(island);
        IslandMetaKey<Boolean> flagKey = environment == World.Environment.NETHER ? KEY_NETHER_PASTED : KEY_END_PASTED;
        if (impl.meta().get(flagKey).orElse(false)) {
            return CompletableFuture.completedFuture(null);
        }
        GameModeAddon gm = gameModeLookup.apply(impl.gameModeId());
        if (gm == null || !gm.supportsBlueprints() || worldManager == null) {
            return CompletableFuture.completedFuture(null);
        }
        String targetWorldName = worldManager.worldForGameMode(gm.gameModeId(), environment).orElse(null);
        if (targetWorldName == null) {
            return CompletableFuture.completedFuture(null);
        }
        World targetWorld = Bukkit.getWorld(targetWorldName);
        String bundleId = impl.meta().get(KEY_BUNDLE_ID).orElse(null);
        BlueprintBundle bundle = resolveBundle(gm, bundleId);
        Path schem = gm.resolveSchematic(bundleId, environment);
        if (targetWorld == null || schem == null || !Files.exists(schem)) {
            return CompletableFuture.completedFuture(null);
        }
        String flightKey = impl.id() + ":" + environment.name();
        CompletableFuture<Void> created = new CompletableFuture<>();
        CompletableFuture<Void> existing = dimensionPasteInFlight.putIfAbsent(flightKey, created);
        if (existing != null) {
            return existing;
        }
        try {
            Integer bundleHeight = bundle != null ? bundle.heightFor(environment) : null;
            int rawY = bundleHeight != null ? bundleHeight : impl.geometry().centerY();
            int targetY = Math.max(targetWorld.getMinHeight() + 16,
                    Math.min(targetWorld.getMaxHeight() - 32, rawY));
            SchematicPasteOptions opts = buildPasteOptions(impl, bundle, impl.owner(), targetWorld);
            pasteSchematic(schem, targetWorld, impl.geometry().centerX(), targetY, impl.geometry().centerZ(), opts)
                    .thenAccept(res -> {
                        markPastedChunksDirty(impl, targetWorldName, res);
                        impl.meta().set(flagKey, true);
                        storage.queueDirtyChunksWrite(impl);
                        if (Bukkit.getServer() != null) {
                            IslandPoint pasteOrigin = IslandPoint.of(targetWorldName,
                                    impl.geometry().centerX(), targetY, impl.geometry().centerZ());
                            PaperRuntime.callEventAsync(plugin, () -> new IslandSchematicPasteEvent(
                                    impl, schem, bundleId, environment, pasteOrigin, res, true));
                        }
                    })
                    .whenComplete((v, err) -> {
                        dimensionPasteInFlight.remove(flightKey, created);
                        if (err != null) {
                            created.completeExceptionally(err);
                        } else {
                            created.complete(null);
                        }
                    });
        } catch (Throwable ex) {
            dimensionPasteInFlight.remove(flightKey, created);
            created.completeExceptionally(ex);
        }
        return created;
    }

    @Override
    public CompletableFuture<Void> setBiome(Island island, Biome biome) {
        return setBiome(island, biome, World.Environment.NORMAL);
    }

    @Override
    public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment) {
        IslandImpl impl = requireImpl(island);
        String worldName = (environment == World.Environment.NORMAL || worldManager == null)
                ? impl.geometry().primaryWorld()
                : worldManager.worldForGameMode(impl.gameModeId(), environment).orElse(null);
        if (worldName == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Dimension world not configured: " + environment));
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("World not loaded: " + worldName));
        }
        IslandBiomeChangeEvent biomeEvent = new IslandBiomeChangeEvent(impl, biome, impl.owner(), PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(biomeEvent);
        if (biomeEvent.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        final double charged;
        try {
            charged = withdrawOrThrow(impl.owner(), economyConfig.get().changeBiomeCost());
        } catch (IllegalStateException ex) {
            return CompletableFuture.failedFuture(ex);
        }
        return worldEditSupplier.get().setBiome(
                world,
                impl.geometry().minBlockX(), impl.geometry().maxBlockX(),
                impl.geometry().minBlockZ(), impl.geometry().maxBlockZ(),
                biome
        ).whenComplete((v, err) -> {
            if (err != null) {
                refundEconomy(impl.owner(), charged);
            } else {
                recordAudit(impl.id(), AuditAction.BIOME_CHANGE, impl.owner(), null, biome.key().value());
            }
        });
    }

    @Override
    public CompletableFuture<Void> setName(Island island, @Nullable String name) {
        IslandImpl impl = requireImpl(island);
        String sanitized = name != null && !name.isBlank() ? name.trim() : null;
        impl.identity().setName(sanitized);
        syncBus.publishIslandUpdate(impl.id());
        return storage.updateIslandIdentityMeta(
                impl.id(), sanitized, impl.identity().description(),
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    @Override
    public CompletableFuture<Void> setDescription(Island island, @Nullable String description) {
        IslandImpl impl = requireImpl(island);
        String sanitized = description != null && !description.isBlank() ? description.trim() : null;
        impl.identity().setDescription(sanitized);
        syncBus.publishIslandUpdate(impl.id());
        return storage.updateIslandIdentityMeta(
                impl.id(), impl.identity().name(), sanitized,
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    @Override
    public CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic) {
        IslandImpl impl = requireImpl(island);
        if (name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("WARP_NAME_BLANK"));
        }
        String trimmed = name.trim();
        Optional<IslandWarp> prevWarp = impl.warp(trimmed);
        boolean updatingExisting = prevWarp.isPresent();
        Player warpOwner = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int maxWarps = quotaResolver.resolveQuota(warpOwner, impl, "warps", islandDefaults.get().maxWarps());
        if (!updatingExisting && impl.warpsSnapshot().size() >= maxWarps) {
            return CompletableFuture.failedFuture(new IllegalStateException("MAX_WARPS_REACHED:" + maxWarps));
        }
        final double charged;
        if (!updatingExisting) {
            try {
                charged = withdrawOrThrow(impl.owner(), economyConfig.get().createWarpCost());
            } catch (IllegalStateException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        } else {
            charged = 0.0;
        }
        IslandWarp warp = new IslandWarp(impl.id(), trimmed, location, isPublic, Instant.now());
        impl.putWarp(warp);
        PaperRuntime.callEvent(new IslandWarpChangeEvent(
                impl, IslandWarpChangeEvent.Action.SET, warp.name(), warp, PaperRuntime.isCurrentThreadAsync()));
        return storage.upsertWarp(warp).whenComplete((v, err) -> {
            if (err != null) {
                if (prevWarp.isPresent()) {
                    impl.putWarp(prevWarp.get());
                } else {
                    impl.removeWarp(trimmed);
                }
                refundEconomy(impl.owner(), charged);
            } else {
                syncBus.publishIslandUpdate(impl.id());
                recordAudit(impl.id(), AuditAction.WARP_CREATE, impl.owner(), null, warp.name());
            }
        }).thenApply(v -> warp);
    }

    @Override
    public CompletableFuture<Boolean> deleteWarp(Island island, String name) {
        IslandImpl impl = requireImpl(island);
        if (name == null || name.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        IslandWarp removed = impl.removeWarp(name.trim());
        if (removed == null) {
            return CompletableFuture.completedFuture(false);
        }
        syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandWarpChangeEvent(
                impl, IslandWarpChangeEvent.Action.DELETE, removed.name(), removed, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), AuditAction.WARP_DELETE, impl.owner(), null, removed.name());
        return storage.deleteWarp(impl.id(), removed.name()).thenApply(v -> true);
    }

    @Override
    public Collection<IslandWarp> getWarps(Island island) {
        return requireImpl(island).warpsSnapshot();
    }

    @Override
    public Collection<IslandWarp> allPublicWarps() {
        List<IslandWarp> out = new ArrayList<>();
        for (Island isl : spatialIndex.allActiveIslands()) {
            if (isl instanceof IslandImpl impl) {
                for (IslandWarp w : impl.warpsSnapshot()) {
                    if (w.isPublic()) {
                        out.add(w);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId) {
        IslandImpl impl = requireImpl(island);
        if (impl.membership().isTrusted(targetId) || Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(false);
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline() || !isInsideIsland(target, impl)) {
            return CompletableFuture.completedFuture(false);
        }
        IslandExpelEvent expelEvent = new IslandExpelEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(expelEvent);
        if (expelEvent.isCancelled()) {
            return CompletableFuture.completedFuture(false);
        }
        evacuatePlayer(target);
        if (messages != null) {
            messages.send(target, "island.expelled");
        }
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public void touchActivity(Island island) {
        IslandImpl impl = requireImpl(island);
        Instant now = Instant.now();
        impl.identity().setLastActiveAt(now);
        long nowMs = now.toEpochMilli();
        Long prev = lastActivityWriteMs.get(impl.id());
        if (prev == null || nowMs - prev >= ACTIVITY_PERSIST_THROTTLE_MS) {
            lastActivityWriteMs.put(impl.id(), nowMs);
            storage.updateIslandIdentityMeta(
                    impl.id(), impl.identity().name(), impl.identity().description(),
                    now, impl.identity().deletedAt());
        }
    }

    public CompletableFuture<Boolean> reloadIslandFromStorage(UUID islandId) {
        return storage.queryAsync(conn -> storage.loadSingleIslandSync(islandId, permissionRegistry))
                .thenApply(loaded -> {
                    if (loaded == null || loaded.identity().status() == IslandStatus.DELETED) {
                        if (spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            spatialIndex.unindex(existingImpl);
                        }
                        softDeletedIslands.remove(islandId);
                        return false;
                    }
                    if (loaded.identity().status() == IslandStatus.SOFT_DELETED) {
                        if (spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            spatialIndex.unindex(existingImpl);
                        }
                        softDeletedIslands.put(islandId, loaded);
                        return true;
                    }
                    loaded.setMetaChangeHook(storage::queueMetaChange);
                    templateService.rebuildReverseLinks(loaded);
                    loaded.recompilePermissions(templateService::getInternal);
                    spatialIndex.index(loaded);
                    softDeletedIslands.remove(islandId);
                    return true;
                });
    }

    private CompletableFuture<Void> clearAllIslandWorlds(IslandImpl impl, WorldEditEngine engine) {
        List<String> worldNames = new ArrayList<>();
        worldNames.add(impl.geometry().primaryWorld());
        if (worldManager != null) {
            for (String w : worldManager.worldsForGameMode(impl.gameModeId())) {
                if (!worldNames.contains(w)) {
                    worldNames.add(w);
                }
            }
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String worldName : worldNames) {
            World w = Bukkit.getWorld(worldName);
            if (w == null) {
                continue;
            }
            boolean isPrimary = worldName.equals(impl.geometry().primaryWorld());
            List<Long> dirty = impl.dirtyChunks().snapshotDirtyChunks(worldName);
            if (!isPrimary && dirty.isEmpty()) {
                continue;
            }
            futures.add(engine.clearRegion(
                    w,
                    impl.geometry().minBlockX(), impl.geometry().maxBlockX(),
                    impl.geometry().minBlockZ(), impl.geometry().maxBlockZ(),
                    dirty.isEmpty() ? null : dirty
            ));
        }
        if (futures.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    @Override
    public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius) {
        IslandImpl impl = requireImpl(island);
        int oldRadius = impl.geometry().protectionRadius();
        RadiusBounds bounds = radiusBounds(impl);
        if (!bounds.contains(newRadius)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "RADIUS_OUT_OF_RANGE:" + bounds.min() + ":" + bounds.max()));
        }
        IslandRadiusChangeEvent event = new IslandRadiusChangeEvent(
                impl, oldRadius, newRadius, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        if (event.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        int resolvedRadius = event.newRadius();
        if (!bounds.contains(resolvedRadius)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "RADIUS_OUT_OF_RANGE:" + bounds.min() + ":" + bounds.max()));
        }
        int delta = resolvedRadius - oldRadius;
        final double charged;
        if (delta > 0) {
            try {
                charged = withdrawOrThrow(impl.owner(), delta * economyConfig.get().expandRadiusCostPerBlock());
            } catch (IllegalStateException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        } else {
            charged = 0.0;
        }
        impl.geometry().setProtectionRadius(resolvedRadius);
        if (radiusChangedHook != null) {
            radiusChangedHook.accept(impl);
        }
        return storage.updateProtectionRadius(impl.id(), impl.geometry().protectionRadius())
                .whenComplete((v, err) -> {
                    if (err != null) {
                        impl.geometry().setProtectionRadius(oldRadius);
                        if (radiusChangedHook != null) {
                            radiusChangedHook.accept(impl);
                        }
                        refundEconomy(impl.owner(), charged);
                    } else {
                        syncBus.publishIslandUpdate(impl.id());
                    }
                });
    }

    @Override
    public RadiusBounds radiusBounds(Island island) {
        IslandImpl impl = requireImpl(island);
        GameModeAddon gm = gameModeLookup.apply(impl.gameModeId());
        int min = gm != null ? gm.minProtectionRadius() : 1;
        int initial = gm != null ? gm.defaultProtectionRadius() : impl.geometry().protectionRadius();
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int effectiveMax = quotaResolver.resolveQuota(ownerPlayer, impl, "radius", impl.geometry().maxRadius());
        return RadiusBounds.resolve(min, initial, effectiveMax, impl.geometry().spacing());
    }

    @Override
    public double radiusChangeCost(Island island, int newRadius) {
        CoreConfig.EconomySection ecoCfg = economyConfig.get();
        int delta = newRadius - island.geometry().protectionRadius();
        if (!ecoCfg.enabled() || !economySupplier.get().isAvailable() || delta <= 0) {
            return 0.0;
        }
        return delta * ecoCfg.expandRadiusCostPerBlock();
    }

    @Override
    public CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius) {
        IslandImpl impl = requireImpl(island);
        int cap = RadiusBounds.spacingCap(impl.geometry().spacing());
        if (newMaxRadius < 1 || newMaxRadius > cap) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("RADIUS_OUT_OF_RANGE:1:" + cap));
        }
        impl.geometry().setMaxRadius(newMaxRadius);
        if (radiusChangedHook != null) {
            radiusChangedHook.accept(impl);
        }
        syncBus.publishIslandUpdate(impl.id());
        return storage.updateRadii(impl.id(), impl.geometry().protectionRadius(), impl.geometry().maxRadius());
    }

    private static RadiusBounds resolveCreationRadius(GameModeAddon gm, @Nullable BlueprintBundle bundle) {
        int initial = bundle != null && bundle.initialRadius() > 0 ? bundle.initialRadius() : gm.defaultProtectionRadius();
        int max = bundle != null && bundle.maxRadius() > 0 ? bundle.maxRadius() : gm.maxProtectionRadius();
        return RadiusBounds.resolve(gm.minProtectionRadius(), initial, max, gm.islandSpacing());
    }

    private double withdrawOrThrow(UUID payerId, double amount) {
        CoreConfig.EconomySection ecoCfg = economyConfig.get();
        EconomyService eco = economySupplier.get();
        if (!ecoCfg.enabled() || !eco.isAvailable() || amount <= 0.0) {
            return 0.0;
        }
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(payerId) : null;
        if (online != null && online.hasPermission(ecoCfg.bypassPermission())) {
            return 0.0;
        }
        if (!eco.has(payerId, amount) || !eco.withdraw(payerId, amount)) {
            throw new IllegalStateException("INSUFFICIENT_FUNDS:" + eco.format(amount));
        }
        return amount;
    }

    private void refundEconomy(UUID payerId, double amount) {
        if (amount > 0.0) {
            economySupplier.get().deposit(payerId, amount);
        }
    }

    @Override
    public CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId) {
        IslandImpl impl = requireImpl(island);
        if (impl.membership().isOwner(playerId) || impl.membership().member(playerId).isPresent()) {
            return CompletableFuture.completedFuture(null);
        }
        UUID resolvedRole = roleId;
        if (resolvedRole == null) {
            String memberRoleName = nonBlankOr(islandDefaults.get().defaultMemberRoleName(), "member");
            resolvedRole = impl.membership().roleByName(memberRoleName)
                    .or(() -> impl.membership().roleByName("member"))
                    .map(IslandRole::id)
                    .orElse(null);
        }
        IslandMember member = new IslandMember(playerId, resolvedRole, Instant.now());
        impl.membership().removeCoop(playerId);
        impl.membership().putMember(member);
        impl.memberOverrideBitsMap().putIfAbsent(playerId, TriStateBitSet.EMPTY);
        spatialIndex.indexMember(playerId, impl.id());
        templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(templateService::getInternal);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandMemberJoinEvent(impl, playerId, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), AuditAction.MEMBER_JOIN, impl.owner(), playerId, roleId != null ? "role=" + roleId : "default");
        return storage.upsertMember(impl.id(), member, TriStateBitSet.EMPTY);
    }

    @Override
    public CompletableFuture<Void> removeMember(Island island, UUID playerId) {
        return removeMember(island, playerId, true);
    }

    @Override
    public CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked) {
        IslandImpl impl = requireImpl(island);
        impl.membership().removeMember(playerId);
        impl.memberOverrideBitsMap().remove(playerId);
        spatialIndex.unindexMember(playerId, impl.id());
        impl.recompilePermissions(templateService::getInternal);
        CoreConfig.PlayerLifecycleSection lifecycle = lifecycleConfig.get();
        applyClearPolicy(playerId, kicked ? lifecycle.onKicked() : lifecycle.onLeave());
        evacuateOrQueuePlayer(impl, playerId);
        syncBus.publishPermissionChange(impl.id());
        syncBus.publishPlayerEvacuate(impl.id(), playerId);
        PaperRuntime.callEvent(new IslandMemberLeaveEvent(impl, playerId, kicked, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), kicked ? AuditAction.MEMBER_KICK : AuditAction.MEMBER_LEAVE, impl.owner(), playerId, kicked ? "kicked" : "left");
        return storage.deleteMember(impl.id(), playerId);
    }

    @Override
    public CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId) {
        IslandImpl impl = requireImpl(island);
        UUID oldOwner = impl.owner();
        if (oldOwner.equals(newOwnerId)) {
            return CompletableFuture.completedFuture(null);
        }
        IslandTransferOwnerEvent event = new IslandTransferOwnerEvent(
                impl, oldOwner, newOwnerId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        if (event.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        impl.membership().removeMember(newOwnerId);
        impl.membership().removeCoop(newOwnerId);
        impl.membership().setOwner(newOwnerId);
        String adminRoleName = nonBlankOr(islandDefaults.get().defaultAdminRoleName(), "co_owner");
        UUID adminRole = impl.membership().roleByName(adminRoleName)
                .or(() -> impl.membership().roleByName("co_owner"))
                .or(() -> impl.membership().roleByName("admin"))
                .map(IslandRole::id)
                .orElse(null);
        IslandMember prevAsMember = new IslandMember(oldOwner, adminRole, Instant.now());
        impl.membership().putMember(prevAsMember);
        spatialIndex.indexMember(newOwnerId, impl.id());
        spatialIndex.indexMember(oldOwner, impl.id());
        templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(templateService::getInternal);
        syncBus.publishIslandUpdate(impl.id());
        recordAudit(impl.id(), AuditAction.OWNER_TRANSFER, oldOwner, newOwnerId, "owner_transferred");
        return storage.updateOwner(impl.id(), newOwnerId)
                .thenCompose(v -> storage.deleteMember(impl.id(), newOwnerId))
                .thenCompose(v -> storage.upsertMember(impl.id(), prevAsMember,
                        impl.memberOverrideBitsMap().getOrDefault(oldOwner, TriStateBitSet.EMPTY)));
    }

    @Override
    public CompletableFuture<Void> banPlayer(Island island, UUID targetId) {
        IslandImpl impl = requireImpl(island);
        if (impl.owner().equals(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("CANNOT_BAN_OWNER"));
        }
        IslandBanEvent event = new IslandBanEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        if (event.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> kickStep = impl.membership().member(targetId).isPresent()
                ? removeMember(impl, targetId, true)
                : CompletableFuture.completedFuture(null);

        impl.membership().addBan(targetId);
        if (impl.membership().removeCoop(targetId) != null) {
            templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(templateService::getInternal);
        }
        evacuateOrQueuePlayer(impl, targetId);
        syncBus.publishPermissionChange(impl.id());
        syncBus.publishPlayerEvacuate(impl.id(), targetId);
        recordAudit(impl.id(), AuditAction.BAN, impl.owner(), targetId, "banned");
        return kickStep.thenCompose(v -> storage.addBan(impl.id(), targetId));
    }

    @Override
    public CompletableFuture<Void> unbanPlayer(Island island, UUID targetId) {
        IslandImpl impl = requireImpl(island);
        impl.membership().removeBan(targetId);
        PaperRuntime.callEvent(new IslandUnbanEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), AuditAction.UNBAN, impl.owner(), targetId, "unbanned");
        return storage.removeBan(impl.id(), targetId);
    }

    @Override
    public CompletableFuture<IslandRole> createRole(Island island, String name, int priority) {
        IslandImpl impl = requireImpl(island);
        IslandRole role = new IslandRole(UUID.randomUUID(), name, priority, null);
        impl.membership().putRole(role);
        impl.roleOverrideBitsMap().put(role.id(), TriStateBitSet.EMPTY);
        impl.recompilePermissions(templateService::getInternal);
        return storage.saveRole(impl.id(), role, TriStateBitSet.EMPTY).thenApply(v -> role);
    }

    @Override
    public CompletableFuture<Void> deleteRole(Island island, UUID roleId) {
        IslandImpl impl = requireImpl(island);
        impl.membership().removeRole(roleId);
        impl.roleOverrideBitsMap().remove(roleId);
        for (IslandMember m : List.copyOf(impl.membership().members())) {
            if (roleId.equals(m.roleId())) {
                impl.membership().putMember(new IslandMember(m.playerId(), null, m.joinedAt()));
            }
        }
        impl.recompilePermissions(templateService::getInternal);
        return storage.deleteRole(impl.id(), roleId);
    }

    @Override
    public CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId) {
        IslandImpl impl = requireImpl(island);
        IslandMember existing = impl.membership().member(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Player is not a member of island: " + memberId));
        IslandMember updated = new IslandMember(memberId, roleId, existing.joinedAt());
        impl.membership().putMember(updated);
        impl.recompilePermissions(templateService::getInternal);
                UUID prevRole = impl.membership().member(memberId).map(IslandMember::roleId).orElse(null);
        PaperRuntime.callEvent(new IslandMemberRoleChangeEvent(impl, memberId, prevRole, roleId, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), AuditAction.ROLE_CHANGE, impl.owner(), memberId, roleId != null ? roleId.toString() : "none");
        return storage.upsertMember(impl.id(), updated,
                impl.memberOverrideBitsMap().getOrDefault(memberId, TriStateBitSet.EMPTY));
    }

    @Override
    public CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState state) {
        IslandImpl impl = requireImpl(island);
        int id = permissionRegistry.permissionId(permission);
        impl.roleOverrideBitsMap().compute(roleId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, state));
        impl.recompilePermissions(templateService::getInternal);
        storage.queueRolesWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.ROLE, roleId, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState state) {
        IslandImpl impl = requireImpl(island);
        int id = permissionRegistry.permissionId(permission);
        impl.memberOverrideBitsMap().compute(memberId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, state));
        impl.recompilePermissions(templateService::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.MEMBER, memberId, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState state) {
        IslandImpl impl = requireImpl(island);
        int id = permissionRegistry.permissionId(permission);
        impl.setGuestOverrideBits(impl.guestOverrideBits().with(id, state));
        impl.recompilePermissions(templateService::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.GUEST, null, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value) {
        IslandImpl impl = requireImpl(island);
        boolean oldValue = impl.permissions().getSetting(setting);
        int id = permissionRegistry.settingId(setting);
        impl.setSettingOverrideBits(impl.settingOverrideBits().with(id, TriState.fromBoolean(value)));
        impl.recompilePermissions(templateService::getInternal);
        storage.queueFlagWrite(impl);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandSettingChangeEvent(
                impl, setting, oldValue, value, PaperRuntime.isCurrentThreadAsync()));
        if (BuiltInSettings.VISITOR_ALLOW.equals(setting) && !value) {
            evacuateVisitors(impl);
        }
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public IslandCoopPolicy getEffectiveCoopPolicy(Island island) {
        CoreConfig.CoopSection cfg = coopConfig.get();
        String tpl = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE)
                .filter(s -> !s.isBlank())
                .orElse(nonBlankOr(cfg.defaultTemplate(), "roles/coop"));
        int mins = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES)
                .map(m -> Math.max(0, m))
                .orElse(Math.max(0, cfg.defaultDurationMinutes()));
        boolean ownerOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE)
                .orElse(cfg.revokeOnOwnerOffline());
        boolean teamOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE)
                .orElse(cfg.revokeOnAllMembersOffline());
        boolean coopOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE)
                .orElse(cfg.revokeOnCoopOffline());
        return new IslandCoopPolicy(tpl, mins, ownerOff, teamOff, coopOff);
    }

    @Override
    public CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch) {
        IslandImpl impl = requireImpl(island);
        if (patch == null) {
            return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
        }
        CoreConfig.CoopSection cfg = coopConfig.get();
        if (patch.defaultTemplateKey() != null) {
            String trimmed = patch.defaultTemplateKey().trim();
            if (trimmed.isEmpty() || templateService.findTemplate(trimmed, impl.owner()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_TEMPLATE:" + patch.defaultTemplateKey()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE, trimmed);
        }
        if (patch.defaultDurationMinutes() != null) {
            int mins = patch.defaultDurationMinutes();
            if (mins < 0) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            }
            if (mins > 0 && cfg.maxDurationMinutes() > 0 && mins > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES, mins);
        }
        if (patch.revokeOnOwnerOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE, patch.revokeOnOwnerOffline());
        }
        if (patch.revokeOnAllMembersOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE, patch.revokeOnAllMembersOffline());
        }
        if (patch.revokeOnCoopOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE, patch.revokeOnCoopOffline());
        }
        syncBus.publishIslandUpdate(impl.id());
        return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
    }

    @Override
    public CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options) {
        IslandImpl impl = requireImpl(island);
        if (impl.membership().isMember(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_ALREADY_MEMBER"));
        }
        if (impl.membership().isBanned(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_BANNED"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = coopConfig.get();
        IslandCoopPolicy policy = getEffectiveCoopPolicy(impl);

        UUID templateId = opts.templateId();
        if (templateId != null) {
            if (templateService.getTemplate(templateId).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + templateId));
            }
        } else {
            String tplKey = nonBlankOr(policy.defaultTemplateKey(), "roles/coop");
            templateId = templateService.findTemplate(tplKey, impl.owner())
                    .map(t -> t.id())
                    .orElse(null);
            if (templateId == null) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown default coop template: " + tplKey));
            }
        }

        Duration effectiveDuration = opts.duration();
        if (effectiveDuration == null) {
            int defaultMins = policy.defaultDurationMinutes() != null ? policy.defaultDurationMinutes() : 0;
            effectiveDuration = defaultMins > 0 ? Duration.ofMinutes(defaultMins) : null;
        } else if (effectiveDuration.isNegative()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
        } else if (effectiveDuration.isZero()) {
            effectiveDuration = null;
        } else if (cfg.maxDurationMinutes() > 0 && effectiveDuration.toMinutes() > cfg.maxDurationMinutes()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
        }

        Instant now = Instant.now();
        Instant expiresAt = effectiveDuration != null ? now.plus(effectiveDuration) : null;
        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : Boolean.TRUE.equals(policy.revokeOnOwnerOffline());
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : Boolean.TRUE.equals(policy.revokeOnAllMembersOffline());
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : Boolean.TRUE.equals(policy.revokeOnCoopOffline());

        IslandCoop coop = new IslandCoop(
                targetId, grantedBy, templateId, now, expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(coop);
        templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(templateService::getInternal);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.ADD, targetId, coop, PaperRuntime.isCurrentThreadAsync()));
        recordAudit(impl.id(), AuditAction.COOP_GRANT, grantedBy, targetId, "coop_granted");
        return CompletableFuture.completedFuture(coop);
    }

    @Override
    public CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options) {
        IslandImpl impl = requireImpl(island);
        Instant now = Instant.now();
        IslandCoop existing = impl.membership().coop(targetId).orElse(null);
        if (existing == null || existing.isExpired(now)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_NOT_COOP"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = coopConfig.get();

        UUID templateId = existing.templateId();
        if (opts.templateId() != null) {
            if (templateService.getTemplate(opts.templateId()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + opts.templateId()));
            }
            templateId = opts.templateId();
        }

        Instant expiresAt = existing.expiresAt();
        if (opts.duration() != null) {
            Duration dur = opts.duration();
            if (dur.isNegative()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            } else if (dur.isZero()) {
                expiresAt = null;
            } else if (cfg.maxDurationMinutes() > 0 && dur.toMinutes() > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            } else {
                expiresAt = now.plus(dur);
            }
        }

        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : existing.revokeOnOwnerOffline();
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : existing.revokeOnAllMembersOffline();
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : existing.revokeOnCoopOffline();

        IslandCoop updated = new IslandCoop(
                targetId, existing.grantedBy(), templateId, existing.grantedAt(), expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(updated);
        templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(templateService::getInternal);
        syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.UPDATE, targetId, updated, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(updated);
    }

    @Override
    public CompletableFuture<Boolean> removeCoop(Island island, UUID targetId) {
        IslandImpl impl = requireImpl(island);
        IslandCoop removed = impl.membership().removeCoop(targetId);
        if (removed != null) {
            templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(templateService::getInternal);
            syncBus.publishPermissionChange(impl.id());
            PaperRuntime.callEvent(new IslandCoopChangeEvent(
                    impl, IslandCoopChangeEvent.Action.REMOVE, targetId, removed, PaperRuntime.isCurrentThreadAsync()));
            recordAudit(impl.id(), AuditAction.COOP_REVOKE, impl.owner(), targetId, "coop_revoked");
            if (Bukkit.getServer() != null && !impl.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)) {
                evacuateOrQueuePlayer(impl, targetId);
            }
        }
        return CompletableFuture.completedFuture(removed != null);
    }

    public int sweepExpiredCoops() {
        Instant now = Instant.now();
        int expiredCount = 0;
        boolean notify = coopConfig.get().notifyOnExpire();
        for (Island active : spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedList = new ArrayList<>();
            for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                if (coop.isExpired(now) && impl.membership().removeCoop(coop.playerId()) != null) {
                    removedList.add(coop);
                }
            }
            if (removedList.isEmpty()) {
                continue;
            }
            expiredCount += removedList.size();
            templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(templateService::getInternal);
            syncBus.publishPermissionChange(impl.id());
            for (IslandCoop coop : removedList) {
                PaperRuntime.callEvent(new IslandCoopChangeEvent(
                        impl, IslandCoopChangeEvent.Action.EXPIRE, coop.playerId(), coop, PaperRuntime.isCurrentThreadAsync()));
            }
            if (notify && messages != null && Bukkit.getServer() != null) {
                for (IslandCoop coop : removedList) {
                    notifyPlayerIfOnline(coop.playerId(), "coop.expired", resolveName(impl.owner()));
                    notifyPlayerIfOnline(impl.owner(), "coop.expired-owner", resolveName(coop.playerId()));
                }
            }
        }
        return expiredCount;
    }

    public int handlePlayerQuitForCoops(UUID playerId) {
        int removedCount = 0;
        boolean notify = coopConfig.get().notifyOnExpire();
        for (Island active : spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedByOwnerQuit = new ArrayList<>();
            List<IslandCoop> removedByTeamQuit = new ArrayList<>();
            boolean changed = false;

            boolean isOwnerQuitting = impl.owner().equals(playerId);
            if (isOwnerQuitting) {
                for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                    if (coop.revokeOnOwnerOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                        removedByOwnerQuit.add(coop);
                        changed = true;
                    }
                }
            }

            if (impl.membership().isMember(playerId) && !impl.membership().coops().isEmpty()) {
                boolean anyOtherTeamOnline = (!impl.owner().equals(playerId) && onlineChecker.test(impl.owner()));
                if (!anyOtherTeamOnline) {
                    for (IslandMember member : impl.membership().members()) {
                        if (!member.playerId().equals(playerId) && onlineChecker.test(member.playerId())) {
                            anyOtherTeamOnline = true;
                            break;
                        }
                    }
                }
                if (!anyOtherTeamOnline) {
                    for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                        if (coop.revokeOnAllMembersOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                            removedByTeamQuit.add(coop);
                            changed = true;
                        }
                    }
                }
            }

            if (!impl.membership().isMember(playerId)) {
                IslandCoop coop = impl.membership().coop(playerId).orElse(null);
                if (coop != null && coop.revokeOnCoopOffline() && impl.membership().removeCoop(playerId) != null) {
                    removedCount++;
                    changed = true;
                }
            }

            if (changed) {
                removedCount += removedByOwnerQuit.size() + removedByTeamQuit.size();
                templateService.rebuildReverseLinks(impl);
                impl.recompilePermissions(templateService::getInternal);
                syncBus.publishPermissionChange(impl.id());
                if (notify && messages != null && Bukkit.getServer() != null) {
                    String ownerName = resolveName(impl.owner());
                    for (IslandCoop coop : removedByOwnerQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-owner-offline", ownerName);
                    }
                    for (IslandCoop coop : removedByTeamQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-team-offline", ownerName);
                    }
                }
            }
        }
        return removedCount;
    }

    private void notifyPlayerIfOnline(UUID targetId, String messageKey, String partnerName) {
        Player p = Bukkit.getPlayer(targetId);
        if (p != null && p.isOnline() && messages != null) {
            p.getScheduler().run(plugin, task -> {
                if (p.isOnline()) {
                    messages.send(p, messageKey, Placeholder.unparsed("player", partnerName));
                }
            }, null);
        }
    }

    private String resolveName(UUID playerId) {
        if (playerDataService != null) {
            return playerDataService.resolveName(playerId);
        }
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayer(playerId);
            if (online != null) {
                return online.getName();
            }
            OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
            String name = offline != null ? offline.getName() : null;
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    private void evacuateOnlinePlayersInside(IslandImpl island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isInsideIsland(player, island)) {
                evacuatePlayer(player);
            }
        }
    }

    private void evacuateOrQueuePlayer(IslandImpl island, UUID targetId) {
        if (Bukkit.getServer() == null) {
            storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
            return;
        }
        Player online = Bukkit.getPlayer(targetId);
        if (online == null) {
            storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
            return;
        }
        if (isInsideIsland(online, island)) {
            evacuatePlayer(online);
        }
    }

    private void queueOfflineEvacuation(IslandImpl island, UUID targetId) {
        if (Bukkit.getServer() == null || Bukkit.getPlayer(targetId) == null) {
            storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
        }
    }

    private boolean isInsideIsland(Player player, IslandImpl island) {
        return spatialIndex.getIslandAt(player.getLocation())
                .map(i -> i.id().equals(island.id()))
                .orElse(false);
    }

    private void evacuatePlayer(Player player) {
        if (teleportService != null) {
            teleportService.teleportToSpawn(player);
            return;
        }
        var loadedWorlds = Bukkit.getWorlds();
        if (!loadedWorlds.isEmpty()) {
            teleportToSpawnSafely(player, loadedWorlds.getFirst().getSpawnLocation());
        }
    }

    private void teleportToSpawnSafely(Player player, Location spawn) {
        player.getScheduler().run(plugin, task -> {
            if (player.isOnline()) {
                player.setFallDistance(0f);
                player.teleportAsync(spawn);
            }
        }, null);
    }

    private void applyClearPolicyToTeam(IslandImpl island, CoreConfig.ClearPolicy policy) {
        applyClearPolicy(island.owner(), policy);
        for (IslandMember member : island.membership().members()) {
            applyClearPolicy(member.playerId(), policy);
        }
    }

    private void applyClearPolicy(UUID playerId, CoreConfig.ClearPolicy policy) {
        if (policy == null || !policy.hasAnyClear()) {
            return;
        }
        if (Bukkit.getServer() == null) {
            storage.recordPendingPlayerClear(playerId, policy);
            return;
        }
        Player online = Bukkit.getPlayer(playerId);
        if (online == null) {
            storage.recordPendingPlayerClear(playerId, policy);
            return;
        }
        online.getScheduler().run(plugin, task -> {
            if (!online.isOnline()) {
                return;
            }
            applyClearToOnlinePlayer(online, policy);
        }, null);
    }

    public static void applyClearToOnlinePlayer(Player online, CoreConfig.ClearPolicy policy) {
        if (policy.clearInventory()) {
            online.getInventory().clear();
        }
        if (policy.clearEnderChest()) {
            online.getEnderChest().clear();
        }
        if (policy.clearExperience()) {
            online.setExp(0f);
            online.setLevel(0);
            online.setTotalExperience(0);
        }
        if (policy.clearEffects()) {
            for (PotionEffect effect : List.copyOf(online.getActivePotionEffects())) {
                online.removePotionEffect(effect.getType());
            }
        }
        if (policy.resetHealth()) {
            var maxHealthAttr = online.getAttribute(Attribute.MAX_HEALTH);
            double maxHealth = maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0;
            online.setHealth(Math.max(1.0, maxHealth));
        }
        if (policy.resetHunger()) {
            online.setFoodLevel(20);
            online.setSaturation(5.0f);
            online.setExhaustion(0.0f);
        }
    }

    private CompletableFuture<PasteResult> pasteSchematic(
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

    private SchematicPasteOptions buildPasteOptions(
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
                        cfg.defaultRotationDegrees()
                );
        String ownerName = resolveName(island.owner());
        String actorName = resolveName(actorId);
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

    private void markPastedChunksDirty(IslandImpl island, String worldName, @Nullable PasteResult res) {
        island.dirtyChunks().markDirty(worldName, island.geometry().centerX() >> 4, island.geometry().centerZ() >> 4);
        if (res != null && !res.affectedChunks().isEmpty()) {
            for (long packed : res.affectedChunks()) {
                island.dirtyChunks().markDirty(worldName, (int) (packed >> 32), (int) packed);
            }
        }
    }

    @SuppressWarnings("UnstableApiUsage")
    private void applyBundlePostPaste(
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
            String actorName = resolveName(actorId);
            String ownerName = resolveName(island.owner());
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
                        p.getScheduler().run(plugin, t -> Bukkit.dispatchCommand(p, finalCmd), null);
                    }
                } else {
                    Bukkit.getGlobalRegionScheduler().run(plugin, t -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCmd));
                }
            }
        }
    }

    private @Nullable BlueprintBundle resolveBundle(GameModeAddon gm, @Nullable String name) {
        BlueprintServiceImpl bp = this.blueprintService;
        if (bp != null) {
            Optional<BlueprintBundle> found = bp.getBundle(gm.gameModeId(), name);
            if (found.isPresent()) {
                return found.get();
            }
        }
        return gm.blueprintBundle(name).orElse(null);
    }

    private static String nonBlankOr(@Nullable String candidate, String fallback) {
        return candidate != null && !candidate.isBlank() ? candidate : fallback;
    }

    private Path resolveSchematic(GameModeAddon gm, @Nullable String name, @Nullable BlueprintBundle bundle) {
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

    private static IslandImpl requireImpl(Island island) {
        if (island instanceof IslandImpl impl) {
            return impl;
        }
        throw new IllegalArgumentException("Unsupported Island implementation: " + island.getClass().getName());
    }
}
