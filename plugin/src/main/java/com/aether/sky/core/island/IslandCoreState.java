package com.aether.sky.core.island;

import com.aether.config.paper.MessageBundle;
import com.aether.text.ParticleSpec;
import com.aether.text.SoundSpec;
import com.aether.extension.OperationResult;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.blueprint.BlueprintService;
import com.aether.sky.api.blueprint.SchematicParser;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.PendingSlotClear;
import com.aether.sky.core.grid.RecycledSlotEntry;
import com.aether.sky.core.world.PersistentChunkGuard;
import com.aether.sky.core.world.WorldManagerImpl;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Shared internal domain state and utility coordinator backing the six focused island domain services
 * ({@link IslandLifecycleServiceImpl}, {@link IslandMembershipServiceImpl}, {@link IslandCoopServiceImpl},
 * {@link IslandInviteServiceImpl}, {@link IslandGeometryServiceImpl}, {@link IslandPermissionServiceImpl}).
 * <p>
 * Pure core microkernel state: zero dependencies on Economy, Blueprints, Warps, or UI.
 */
public final class IslandCoreState {

    public static final IslandMetaKey<Boolean> KEY_NETHER_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "nether_pasted"));
    public static final IslandMetaKey<Boolean> KEY_END_PASTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "end_pasted"));
    public static final IslandMetaKey<Boolean> KEY_PURGE_PROTECTED =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "purge_protected"));

    static final IslandMetaKey<String> KEY_CREATION_NODE =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "creation_node"));
    static final IslandMetaKey<String> KEY_PENDING_BIOME_WORLDS =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "pending_biome_worlds"));

    static final long ACTIVITY_PERSIST_THROTTLE_MS = 60_000L;

    @FunctionalInterface
    public interface OperationDeniedTracer {
        void trace(Player player, String operation, OperationResult<?> result);
    }

    final Plugin plugin;
    final AetherExecutors executors;
    final AetherScheduler scheduler;
    final SpatialIslandIndex spatialIndex;
    final HikariStorageEngine storage;
    final PermissionRegistryImpl permissionRegistry;
    final PermissionTemplateServiceImpl templateService;
    final Supplier<WorldEditEngine> worldEditSupplier;
    final Function<String, @Nullable GameModeAddon> gameModeLookup;
    final Semaphore creationLimiter;
    final @Nullable MessageBundle messages;
    final @Nullable WorldManager worldManager;
    final @Nullable TeleportService teleportService;

    volatile ClusterSyncBus syncBus;
    volatile PersistentChunkGuard persistentChunkGuard;

    public void setPersistentChunkGuard(PersistentChunkGuard guard) {
        this.persistentChunkGuard = guard;
    }

    CompletableFuture<PersistentChunkGuard.Snapshot> persistentChunks(@Nullable GameModeAddon mode, boolean bypass) {
        PersistentChunkGuard guard = persistentChunkGuard;
        return guard == null || mode == null || (bypass && guard.allowsAdminBypass())
                ? CompletableFuture.completedFuture(PersistentChunkGuard.Snapshot.EMPTY) : guard.snapshot(mode);
    }
    volatile @Nullable PlayerDataService playerDataService;
    volatile Supplier<CoreConfig.IslandDefaultsSection> islandDefaults = () -> CoreConfig.IslandDefaultsSection.DEFAULTS;
    volatile Supplier<CoreConfig.CoopSection> coopConfig = () -> CoreConfig.CoopSection.DEFAULTS;
    volatile Supplier<CoreConfig.PlayerLifecycleSection> lifecycleConfig = () -> CoreConfig.PlayerLifecycleSection.DEFAULTS;
    volatile Supplier<CoreConfig.MaintenanceSection> maintenanceConfig = () -> CoreConfig.MaintenanceSection.DEFAULTS;
    volatile Supplier<CoreConfig.FeedbackSection> feedbackConfig = () -> CoreConfig.FeedbackSection.DEFAULTS;
    volatile Supplier<CoreConfig.WorldEngineSection> pasteDefaultsConfig = () -> CoreConfig.WorldEngineSection.DEFAULTS;
    volatile QuotaResolver quotaResolver = QuotaResolver.NOOP;
    volatile IslandSnapshotService snapshotService = IslandSnapshotService.NOOP;
    volatile AuditLogService auditLogService = AuditLogService.NOOP;
    volatile @Nullable CoreProfiler profiler;
    volatile @Nullable Consumer<Island> sizeChangedHook;
    volatile Supplier<BlueprintService> blueprintServiceSupplier = () -> BlueprintService.NOOP;
    volatile Supplier<CooldownService> cooldownServiceSupplier = () -> CooldownService.NOOP;
    volatile @Nullable OperationDeniedTracer operationDeniedTracer;
    volatile int defaultMaxMembers = 8;
    volatile Predicate<UUID> onlineChecker = pid -> {
        if (Bukkit.getServer() == null) {
            return false;
        }
        Player p = Bukkit.getPlayer(pid);
        return p != null && p.isOnline();
    };

    final Map<String, SpiralSlotAllocator> allocators = new ConcurrentHashMap<>();
    final Map<UUID, IslandImpl> softDeletedIslands = new ConcurrentHashMap<>();
    final Map<UUID, Long> lastActivityWriteMs = new ConcurrentHashMap<>();
    final Set<UUID> resetInFlight = ConcurrentHashMap.newKeySet();
    final Map<String, CompletableFuture<Void>> dimensionPasteInFlight = new ConcurrentHashMap<>();

    public IslandCoreState(
            Plugin plugin,
            AetherExecutors executors,
            AetherScheduler scheduler,
            SpatialIslandIndex spatialIndex,
            HikariStorageEngine storage,
            PermissionRegistryImpl permissionRegistry,
            PermissionTemplateServiceImpl templateService,
            Supplier<WorldEditEngine> worldEditSupplier,
            Function<String, @Nullable GameModeAddon> gameModeLookup,
            @Nullable ClusterSyncBus syncBus,
            int maxConcurrentCreations,
            @Nullable MessageBundle messages,
            @Nullable WorldManager worldManager,
            @Nullable TeleportService teleportService
    ) {
        this.plugin = plugin;
        this.executors = Objects.requireNonNull(executors, "executors");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.spatialIndex = Objects.requireNonNull(spatialIndex, "spatialIndex");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.permissionRegistry = Objects.requireNonNull(permissionRegistry, "permissionRegistry");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.worldEditSupplier = Objects.requireNonNull(worldEditSupplier, "worldEditSupplier");
        this.gameModeLookup = Objects.requireNonNull(gameModeLookup, "gameModeLookup");
        this.syncBus = syncBus != null ? syncBus : new NoOpClusterSyncBus("local");
        this.creationLimiter = new Semaphore(Math.max(1, maxConcurrentCreations));
        this.messages = messages;
        this.worldManager = worldManager;
        this.teleportService = teleportService;
    }

    public void setOnlineCheckerForTesting(Predicate<UUID> checker) {
        this.onlineChecker = Objects.requireNonNull(checker, "checker");
    }

    public void setPlayerDataService(@Nullable PlayerDataService playerDataService) {
        this.playerDataService = playerDataService;
    }

    public void setIslandDefaults(Supplier<CoreConfig.IslandDefaultsSection> supplier) {
        this.islandDefaults = supplier != null ? supplier : () -> CoreConfig.IslandDefaultsSection.DEFAULTS;
    }

    public void setCoopConfig(Supplier<CoreConfig.CoopSection> supplier) {
        this.coopConfig = supplier != null ? supplier : () -> CoreConfig.CoopSection.DEFAULTS;
    }

    public void setLifecycleConfig(Supplier<CoreConfig.PlayerLifecycleSection> supplier) {
        this.lifecycleConfig = supplier != null ? supplier : () -> CoreConfig.PlayerLifecycleSection.DEFAULTS;
    }

    public void setMaintenanceConfig(Supplier<CoreConfig.MaintenanceSection> supplier) {
        this.maintenanceConfig = supplier != null ? supplier : () -> CoreConfig.MaintenanceSection.DEFAULTS;
    }

    public void setFeedbackConfig(Supplier<CoreConfig.FeedbackSection> supplier) {
        this.feedbackConfig = supplier != null ? supplier : () -> CoreConfig.FeedbackSection.DEFAULTS;
    }

    public void setPasteDefaultsConfig(Supplier<CoreConfig.WorldEngineSection> supplier) {
        this.pasteDefaultsConfig = supplier != null ? supplier : () -> CoreConfig.WorldEngineSection.DEFAULTS;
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

    public void setSizeChangedHook(@Nullable Consumer<Island> hook) {
        this.sizeChangedHook = hook;
    }

    public void setSyncBus(ClusterSyncBus syncBus) {
        if (syncBus != null) {
            this.syncBus = syncBus;
        }
    }

    public void setBlueprintServiceSupplier(@Nullable Supplier<BlueprintService> blueprintServiceSupplier) {
        this.blueprintServiceSupplier = blueprintServiceSupplier != null ? blueprintServiceSupplier : () -> BlueprintService.NOOP;
    }

    public void setCooldownService(@Nullable CooldownService cooldownService) {
        this.cooldownServiceSupplier = cooldownService != null ? () -> cooldownService : () -> CooldownService.NOOP;
    }

    public void setCooldownServiceSupplier(@Nullable Supplier<CooldownService> cooldownServiceSupplier) {
        this.cooldownServiceSupplier = cooldownServiceSupplier != null ? cooldownServiceSupplier : () -> CooldownService.NOOP;
    }

    public CooldownService cooldowns() {
        CooldownService svc = cooldownServiceSupplier.get();
        return svc != null ? svc : CooldownService.NOOP;
    }

    public void setOperationDeniedTracer(@Nullable OperationDeniedTracer tracer) {
        this.operationDeniedTracer = tracer;
    }

    public void setDefaultMaxMembers(int maxMembers) {
        this.defaultMaxMembers = Math.max(0, maxMembers);
    }

    public void loadHydrated(HikariStorageEngine.HydratedData data, @Nullable GameModeAddon activeGameMode) {
        softDeletedIslands.clear();
        data.systemMeta().forEach((key, owner) -> {
            if (key.startsWith("slot-drain:") && syncBus.nodeId().equals(owner)) {
                storage.setSystemMeta(key, null).join();
            }
        });
        boolean overrideSpacing = islandDefaults.get().overrideSpacingSafetyCheck();
        if (activeGameMode != null) {
            String activeId = activeGameMode.gameModeId();
            for (IslandImpl isl : data.islands()) {
                if (isl.identity().status() != IslandStatus.DELETED && !activeId.equals(isl.gameModeId())) {
                    throw new IllegalStateException("Persisted island gameMode mismatch: database contains islands for '"
                            + isl.gameModeId() + "', but the active GameModeAddon is '" + activeId
                            + "'. AetherSky runs in single-gamemode mode; restore the matching GameModeAddon or use a fresh database.");
                }
            }
            for (IslandImpl isl : data.softDeletedIslands()) {
                if (!activeId.equals(isl.gameModeId())) {
                    throw new IllegalStateException("Persisted soft-deleted island gameMode mismatch: database contains '"
                            + isl.gameModeId() + "', but the active GameModeAddon is '" + activeId + "'.");
                }
            }
            String metaKey = "spacingChunks:" + activeId;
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
                    if (isl.gameModeId().equals(activeId)) {
                        expectedSpacing = isl.geometry().spacingChunks();
                        break;
                    }
                }
            }
            if (expectedSpacing != null && expectedSpacing != activeGameMode.spacingChunks() && !overrideSpacing) {
                throw new IllegalStateException("Grid spacingChunks mismatch for gameMode '" + activeId
                        + "': persisted spacingChunks is " + expectedSpacing + ", configured is " + activeGameMode.spacingChunks()
                        + ". Refusing startup to prevent island grid corruption. "
                        + "Set island-defaults.override-spacing-safety-check: true to override.");
            }
            if (expectedSpacing == null || expectedSpacing != activeGameMode.spacingChunks()) {
                storage.setSystemMeta(metaKey, String.valueOf(activeGameMode.spacingChunks()));
            }
        }

        for (IslandImpl island : data.islands()) {
            if (island.identity().status() == IslandStatus.CREATING || island.identity().status() == IslandStatus.DELETING) {
                if (!syncBus.isDistributed() || island.meta().get(KEY_CREATION_NODE).filter(syncBus.nodeId()::equals).isPresent()) {
                    storage.deleteIslandCompletely(island, pendingForDeletion(island)).join();
                }
                continue;
            }
            bindIslandWrites(island);
            spatialIndex.index(island);
        }
        for (IslandImpl softDeleted : data.softDeletedIslands()) {
            bindIslandWrites(softDeleted);
            softDeletedIslands.put(softDeleted.id(), softDeleted);
        }
        if (activeGameMode != null) {
            SpiralSlotAllocator alloc = allocatorFor(activeGameMode.gameModeId());
            try {
                refreshAllocator(activeGameMode.gameModeId(), alloc);
            } catch (java.sql.SQLException ex) {
                throw new IllegalStateException("Failed to load slots for " + activeGameMode.gameModeId(), ex);
            }
        }
    }

    public void refreshAllocator(String gameMode, SpiralSlotAllocator allocator) throws java.sql.SQLException {
        var slots = storage.loadSlotAllocationStateSync(gameMode);
        allocator.initialize(slots.nextIndex(), slots.recycled(), slots.occupied());
    }

    void bindIslandWrites(IslandImpl island) {
        island.setMetaChangeHook(change -> {
            storage.queueMetaChange(change);
            placeholders.invalidateIsland(change.islandId(), null);
        });
        island.dirtyChunks().setChangeHook(() -> {
            if (island.identity().status() == IslandStatus.ACTIVE
                    || island.identity().status() == IslandStatus.SOFT_DELETED) {
                storage.queueDirtyChunksWrite(island);
            }
        });
    }

    PendingSlotClear pendingForDeletion(IslandImpl island) {
        island.meta().get(KEY_PENDING_BIOME_WORLDS).ifPresent(value ->
                value.lines().filter(name -> !name.isBlank()).forEach(island.dirtyChunks()::markBiomeDirty));
        markPastedChunksDirty(island, island.geometry().primaryWorld(), null);
        if (worldManager != null) {
            if (island.meta().get(KEY_NETHER_PASTED).orElse(false)) {
                worldManager.worldForGameMode(island.gameModeId(), World.Environment.NETHER)
                        .ifPresent(world -> markPastedChunksDirty(island, world, null));
            }
            if (island.meta().get(KEY_END_PASTED).orElse(false)) {
                worldManager.worldForGameMode(island.gameModeId(), World.Environment.THE_END)
                        .ifPresent(world -> markPastedChunksDirty(island, world, null));
            }
        }
        return pendingClear(island);
    }

    static PendingSlotClear pendingClear(IslandImpl island) {
        return new PendingSlotClear(island.dirtyChunks().serialize(), island.dirtyChunks().snapshotDirtyBiomeWorlds());
    }

    void journalPasteFootprint(IslandImpl island, String worldName) {
        var geo = island.geometry();
        int x0 = pasteDefaultsConfig.get().clipStructuresToIslandBounds()
                ? geo.minBlockX() >> 4 : GridMath.gridToSlotMinChunk(geo.gridX(), geo.spacingChunks());
        int z0 = pasteDefaultsConfig.get().clipStructuresToIslandBounds()
                ? geo.minBlockZ() >> 4 : GridMath.gridToSlotMinChunk(geo.gridZ(), geo.spacingChunks());
        int x1 = pasteDefaultsConfig.get().clipStructuresToIslandBounds()
                ? geo.maxBlockX() >> 4 : x0 + geo.spacingChunks() - 1;
        int z1 = pasteDefaultsConfig.get().clipStructuresToIslandBounds()
                ? geo.maxBlockZ() >> 4 : z0 + geo.spacingChunks() - 1;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                island.dirtyChunks().markDirty(worldName, x, z);
            }
        }
        island.dirtyChunks().markBiomeDirty(worldName);
    }

    private com.aether.sky.api.placeholder.PlaceholderRegistry placeholders =
            com.aether.sky.api.placeholder.PlaceholderRegistry.NOOP;

    public void setPlaceholderRegistry(com.aether.sky.api.placeholder.PlaceholderRegistry placeholders) {
        this.placeholders = placeholders;
    }

    void publishIslandUpdate(UUID islandId) {
        placeholders.invalidateIsland(islandId, null);
        syncBus.publishIslandUpdate(islandId);
    }

    void publishIslandDelete(UUID islandId) {
        placeholders.invalidateIsland(islandId, null);
        syncBus.publishIslandDelete(islandId);
    }

    void publishPermissionChange(UUID islandId) {
        placeholders.invalidateIsland(islandId, null);
        syncBus.publishPermissionChange(islandId);
    }

    public CompletableFuture<Boolean> reloadIslandFromStorage(UUID islandId) {
        return storage.readAsync(s -> storage.loadSingleIslandSync(islandId, permissionRegistry))
                .thenApply(loaded -> {
                    if (loaded == null || loaded.identity().status() == IslandStatus.DELETED) {
                        if (spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            spatialIndex.unindex(existingImpl);
                        }
                        softDeletedIslands.remove(islandId);
                        placeholders.invalidateIsland(islandId, null);
                        return false;
                    }
                    if (loaded.identity().status() == IslandStatus.SOFT_DELETED) {
                        if (spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            spatialIndex.unindex(existingImpl);
                        }
                        softDeletedIslands.put(islandId, loaded);
                        placeholders.invalidateIsland(islandId, null);
                        return true;
                    }
                    bindIslandWrites(loaded);
                    templateService.rebuildReverseLinks(loaded);
                    loaded.recompilePermissions(templateService::getInternal);
                    spatialIndex.index(loaded);
                    softDeletedIslands.remove(islandId);
                    placeholders.invalidateIsland(islandId, null);
                    return true;
                });
    }

    public SpiralSlotAllocator allocatorFor(String gameModeId) {
        return allocators.computeIfAbsent(gameModeId, k -> new SpiralSlotAllocator());
    }

    CoreConfig.FeedbackSection feedback() {
        CoreConfig.FeedbackSection s = feedbackConfig != null ? feedbackConfig.get() : null;
        return s != null ? s : CoreConfig.FeedbackSection.DEFAULTS;
    }

    void playPlayerFeedback(@Nullable UUID playerId, SoundSpec sound, ParticleSpec particle) {
        if (playerId == null || Bukkit.getServer() == null) {
            return;
        }
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        scheduler.runForEntity(p, () -> {
            if (!p.isOnline()) {
                return;
            }
            if (sound != null) {
                sound.play(p);
            }
            if (particle != null) {
                particle.spawn(p, p.getLocation());
            }
        }, null);
    }

    void recordAudit(UUID islandId, AuditAction action, @Nullable UUID actorId, @Nullable UUID targetId, String detail) {
        try {
            auditLogService.record(islandId, action, actorId, targetId, detail);
        } catch (Throwable ignored) {
        }
    }

    void traceOperationDenied(@Nullable UUID actorId, String operation, OperationResult<?> result) {
        if (actorId == null || result == null || result.success()) {
            return;
        }
        OperationDeniedTracer tracer = this.operationDeniedTracer;
        if (tracer == null || Bukkit.getServer() == null) {
            return;
        }
        Player player = Bukkit.getPlayer(actorId);
        if (player != null && player.isOnline()) {
            tracer.trace(player, operation, result);
        }
    }

    void traceOperationDenied(@Nullable Player actor, String operation, OperationResult<?> result) {
        if (actor == null || result == null || result.success()) {
            return;
        }
        OperationDeniedTracer tracer = this.operationDeniedTracer;
        if (tracer != null) {
            tracer.trace(actor, operation, result);
        }
    }

    void fireOperationFailed(
            UUID operationId,
            IslandOperationFailedEvent.OperationType type,
            @Nullable Island island,
            @Nullable UUID actorId,
            com.aether.extension.ErrorCode code,
            @Nullable Throwable cause,
            Map<String, Object> attributes
    ) {
        try {
            PaperRuntime.callEvent(new IslandOperationFailedEvent(
                    operationId, type, island, actorId, code, cause, attributes, PaperRuntime.isCurrentThreadAsync()));
        } catch (Throwable ignored) {
        }
    }

    CompletableFuture<PasteResult> pasteSchematic(
            Path schem,
            World world,
            int originX,
            int originY,
            int originZ,
            SchematicPasteOptions options
    ) {
        Optional<SchematicParser> parser = blueprintServiceSupplier.get().findParser(schem);
        if (parser.isPresent()) {
            return parser.get().paste(schem, world, originX, originY, originZ, options);
        }
        return worldEditSupplier.get().paste(schem, world, originX, originY, originZ, options);
    }

    SchematicPasteOptions buildPasteOptions(
            IslandImpl island,
            @Nullable SchematicPasteOptions overrideBase,
            @Nullable String bundleId,
            UUID actorId,
            @Nullable World world
    ) {
        CoreConfig.WorldEngineSection cfg = pasteDefaultsConfig.get();
        SchematicPasteOptions base = overrideBase != null ? overrideBase : SchematicPasteOptions.DEFAULT;
        String ownerName = resolveName(island.owner());
        String actorName = resolveName(actorId);
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("<owner>", ownerName);
        placeholders.put("[owner]", ownerName);
        placeholders.put("<player>", actorName);
        placeholders.put("[player]", actorName);
        placeholders.put("<island_id>", island.id().toString());
        if (bundleId != null && !bundleId.isBlank()) {
            placeholders.put("<bundle>", bundleId);
        }
        base = base.withSignPlaceholders(placeholders);
        if (cfg.clipStructuresToIslandBounds()) {
            var geometry = island.geometry();
            int minY = world != null ? world.getMinHeight() : Integer.MIN_VALUE;
            int maxY = world != null ? world.getMaxHeight() - 1 : Integer.MAX_VALUE;
            return base.withBounds(new SchematicPasteOptions.ClipBounds(
                    geometry.minBlockX(),
                    geometry.maxBlockX(),
                    minY,
                    maxY,
                    geometry.minBlockZ(),
                    geometry.maxBlockZ()
            ));
        }
        var geo = island.geometry();
        int minX = GridMath.gridToSlotMinChunk(geo.gridX(), geo.spacingChunks()) << 4;
        int minZ = GridMath.gridToSlotMinChunk(geo.gridZ(), geo.spacingChunks()) << 4;
        return base.withBounds(new SchematicPasteOptions.ClipBounds(minX, minX + geo.spacingChunks() * 16 - 1,
                world != null ? world.getMinHeight() : Integer.MIN_VALUE,
                world != null ? world.getMaxHeight() - 1 : Integer.MAX_VALUE,
                minZ, minZ + geo.spacingChunks() * 16 - 1));
    }

    void markPastedChunksDirty(IslandImpl island, String worldName, @Nullable PasteResult res) {
        island.dirtyChunks().markDirty(worldName, island.geometry().centerX() >> 4, island.geometry().centerZ() >> 4);
        if (res != null && !res.affectedChunks().isEmpty()) {
            for (long packed : res.affectedChunks()) {
                island.dirtyChunks().markDirty(worldName, (int) (packed >> 32), (int) packed);
            }
        }
    }

    public CompletableFuture<Void> clearRecycledSlotWorlds(GameModeAddon mode, int gridX, int gridZ,
                                                           PendingSlotClear pending) {
        if (pending.isClean()) {
            return CompletableFuture.completedFuture(null);
        }
        IslandImpl.DirtyChunksImpl dirty = new IslandImpl.DirtyChunksImpl();
        dirty.deserialize(pending.dirtyChunksBlob());
        pending.dirtyBiomeWorlds().forEach(dirty::markBiomeDirty);
        int spacing = mode.spacingChunks();
        int x0 = GridMath.gridToSlotMinChunk(gridX, spacing);
        int z0 = GridMath.gridToSlotMinChunk(gridZ, spacing);
        return clearWorlds(mode, worldEditSupplier.get(), dirty, dirty.dirtyWorldNames(),
                x0 << 4, ((x0 + spacing - 1) << 4) | 15, z0 << 4, ((z0 + spacing - 1) << 4) | 15);
    }

    CompletableFuture<Void> clearAllIslandWorlds(IslandImpl island, WorldEditEngine engine) {
        var geo = island.geometry();
        int spacing = geo.spacingChunks();
        int x0 = GridMath.gridToSlotMinChunk(geo.gridX(), spacing);
        int z0 = GridMath.gridToSlotMinChunk(geo.gridZ(), spacing);
        return clearWorlds(gameModeLookup.apply(island.gameModeId()), engine, island.dirtyChunks(),
                island.dirtyChunks().dirtyWorldNames(), x0 << 4, ((x0 + spacing - 1) << 4) | 15,
                z0 << 4, ((z0 + spacing - 1) << 4) | 15);
    }

    private CompletableFuture<Void> clearWorlds(@Nullable GameModeAddon mode, WorldEditEngine engine,
                                                IslandImpl.DirtyChunksImpl dirty, Set<String> worldNames,
                                                int minX, int maxX, int minZ, int maxZ) {
        Map<String, World> worlds = new LinkedHashMap<>();
        for (String name : worldNames) {
            World world = Bukkit.getWorld(name);
            if (world == null) {
                return CompletableFuture.failedFuture(new IllegalStateException("Island world is not loaded: " + name));
            }
            worlds.put(name, world);
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (var entry : worlds.entrySet()) {
            String name = entry.getKey();
            World world = entry.getValue();
            org.bukkit.block.Biome biome = null;
            if (dirty.isBiomeDirty(name)) {
                if (mode != null) {
                    var specs = new ArrayList<>(mode.extraWorldSpecs());
                    specs.add(mode.primaryWorldSpec());
                    biome = specs.stream().filter(spec -> name.equals(spec.worldName()))
                            .map(spec -> WorldManagerImpl.resolveBiome(spec.defaultBiome()))
                            .filter(Objects::nonNull).findFirst().orElse(null);
                }
                if (biome == null) {
                    biome = WorldManagerImpl.resolveBiome(switch (world.getEnvironment()) {
                        case NETHER -> "nether_wastes";
                        case THE_END -> "the_end";
                        default -> "plains";
                    });
                }
            }
            List<Long> chunks = dirty.snapshotDirtyChunks(name);
            futures.add(engine.clearRegion(world, minX, maxX, minZ, maxZ, new WorldEditEngine.ClearOptions(
                    chunks.isEmpty() && biome != null ? null : chunks, biome,
                    pasteDefaultsConfig.get().unloadIdleChunksAfterClear())));
        }
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    String resolveName(UUID playerId) {
        if (playerDataService != null) {
            return playerDataService.resolveName(playerId);
        }
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayer(playerId);
            if (online != null) {
                return online.getName();
            }
            OfflinePlayer offline = com.aether.runtime.PlayerIdentityCache.cachedOfflinePlayer(plugin, playerId);
            String name = offline != null ? offline.getName() : null;
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    void evacuateOnlinePlayersInside(IslandImpl island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isInsideIsland(player, island)) {
                evacuatePlayer(player);
            }
        }
    }

    void evacuateOrQueuePlayer(IslandImpl island, UUID targetId) {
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

    void queueOfflineEvacuation(IslandImpl island, UUID targetId) {
        if (Bukkit.getServer() == null || Bukkit.getPlayer(targetId) == null) {
            storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
        }
    }

    boolean isInsideIsland(Player player, IslandImpl island) {
        return spatialIndex.getIslandAt(player.getLocation())
                .map(i -> i.id().equals(island.id()))
                .orElse(false);
    }

    void evacuatePlayer(Player player) {
        if (teleportService != null) {
            teleportService.teleportToSpawn(player);
            return;
        }
        var loadedWorlds = Bukkit.getWorlds();
        if (!loadedWorlds.isEmpty()) {
            Location spawn = loadedWorlds.getFirst().getSpawnLocation();
            scheduler.runForEntity(player, () -> {
                if (player.isOnline()) {
                    player.setFallDistance(0f);
                    player.teleportAsync(spawn);
                }
            }, null);
        }
    }

    void applyClearPolicyToTeam(IslandImpl island, CoreConfig.ClearPolicy policy) {
        applyClearPolicy(island.owner(), policy);
        for (IslandMember member : island.membership().members()) {
            applyClearPolicy(member.playerId(), policy);
        }
    }

    void applyClearPolicy(UUID playerId, CoreConfig.ClearPolicy policy) {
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
        scheduler.runForEntity(online, () -> {
            if (online.isOnline()) {
                applyClearToOnlinePlayer(online, policy);
            }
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

    static String nonBlankOr(@Nullable String candidate, String fallback) {
        return candidate != null && !candidate.isBlank() ? candidate : fallback;
    }

    static IslandImpl requireImpl(Island island) {
        if (island instanceof IslandImpl impl) {
            return impl;
        }
        throw new IllegalArgumentException("Unsupported Island implementation: " + island.getClass().getName());
    }
}
