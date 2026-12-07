package com.aether.sky.core.island;

import com.aether.extension.OperationResult;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.event.IslandHomeChangeEvent;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.core.economy.CoreEconomyChargeListener;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.event.IslandPreSizeChangeEvent;
import com.aether.sky.api.event.IslandSizeChangeEvent;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.SizeBounds;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Pure core {@link IslandGeometryService} managing homes, chunk-aligned borders, lazy dimension pasting,
 * identity labels, and activity tracking with zero economy/blueprint/biome hardcoding.
 */
public final class IslandGeometryServiceImpl implements IslandGeometryService {

    private final IslandCoreState state;
    private final Set<UUID> resizing = ConcurrentHashMap.newKeySet();

    public IslandGeometryServiceImpl(IslandCoreState state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    @Override
    public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId, boolean adminBypass) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        UUID opId = UUID.randomUUID();
        Optional<IslandPoint> prevHome = impl.geometry().home(name);
        if (!adminBypass && prevHome.isEmpty()
                && !"default".equalsIgnoreCase(name) && !"visit".equalsIgnoreCase(name)) {
            GameModeAddon gm = state.gameModeLookup.apply(impl.gameModeId());
            int defaultMaxHomes = gm != null ? gm.maxHomes() : 0;
            Player quotaTarget = null;
            if (Bukkit.getServer() != null) {
                quotaTarget = actorId != null ? Bukkit.getPlayer(actorId) : Bukkit.getPlayer(impl.owner());
                if (quotaTarget == null) {
                    quotaTarget = Bukkit.getPlayer(impl.owner());
                }
            }
            int maxHomes = quotaTarget != null && quotaTarget.hasPermission(SkyPermissions.BYPASS_LIMITS)
                    ? 0
                    : state.quotaResolver.resolveQuota(quotaTarget, impl, impl.gameModeId(), "homes", defaultMaxHomes);
            long countedHomes = impl.geometry().homes().keySet().stream()
                    .filter(k -> !"visit".equalsIgnoreCase(k))
                    .count();
            if (maxHomes > 0 && countedHomes >= maxHomes) {
                OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.MAX_HOMES_REACHED,
                        Map.of("max", String.valueOf(maxHomes)));
                state.traceOperationDenied(actorId != null ? actorId : impl.owner(), "sethome", fail);
                return CompletableFuture.failedFuture(new IslandOperationException(fail));
            }
        }
        IslandPreHomeSetEvent pre = new IslandPreHomeSetEvent(
                opId, impl, name, point, actorId, adminBypass, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            if (pre.attributes().containsKey(CoreEconomyChargeListener.ATTR_RECEIPT)) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_HOME,
                        impl, actorId, pre.errorCode() != null ? pre.errorCode() : SkyErrorCodes.CANCELLED, null, pre.attributes());
            }
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(actorId != null ? actorId : impl.owner(), "sethome", cancelled);
            return CompletableFuture.failedFuture(new IslandOperationException(cancelled));
        }

        IslandPoint effectivePoint = pre.point();
        impl.geometry().putHome(name, effectivePoint);
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.SET, name, effectivePoint, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.updateHomes(impl.id(), impl.geometry().homes()).whenComplete((v, err) -> {
            if (err != null) {
                if (prevHome.isPresent()) {
                    impl.geometry().putHome(name, prevHome.get());
                } else {
                    impl.geometry().removeHome(name);
                }
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_HOME,
                        impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.INTERNAL_ERROR, err, pre.attributes());
            } else {
                state.publishIslandUpdate(impl.id());
            }
        });
    }

    @Override
    public CompletableFuture<Boolean> deleteHome(Island island, String name) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if ("default".equalsIgnoreCase(name)) {
            return CompletableFuture.completedFuture(false);
        }
        boolean removed = impl.geometry().removeHome(name);
        if (!removed) {
            return CompletableFuture.completedFuture(false);
        }
        state.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.DELETE, name, null, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    @Override
    public CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if ("default".equalsIgnoreCase(oldName) || newName == null || newName.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        IslandPoint existing = impl.geometry().home(oldName).orElse(null);
        if (existing == null || impl.geometry().home(newName).isPresent()) {
            return CompletableFuture.completedFuture(false);
        }
        impl.geometry().removeHome(oldName);
        impl.geometry().putHome(newName, existing);
        state.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RENAME, newName, existing, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    @Override
    public CompletableFuture<Void> resetHomesToDefault(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        impl.geometry().clearHomes();
        IslandPoint defPt = IslandPoint.of(
                impl.geometry().primaryWorld(),
                impl.geometry().centerX() + 0.5,
                impl.geometry().centerY() + 1.0,
                impl.geometry().centerZ() + 0.5
        );
        impl.geometry().putHome("default", defPt);
        state.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RESET, "default", defPt, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.updateHomes(impl.id(), impl.geometry().homes());
    }

    @Override
    public CompletableFuture<Void> setSizeChunks(Island island, int newSizeChunks, @Nullable UUID actorId, boolean adminBypass) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        return resize(impl, () -> changeSize(impl, newSizeChunks, actorId, adminBypass));
    }

    private CompletableFuture<Void> changeSize(IslandImpl impl, int newSizeChunks, @Nullable UUID actorId, boolean adminBypass) {
        int oldSizeChunks = impl.geometry().sizeChunks();
        int oldMaxSizeChunks = impl.geometry().maxSizeChunks();
        SizeBounds bounds = sizeBounds(impl);
        if (!bounds.contains(newSizeChunks)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "SIZE_OUT_OF_RANGE:" + bounds.minChunks() + ":" + bounds.maxChunks()));
        }
        var protection = newSizeChunks > oldSizeChunks
                ? state.persistentChunks(state.gameModeLookup.apply(impl.gameModeId()), adminBypass)
                : CompletableFuture.completedFuture(com.aether.sky.core.world.PersistentChunkGuard.Snapshot.EMPTY);
        return protection.thenCompose(snapshot -> {
            if (snapshot.blocksExpansion(impl.geometry(), newSizeChunks)) {
                return CompletableFuture.failedFuture(new IslandOperationException(
                        OperationResult.fail(SkyErrorCodes.PERSISTENT_CHUNK_PROTECTED)));
            }
            return applySizeChange(impl, newSizeChunks, actorId, adminBypass, oldSizeChunks, oldMaxSizeChunks,
                    bounds, snapshot);
        });
    }

    private CompletableFuture<Void> applySizeChange(IslandImpl impl, int newSizeChunks, @Nullable UUID actorId,
                                                     boolean adminBypass, int oldSizeChunks, int oldMaxSizeChunks,
                                                     SizeBounds bounds,
                                                     com.aether.sky.core.world.PersistentChunkGuard.Snapshot snapshot) {
        UUID opId = UUID.randomUUID();
        IslandPreSizeChangeEvent pre = new IslandPreSizeChangeEvent(
                opId, impl, oldSizeChunks, newSizeChunks, actorId, adminBypass, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            if (pre.attributes().containsKey(CoreEconomyChargeListener.ATTR_RECEIPT)) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_SIZE,
                        impl, actorId, pre.errorCode() != null ? pre.errorCode() : SkyErrorCodes.CANCELLED, null, pre.attributes());
            }
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(actorId != null ? actorId : impl.owner(), "set-size", cancelled);
            return CompletableFuture.failedFuture(new IslandOperationException(cancelled));
        }
        int resolvedSize = pre.attribute(CoreEconomyChargeListener.ATTR_PRICED_SIZE, Integer.class)
                .orElse(pre.newSizeChunks());
        if (!bounds.contains(resolvedSize)) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_SIZE,
                    impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.SIZE_OUT_OF_RANGE,
                    null, pre.attributes());
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "SIZE_OUT_OF_RANGE:" + bounds.minChunks() + ":" + bounds.maxChunks()));
        }

        if (snapshot.blocksExpansion(impl.geometry(), resolvedSize)) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_SIZE, impl,
                    actorId != null ? actorId : impl.owner(), SkyErrorCodes.PERSISTENT_CHUNK_PROTECTED, null, pre.attributes());
            return CompletableFuture.failedFuture(new IslandOperationException(
                    OperationResult.fail(SkyErrorCodes.PERSISTENT_CHUNK_PROTECTED)));
        }
        IslandSizeChangeEvent changeEvent = new IslandSizeChangeEvent(
                impl, oldSizeChunks, resolvedSize, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(changeEvent);
        if (changeEvent.isCancelled()) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_SIZE,
                    impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.CANCELLED,
                    null, pre.attributes());
            return CompletableFuture.completedFuture(null);
        }
        boolean raisedMax = resolvedSize > oldMaxSizeChunks;
        if (raisedMax) {
            impl.geometry().setMaxSizeChunks(resolvedSize);
        }
        impl.geometry().setSizeChunks(resolvedSize);
        state.spatialIndex.notifyGeometryChanged(impl);
        if (state.sizeChangedHook != null) {
            state.sizeChangedHook.accept(impl);
        }
        CompletableFuture<Void> persist = raisedMax
                ? state.storage.updateSizes(impl.id(), impl.geometry().sizeChunks(), impl.geometry().maxSizeChunks())
                : state.storage.updateSizeChunks(impl.id(), impl.geometry().sizeChunks());
        return persist
                .whenComplete((v, err) -> {
                    if (err != null) {
                        if (raisedMax) {
                            impl.geometry().setMaxSizeChunks(oldMaxSizeChunks);
                        }
                        impl.geometry().setSizeChunks(oldSizeChunks);
                        state.spatialIndex.notifyGeometryChanged(impl);
                        if (state.sizeChangedHook != null) {
                            state.sizeChangedHook.accept(impl);
                        }
                        state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_SIZE,
                                impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.INTERNAL_ERROR,
                                err, pre.attributes());
                    } else {
                        state.publishIslandUpdate(impl.id());
                        if (!adminBypass || actorId != null) {
                            CoreConfig.FeedbackSection fb = state.feedback();
                            state.playPlayerFeedback(actorId != null ? actorId : impl.owner(),
                                    fb.sizeChangeSound(), fb.sizeChangeParticle());
                        }
                    }
                });
    }

    @Override
    public SizeBounds sizeBounds(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        GameModeAddon gm = state.gameModeLookup.apply(impl.gameModeId());
        int min = gm != null ? gm.minSizeChunks() : 1;
        int initial = gm != null ? gm.defaultSizeChunks() : impl.geometry().sizeChunks();
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int max = impl.geometry().maxSizeChunks();
        int effectiveMax = state.quotaResolver.resolveQuota(ownerPlayer, impl, impl.gameModeId(), "size", max);
        return SizeBounds.resolve(min, initial, effectiveMax, impl.geometry().spacingChunks());
    }

    @Override
    public CompletableFuture<Void> setMaxSizeChunks(Island island, int newMaxSizeChunks) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int cap = impl.geometry().spacingChunks();
        if (newMaxSizeChunks < 1 || newMaxSizeChunks > cap) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("SIZE_OUT_OF_RANGE:1:" + cap));
        }
        return resize(impl, () -> {
            int size = Math.min(impl.geometry().sizeChunks(), newMaxSizeChunks);
            return state.storage.updateSizes(impl.id(), size, newMaxSizeChunks).thenRun(() -> {
                impl.geometry().setMaxSizeChunks(newMaxSizeChunks);
                state.spatialIndex.notifyGeometryChanged(impl);
                if (state.sizeChangedHook != null) {
                    state.sizeChangedHook.accept(impl);
                }
                state.publishIslandUpdate(impl.id());
            });
        });
    }

    private CompletableFuture<Void> resize(IslandImpl island, Supplier<CompletableFuture<Void>> operation) {
        UUID id = island.id();
        if (!resizing.add(id)) {
            return CompletableFuture.failedFuture(new IllegalStateException("SIZE_CHANGE_IN_PROGRESS"));
        }
        try {
            return operation.get().whenComplete((result, error) -> resizing.remove(id)).copy();
        } catch (RuntimeException | Error failure) {
            resizing.remove(id);
            throw failure;
        }
    }

    @Override
    public CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment) {
        if (environment == World.Environment.NORMAL) {
            return CompletableFuture.completedFuture(null);
        }
        IslandImpl impl = IslandCoreState.requireImpl(island);
        IslandMetaKey<Boolean> flagKey = environment == World.Environment.NETHER
                ? IslandCoreState.KEY_NETHER_PASTED : IslandCoreState.KEY_END_PASTED;
        if (impl.meta().get(flagKey).orElse(false)) {
            return CompletableFuture.completedFuture(null);
        }
        GameModeAddon gm = state.gameModeLookup.apply(impl.gameModeId());
        if (gm == null || !gm.supportsBlueprints() || state.worldManager == null) {
            return CompletableFuture.completedFuture(null);
        }
        String targetWorldName = state.worldManager.worldForGameMode(gm.gameModeId(), environment).orElse(null);
        if (targetWorldName == null) {
            return CompletableFuture.completedFuture(null);
        }
        World targetWorld = Bukkit.getWorld(targetWorldName);
        String bundleId = impl.meta().get(com.aether.sky.api.island.IslandLifecycleService.KEY_BUNDLE_ID).orElse(null);
        Path schem = gm.resolveSchematic(bundleId, environment);
        if (targetWorld == null || schem == null || !Files.exists(schem)) {
            return CompletableFuture.completedFuture(null);
        }
        String flightKey = impl.id() + ":" + environment.name();
        CompletableFuture<Void> created = new CompletableFuture<>();
        synchronized (impl) {
            if (impl.identity().status() != IslandStatus.ACTIVE) {
                return CompletableFuture.failedFuture(new IllegalStateException("Island is not active"));
            }
            CompletableFuture<Void> existing = state.dimensionPasteInFlight.putIfAbsent(flightKey, created);
            if (existing != null) {
                return existing;
            }
        }
        try {
            int targetY = Math.max(targetWorld.getMinHeight() + 16,
                    Math.min(targetWorld.getMaxHeight() - 32, impl.geometry().centerY()));
            SchematicPasteOptions opts = state.buildPasteOptions(impl, null, bundleId, impl.owner(), targetWorld);
            state.journalPasteFootprint(impl, targetWorldName);
            state.pasteSchematic(schem, targetWorld, impl.geometry().centerX(), targetY, impl.geometry().centerZ(), opts)
                    .thenAccept(res -> {
                        state.markPastedChunksDirty(impl, targetWorldName, res);
                        impl.meta().set(flagKey, true);
                        state.storage.queueDirtyChunksWrite(impl);
                        if (Bukkit.getServer() != null) {
                            IslandPoint pasteOrigin = IslandPoint.of(targetWorldName,
                                    impl.geometry().centerX(), targetY, impl.geometry().centerZ());
                            PaperRuntime.callEventAsync(state.plugin, () -> new IslandSchematicPasteEvent(
                                    impl, schem, bundleId, environment, pasteOrigin, res, true));
                        }
                    })
                    .whenComplete((v, err) -> {
                        state.dimensionPasteInFlight.remove(flightKey, created);
                        if (err != null) {
                            created.completeExceptionally(err);
                        } else {
                            created.complete(null);
                        }
                    });
        } catch (Throwable ex) {
            state.dimensionPasteInFlight.remove(flightKey, created);
            created.completeExceptionally(ex);
        }
        return created;
    }

    @Override
    public CompletableFuture<Void> setName(Island island, @Nullable String name) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        String sanitized = name != null && !name.isBlank() ? name.trim() : null;
        impl.identity().setName(sanitized);
        state.publishIslandUpdate(impl.id());
        return state.storage.updateIslandIdentityMeta(
                impl.id(), sanitized, impl.identity().description(),
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    @Override
    public CompletableFuture<Void> setDescription(Island island, @Nullable String description) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        String sanitized = description != null && !description.isBlank() ? description.trim() : null;
        impl.identity().setDescription(sanitized);
        state.publishIslandUpdate(impl.id());
        return state.storage.updateIslandIdentityMeta(
                impl.id(), impl.identity().name(), sanitized,
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    @Override
    public void touchActivity(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        Instant now = Instant.now();
        impl.identity().setLastActiveAt(now);
        long nowMs = now.toEpochMilli();
        Long prev = state.lastActivityWriteMs.get(impl.id());
        if (prev == null || nowMs - prev >= IslandCoreState.ACTIVITY_PERSIST_THROTTLE_MS) {
            state.lastActivityWriteMs.put(impl.id(), nowMs);
            state.storage.updateIslandIdentityMeta(
                    impl.id(), impl.identity().name(), impl.identity().description(),
                    now, impl.identity().deletedAt());
        }
    }
}
