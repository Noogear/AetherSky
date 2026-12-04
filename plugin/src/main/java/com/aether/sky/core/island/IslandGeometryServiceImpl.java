package com.aether.sky.core.island;

import com.aether.extension.OperationResult;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.event.IslandBiomeChangeEvent;
import com.aether.sky.api.event.IslandHomeChangeEvent;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.event.IslandPreBiomeChangeEvent;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.event.IslandPreRadiusChangeEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Pure core {@link IslandGeometryService} managing homes, protection radii, biomes, lazy dimension pasting,
 * identity labels, and activity tracking with zero economy/blueprint hardcoding.
 */
public final class IslandGeometryServiceImpl implements IslandGeometryService {

    private final IslandCoreState state;

    public IslandGeometryServiceImpl(IslandCoreState state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    @Override
    public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        UUID opId = UUID.randomUUID();
        Optional<IslandPoint> prevHome = impl.geometry().home(name);
        IslandPreHomeSetEvent pre = new IslandPreHomeSetEvent(
                opId, impl, name, point, actorId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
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
                state.syncBus.publishIslandUpdate(impl.id());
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
        state.syncBus.publishIslandUpdate(impl.id());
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
        state.syncBus.publishIslandUpdate(impl.id());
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
        state.syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RESET, "default", defPt, PaperRuntime.isCurrentThreadAsync()));
        return state.storage.updateHomes(impl.id(), impl.geometry().homes());
    }

    @Override
    public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int oldRadius = impl.geometry().protectionRadius();
        RadiusBounds bounds = radiusBounds(impl);
        if (!bounds.contains(newRadius)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "RADIUS_OUT_OF_RANGE:" + bounds.min() + ":" + bounds.max()));
        }
        UUID opId = UUID.randomUUID();
        IslandPreRadiusChangeEvent pre = new IslandPreRadiusChangeEvent(
                opId, impl, oldRadius, newRadius, actorId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(actorId != null ? actorId : impl.owner(), "set-radius", cancelled);
            return CompletableFuture.failedFuture(new IslandOperationException(cancelled));
        }
        int resolvedRadius = pre.newRadius();
        if (!bounds.contains(resolvedRadius)) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_RADIUS,
                    impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.RADIUS_OUT_OF_RANGE,
                    null, pre.attributes());
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "RADIUS_OUT_OF_RANGE:" + bounds.min() + ":" + bounds.max()));
        }

        IslandRadiusChangeEvent changeEvent = new IslandRadiusChangeEvent(
                impl, oldRadius, resolvedRadius, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(changeEvent);
        if (changeEvent.isCancelled()) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_RADIUS,
                    impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.CANCELLED,
                    null, pre.attributes());
            return CompletableFuture.completedFuture(null);
        }
        resolvedRadius = changeEvent.newRadius();
        if (!bounds.contains(resolvedRadius)) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_RADIUS,
                    impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.RADIUS_OUT_OF_RANGE,
                    null, pre.attributes());
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "RADIUS_OUT_OF_RANGE:" + bounds.min() + ":" + bounds.max()));
        }

        impl.geometry().setProtectionRadius(resolvedRadius);
        if (state.radiusChangedHook != null) {
            state.radiusChangedHook.accept(impl);
        }
        return state.storage.updateProtectionRadius(impl.id(), impl.geometry().protectionRadius())
                .whenComplete((v, err) -> {
                    if (err != null) {
                        impl.geometry().setProtectionRadius(oldRadius);
                        if (state.radiusChangedHook != null) {
                            state.radiusChangedHook.accept(impl);
                        }
                        state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_RADIUS,
                                impl, actorId != null ? actorId : impl.owner(), SkyErrorCodes.INTERNAL_ERROR,
                                err, pre.attributes());
                    } else {
                        state.syncBus.publishIslandUpdate(impl.id());
                        CoreConfig.FeedbackSection fb = state.feedback();
                        state.playPlayerFeedback(actorId != null ? actorId : impl.owner(),
                                fb.radiusChangeSound(), fb.radiusChangeParticle());
                    }
                });
    }

    @Override
    public RadiusBounds radiusBounds(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        GameModeAddon gm = state.gameModeLookup.apply(impl.gameModeId());
        int min = gm != null ? gm.minProtectionRadius() : 1;
        int initial = gm != null ? gm.defaultProtectionRadius() : impl.geometry().protectionRadius();
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int effectiveMax = state.quotaResolver.resolveQuota(ownerPlayer, impl, "radius", impl.geometry().maxRadius());
        return RadiusBounds.resolve(min, initial, effectiveMax, impl.geometry().spacing());
    }

    @Override
    public CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int cap = RadiusBounds.spacingCap(impl.geometry().spacing());
        if (newMaxRadius < 1 || newMaxRadius > cap) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("RADIUS_OUT_OF_RANGE:1:" + cap));
        }
        impl.geometry().setMaxRadius(newMaxRadius);
        if (state.radiusChangedHook != null) {
            state.radiusChangedHook.accept(impl);
        }
        state.syncBus.publishIslandUpdate(impl.id());
        return state.storage.updateRadii(impl.id(), impl.geometry().protectionRadius(), impl.geometry().maxRadius());
    }

    @Override
    public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment, @Nullable UUID actorId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        String worldName = (environment == World.Environment.NORMAL || state.worldManager == null)
                ? impl.geometry().primaryWorld()
                : state.worldManager.worldForGameMode(impl.gameModeId(), environment).orElse(null);
        if (worldName == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Dimension world not configured: " + environment));
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("World not loaded: " + worldName));
        }
        UUID effectiveActor = actorId != null ? actorId : impl.owner();
        UUID opId = UUID.randomUUID();
        IslandPreBiomeChangeEvent pre = new IslandPreBiomeChangeEvent(
                opId, impl, biome, environment, effectiveActor, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(effectiveActor, "set-biome", cancelled);
            return CompletableFuture.failedFuture(new IslandOperationException(cancelled));
        }
        Biome effectiveBiome = pre.biome();
        IslandBiomeChangeEvent biomeEvent = new IslandBiomeChangeEvent(
                impl, effectiveBiome, effectiveActor, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(biomeEvent);
        if (biomeEvent.isCancelled()) {
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_BIOME,
                    impl, effectiveActor, SkyErrorCodes.CANCELLED, null, pre.attributes());
            return CompletableFuture.completedFuture(null);
        }
        return state.worldEditSupplier.get().setBiome(
                world,
                impl.geometry().minBlockX(), impl.geometry().maxBlockX(),
                impl.geometry().minBlockZ(), impl.geometry().maxBlockZ(),
                effectiveBiome
        ).whenComplete((v, err) -> {
            if (err != null) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.SET_BIOME,
                        impl, effectiveActor, SkyErrorCodes.INTERNAL_ERROR, err, pre.attributes());
            } else {
                state.recordAudit(impl.id(), AuditAction.BIOME_CHANGE, effectiveActor, null, effectiveBiome.key().value());
                CoreConfig.FeedbackSection fb = state.feedback();
                state.playPlayerFeedback(effectiveActor, fb.biomeChangeSound(), fb.biomeChangeParticle());
            }
        });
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
        CompletableFuture<Void> existing = state.dimensionPasteInFlight.putIfAbsent(flightKey, created);
        if (existing != null) {
            return existing;
        }
        try {
            int targetY = Math.max(targetWorld.getMinHeight() + 16,
                    Math.min(targetWorld.getMaxHeight() - 32, impl.geometry().centerY()));
            SchematicPasteOptions opts = state.buildPasteOptions(impl, null, bundleId, impl.owner(), targetWorld);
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
        state.syncBus.publishIslandUpdate(impl.id());
        return state.storage.updateIslandIdentityMeta(
                impl.id(), sanitized, impl.identity().description(),
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    @Override
    public CompletableFuture<Void> setDescription(Island island, @Nullable String description) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        String sanitized = description != null && !description.isBlank() ? description.trim() : null;
        impl.identity().setDescription(sanitized);
        state.syncBus.publishIslandUpdate(impl.id());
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
