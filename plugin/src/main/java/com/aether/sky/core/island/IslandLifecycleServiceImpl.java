package com.aether.sky.core.island;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.extension.OperationResult;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.core.economy.CoreEconomyChargeListener;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreDeleteEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandGeometryService;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import com.aether.sky.core.permission.TriStateBitSet;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Pure core {@link IslandLifecycleService} state machine.
 * <p>
 * Economy charging/refunding, blueprint permission/usage gating, and reset limits are decoupled
 * via {@code Pre*} events (with structured {@code deniedBySource}/{@code ErrorCode} attribution),
 * {@code Post*} events, and {@link IslandOperationFailedEvent} rollback hooks.
 */
public final class IslandLifecycleServiceImpl implements IslandLifecycleService {

    private final IslandCoreState state;
    private final IslandGeometryService geometryService;

    public IslandLifecycleServiceImpl(IslandCoreState state, IslandGeometryService geometryService) {
        this.state = Objects.requireNonNull(state, "state");
        this.geometryService = Objects.requireNonNull(geometryService, "geometryService");
    }

    @Override
    public CompletableFuture<OperationResult<Island>> createIsland(IslandCreateRequest request) {
        Objects.requireNonNull(request, "request");
        UUID ownerId = request.ownerId();
        GameModeAddon gameMode = request.gameMode();

        if (state.spatialIndex.getIslandByMember(ownerId, gameMode.gameModeId()).isPresent()) {
            OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.ALREADY_HAS_ISLAND);
            state.traceOperationDenied(ownerId, "create", res);
            return CompletableFuture.completedFuture(res);
        }
        CoreConfig.IslandDefaultsSection defaults = state.islandDefaults.get();
        int maxIslands = defaults.maxIslandsPerGameMode();
        if (maxIslands > 0) {
            long currentCount = state.spatialIndex.allActiveIslands().stream()
                    .filter(i -> i.gameModeId().equals(gameMode.gameModeId()))
                    .count();
            if (currentCount >= maxIslands) {
                OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.MAX_ISLANDS_REACHED,
                        Map.of("max", String.valueOf(maxIslands)));
                state.traceOperationDenied(ownerId, "create", res);
                return CompletableFuture.completedFuture(res);
            }
        }
        int createCooldownSec = gameMode.createCooldownSeconds();
        if (!request.adminBypass() && createCooldownSec > 0 && !hasCooldownBypass(ownerId)) {
            long remaining = state.cooldowns().remainingSeconds(ownerId, cooldownKey(gameMode.gameModeId(), "create"));
            if (remaining > 0L) {
                OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.COOLDOWN_ACTIVE,
                        Map.of("seconds", String.valueOf(remaining), "action", "create"));
                state.traceOperationDenied(ownerId, "create", res);
                return CompletableFuture.completedFuture(res);
            }
        }

        UUID opId = UUID.randomUUID();
        IslandPreCreateEvent pre = new IslandPreCreateEvent(
                opId, ownerId, gameMode, request.blueprintKey(), request.schematicPath(),
                request.adminBypass(), request.attributes(), PaperRuntime.isCurrentThreadAsync());
        if (request.centerYOverride() != null) {
            pre.setCenterYOverride(request.centerYOverride());
        }
        if (request.initialRadiusOverride() != null) {
            pre.setInitialRadiusOverride(request.initialRadiusOverride());
        }
        if (request.maxRadiusOverride() != null) {
            pre.setMaxRadiusOverride(request.maxRadiusOverride());
        }
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            if (pre.attributes().containsKey(CoreEconomyChargeListener.ATTR_RECEIPT)) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.CREATE,
                        null, ownerId, pre.errorCode() != null ? pre.errorCode() : SkyErrorCodes.CANCELLED, null, pre.attributes());
            }
            OperationResult<Island> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(ownerId, "create", cancelled);
            return CompletableFuture.completedFuture(cancelled);
        }

        String worldName = gameMode.primaryWorldSpec().worldName();
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            OperationResult<Island> fail = OperationResult.fail(SkyErrorCodes.WORLD_NOT_LOADED,
                    Map.of("world", worldName));
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.CREATE,
                    null, ownerId, SkyErrorCodes.WORLD_NOT_LOADED,
                    new IllegalStateException("Island world '" + worldName + "' is not loaded."),
                    pre.attributes());
            state.traceOperationDenied(ownerId, "create", fail);
            return CompletableFuture.completedFuture(fail);
        }

        Path resolvedSchem = pre.schematicPath() != null
                ? pre.schematicPath()
                : (gameMode.supportsBlueprints() ? gameMode.defaultSchematic() : null);
        int initRadius = pre.initialRadiusOverride() != null && pre.initialRadiusOverride() > 0
                ? pre.initialRadiusOverride()
                : gameMode.defaultProtectionRadius();
        int maxRadius = pre.maxRadiusOverride() != null && pre.maxRadiusOverride() > 0
                ? pre.maxRadiusOverride()
                : gameMode.maxProtectionRadius();
        RadiusBounds radiusPolicy = RadiusBounds.resolve(
                gameMode.minProtectionRadius(), initRadius, maxRadius, gameMode.islandSpacing());

        SpiralSlotAllocator allocator = state.allocatorFor(gameMode.gameModeId());
        AtomicBoolean permitAcquired = new AtomicBoolean(false);
        AtomicBoolean permitReleased = new AtomicBoolean(false);
        Runnable releasePermit = () -> {
            if (permitAcquired.get() && permitReleased.compareAndSet(false, true)) {
                state.creationLimiter.release();
            }
        };

        return CompletableFuture.supplyAsync(() -> {
            state.creationLimiter.acquireUninterruptibly();
            permitAcquired.set(true);
            SpiralSlotAllocator.ClaimedSlot slot = null;
            IslandImpl island = null;
            boolean indexed = false;
            String clusterLockKey = "slot:" + gameMode.gameModeId();
            boolean clusterLockHeld = false;
            try {
                if (state.syncBus.isDistributed()) {
                    boolean acquired = ClusterLockCoordinator.acquireWithRetry(
                            state.syncBus, clusterLockKey, Duration.ofSeconds(15), 5, 150L).join();
                    if (!acquired) {
                        throw new IllegalStateException("CLUSTER_LOCK_BUSY:" + clusterLockKey);
                    }
                    clusterLockHeld = true;
                }
                slot = allocator.claimNext();
                int spacing = gameMode.islandSpacing();
                int centerX = GridMath.gridToCenterBlock(slot.gridX(), spacing);
                int centerY = pre.centerYOverride() != null
                        ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, pre.centerYOverride()))
                        : (gameMode.defaultIslandY() != Integer.MIN_VALUE
                                ? gameMode.defaultIslandY()
                                : defaults.defaultCenterY());
                int centerZ = GridMath.gridToCenterBlock(slot.gridZ(), spacing);

                IslandImpl createdIsland = new IslandImpl(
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
                        state.permissionRegistry
                );
                island = createdIsland;
                island.setMetaChangeHook(state.storage::queueMetaChange);
                if (pre.bundleId() != null && !pre.bundleId().isBlank()) {
                    island.meta().set(KEY_BUNDLE_ID, pre.bundleId());
                }
                island.geometry().putHome("default", IslandPoint.of(worldName, centerX + 0.5, centerY + 1.0, centerZ + 0.5));

                attachDefaultRolesAndTemplates(createdIsland, defaults);
                state.storage.insertIsland(island, allocator.currentNextIndex(), slot.recycled()).join();
                if (clusterLockHeld) {
                    clusterLockHeld = false;
                    state.syncBus.releaseLock(clusterLockKey);
                }
                state.spatialIndex.index(island);
                indexed = true;
                return new Object[]{island, slot};
            } catch (Throwable ex) {
                if (clusterLockHeld) {
                    clusterLockHeld = false;
                    state.syncBus.releaseLock(clusterLockKey);
                }
                releasePermit.run();
                if (indexed && island != null) {
                    state.spatialIndex.unindex(island);
                }
                if (slot != null) {
                    allocator.releaseSlot(slot.spiralIndex(), slot.gridX(), slot.gridZ());
                }
                var code = ex.getMessage() != null && ex.getMessage().startsWith("CLUSTER_LOCK_BUSY")
                        ? SkyErrorCodes.CLUSTER_LOCK_BUSY
                        : SkyErrorCodes.INTERNAL_ERROR;
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.CREATE,
                        island, ownerId, code, ex, pre.attributes());
                if (state.plugin != null && state.plugin.getComponentLogger() != null) {
                    state.plugin.getComponentLogger().error("Island creation failed during allocation/persistence for owner {}", ownerId, ex);
                }
                return OperationResult.<Island>fail(code, null,
                        Map.of("detail", String.valueOf(ex.getMessage())), null);
            }
        }, state.executors.io()).thenCompose(stepResult -> {
            if (stepResult instanceof OperationResult<?> failRes) {
                @SuppressWarnings("unchecked")
                OperationResult<Island> typed = (OperationResult<Island>) failRes;
                return CompletableFuture.completedFuture(typed);
            }
            Object[] pair = (Object[]) stepResult;
            IslandImpl island = (IslandImpl) pair[0];
            SpiralSlotAllocator.ClaimedSlot slot = (SpiralSlotAllocator.ClaimedSlot) pair[1];

            if (!gameMode.supportsBlueprints() || resolvedSchem == null) {
                releasePermit.run();
                return finishIslandCreate(opId, island, gameMode, ownerId, world, null, null, pre, defaults);
            }
            CompletableFuture<PasteResult> pasteFuture;
            try {
                SchematicPasteOptions overrideOpts = pre.attribute(ATTR_PASTE_OPTIONS, SchematicPasteOptions.class).orElse(null);
                SchematicPasteOptions pasteOpts = state.buildPasteOptions(island, overrideOpts, pre.bundleId(), ownerId, world);
                pasteFuture = state.pasteSchematic(
                        resolvedSchem, world,
                        island.geometry().centerX(), island.geometry().centerY(), island.geometry().centerZ(),
                        pasteOpts);
            } catch (Throwable syncErr) {
                pasteFuture = CompletableFuture.failedFuture(syncErr);
            }
            return pasteFuture.handle((res, err) -> {
                releasePermit.run();
                if (err != null) {
                    state.spatialIndex.unindex(island);
                    allocator.releaseSlot(slot.spiralIndex(), slot.gridX(), slot.gridZ());
                    state.storage.deleteIslandCompletely(island, slot.recycled());
                    state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.CREATE,
                            island, ownerId, SkyErrorCodes.PASTE_FAILED, err, pre.attributes());
                    return OperationResult.<Island>fail(SkyErrorCodes.PASTE_FAILED, null,
                            Map.of("detail", String.valueOf(err.getMessage())), null);
                }
                return finishIslandCreateSync(opId, island, gameMode, ownerId, world, resolvedSchem, res, pre, defaults);
            });
        }).whenComplete((v, err) -> releasePermit.run());
    }

    private CompletableFuture<OperationResult<Island>> finishIslandCreate(
            UUID opId,
            IslandImpl island,
            GameModeAddon gameMode,
            UUID ownerId,
            World world,
            @Nullable Path schem,
            @Nullable PasteResult pasteResult,
            IslandPreCreateEvent pre,
            CoreConfig.IslandDefaultsSection defaults
    ) {
        return CompletableFuture.completedFuture(
                finishIslandCreateSync(opId, island, gameMode, ownerId, world, schem, pasteResult, pre, defaults));
    }

    private OperationResult<Island> finishIslandCreateSync(
            UUID opId,
            IslandImpl island,
            GameModeAddon gameMode,
            UUID ownerId,
            World world,
            @Nullable Path schem,
            @Nullable PasteResult pasteResult,
            IslandPreCreateEvent pre,
            CoreConfig.IslandDefaultsSection defaults
    ) {
        state.markPastedChunksDirty(island, world.getName(), pasteResult);
        island.identity().setStatus(IslandStatus.ACTIVE);
        state.spatialIndex.syncActiveStatus(island);
        state.storage.updateIslandStatus(island.id(), IslandStatus.ACTIVE);
        state.storage.queueDirtyChunksWrite(island);
        if (!pre.adminBypass() && gameMode.createCooldownSeconds() > 0) {
            state.cooldowns().setCooldown(ownerId, cooldownKey(gameMode.gameModeId(), "create"),
                    Duration.ofSeconds(gameMode.createCooldownSeconds()));
        }

        if (schem != null && !defaults.lazyPasteExtraDimensions()) {
            geometryService.ensureDimensionPasted(island, World.Environment.NETHER);
            geometryService.ensureDimensionPasted(island, World.Environment.THE_END);
        }

        Map<String, Object> postAttrs = new LinkedHashMap<>(pre.attributes());
        postAttrs.put(ATTR_PASTE_WORLD, world);
        if (pasteResult != null) {
            postAttrs.put(ATTR_PASTE_RESULT, pasteResult);
        }

        if (state.profiler != null) {
            state.profiler.recordIslandCreate();
        }
        state.recordAudit(island.id(), AuditAction.CREATE, ownerId, null, "gamemode=" + gameMode.gameModeId());

        if (Bukkit.getServer() != null) {
            if (schem != null && pasteResult != null) {
                IslandPoint pasteOrigin = IslandPoint.of(world.getName(),
                        island.geometry().centerX(), island.geometry().centerY(), island.geometry().centerZ());
                PaperRuntime.callEventAsync(state.plugin, () -> new IslandSchematicPasteEvent(
                        island, schem, pre.bundleId(), World.Environment.NORMAL, pasteOrigin, pasteResult, true));
            }
            PaperRuntime.callEventAsync(state.plugin, () -> new IslandPostCreateEvent(opId, island, postAttrs, true));
            Player creator = Bukkit.getPlayer(ownerId);
            if (creator != null) {
                state.scheduler.runForEntity(creator, () -> {
                    gameMode.onIslandCreated(island, creator);
                    CoreConfig.FeedbackSection fb = state.feedback();
                    fb.islandCreateSound().play(creator);
                    fb.islandCreateParticle().spawn(creator, creator.getLocation());
                }, null);
            } else {
                gameMode.onIslandCreated(island, null);
            }
        } else {
            PaperRuntime.callEvent(new IslandPostCreateEvent(opId, island, postAttrs, PaperRuntime.isCurrentThreadAsync()));
        }
        state.syncBus.publishIslandUpdate(island.id());
        return OperationResult.ok(island);
    }

    private static boolean hasCooldownBypass(UUID playerId) {
        Player player = Bukkit.getServer() == null ? null : Bukkit.getPlayer(playerId);
        return player != null && player.hasPermission(SkyPermissions.BYPASS_COOLDOWN);
    }

    private static String cooldownKey(String gameModeId, String action) {
        return gameModeId.trim().toLowerCase(Locale.ROOT) + ":" + action;
    }

    private void attachDefaultRolesAndTemplates(IslandImpl island, CoreConfig.IslandDefaultsSection defaults) {
        String memberRoleName = IslandCoreState.nonBlankOr(defaults.defaultMemberRoleName(), "member");
        String memberPresetKey = IslandCoreState.nonBlankOr(defaults.defaultMemberPreset(), "roles/member");
        UUID memberPresetId = state.templateService.findTemplate(memberPresetKey, null)
                .map(t -> t.id()).orElse(null);
        island.membership().putRole(new IslandRole(UUID.randomUUID(), memberRoleName, 10, memberPresetId));

        String adminRoleName = IslandCoreState.nonBlankOr(defaults.defaultAdminRoleName(), "co-owner");
        String adminPresetKey = IslandCoreState.nonBlankOr(defaults.defaultAdminPreset(), "roles/co-owner");
        UUID adminPresetId = state.templateService.findTemplate(adminPresetKey, null)
                .map(t -> t.id()).orElse(null);
        island.membership().putRole(new IslandRole(UUID.randomUUID(), adminRoleName, 100, adminPresetId));

        if (defaults.defaultGuestTemplate() != null && !defaults.defaultGuestTemplate().isBlank()) {
            state.templateService.findTemplate(defaults.defaultGuestTemplate(), null)
                    .ifPresent(t -> island.setGuestLinkedTemplateId(t.id()));
        }
        if (defaults.defaultSettingTemplate() != null && !defaults.defaultSettingTemplate().isBlank()) {
            state.templateService.findTemplate(defaults.defaultSettingTemplate(), null)
                    .ifPresent(t -> island.setSettingLinkedTemplateId(t.id()));
        }
        if (defaults.defaultSettings() != null && !defaults.defaultSettings().isEmpty()) {
            TriStateBitSet bits = island.settingOverrideBits();
            for (Map.Entry<String, Boolean> entry : defaults.defaultSettings().entrySet()) {
                if (entry.getValue() == null) {
                    continue;
                }
                var settingOpt = state.permissionRegistry.getSetting(entry.getKey());
                if (settingOpt.isPresent()) {
                    int settingId = state.permissionRegistry.settingId(settingOpt.get());
                    bits = bits.with(settingId, TriState.fromBoolean(entry.getValue()));
                }
            }
            island.setSettingOverrideBits(bits);
        }
        state.templateService.rebuildReverseLinks(island);
        island.recompilePermissions(state.templateService::getInternal);
    }

    @Override
    public CompletableFuture<OperationResult<Void>> resetIsland(IslandResetRequest request) {
        Objects.requireNonNull(request, "request");
        IslandImpl impl = IslandCoreState.requireImpl(request.island());
        if (!state.resetInFlight.add(impl.id())) {
            OperationResult<Void> busy = OperationResult.fail(SkyErrorCodes.RESET_IN_PROGRESS);
            state.traceOperationDenied(request.actor(), "reset", busy);
            return CompletableFuture.completedFuture(busy);
        }
        try {
            return doResetIsland(impl, request)
                    .whenComplete((v, err) -> state.resetInFlight.remove(impl.id()));
        } catch (Throwable ex) {
            state.resetInFlight.remove(impl.id());
            return CompletableFuture.completedFuture(OperationResult.fail(SkyErrorCodes.INTERNAL_ERROR, null,
                    Map.of("detail", String.valueOf(ex.getMessage())), null));
        }
    }

    private CompletableFuture<OperationResult<Void>> doResetIsland(IslandImpl impl, IslandResetRequest request) {
        Player actor = request.actor();
        UUID actorId = actor != null ? actor.getUniqueId() : impl.owner();
        GameModeAddon gm = state.gameModeLookup.apply(impl.gameModeId());
        if (gm == null) {
            return CompletableFuture.completedFuture(OperationResult.fail(SkyErrorCodes.GAMEMODE_NOT_LOADED,
                    Map.of("gamemode", impl.gameModeId())));
        }
        if (!request.adminBypass() && !gm.allowBlueprintChoiceOnReset()
                && request.blueprintKey() != null && !request.blueprintKey().isBlank()) {
            OperationResult<Void> denied = OperationResult.fail(SkyErrorCodes.RESET_BLUEPRINT_CHOICE_DISABLED);
            state.traceOperationDenied(actor, "reset", denied);
            return CompletableFuture.completedFuture(denied);
        }
        int resetCooldownSec = gm.resetCooldownSeconds();
        if (!request.adminBypass() && resetCooldownSec > 0 && !hasCooldownBypass(actorId)) {
            long remaining = state.cooldowns().remainingSeconds(actorId, cooldownKey(gm.gameModeId(), "reset"));
            if (remaining > 0L) {
                OperationResult<Void> denied = OperationResult.fail(SkyErrorCodes.COOLDOWN_ACTIVE,
                        Map.of("seconds", String.valueOf(remaining), "action", "reset"));
                state.traceOperationDenied(actor, "reset", denied);
                return CompletableFuture.completedFuture(denied);
            }
        }

        UUID opId = UUID.randomUUID();
        IslandPreResetEvent pre = new IslandPreResetEvent(
                opId, impl, actor, request.blueprintKey(), request.schematicPath(),
                request.adminBypass(), request.attributes(), PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            if (pre.attributes().containsKey(CoreEconomyChargeListener.ATTR_RECEIPT)) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                        impl, actorId, pre.errorCode() != null ? pre.errorCode() : SkyErrorCodes.CANCELLED, null, pre.attributes());
            }
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(actor, "reset", cancelled);
            return CompletableFuture.completedFuture(cancelled);
        }

        if (state.maintenanceConfig.get().autoSnapshotBeforeReset()) {
            try {
                state.snapshotService.createSnapshot(impl, "auto-reset-" + System.currentTimeMillis(), actorId);
            } catch (Throwable ignored) {
            }
        }

        World world = Bukkit.getWorld(impl.geometry().primaryWorld());
        if (world == null) {
            OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.WORLD_NOT_LOADED,
                    Map.of("world", impl.geometry().primaryWorld()));
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                    impl, actorId, SkyErrorCodes.WORLD_NOT_LOADED,
                    new IllegalStateException("World not loaded: " + impl.geometry().primaryWorld()),
                    pre.attributes());
            return CompletableFuture.completedFuture(fail);
        }

        WorldEditEngine engine = state.worldEditSupplier.get();
        boolean usesBlueprints = gm.supportsBlueprints();
        Path schem = pre.schematicPath() != null
                ? pre.schematicPath()
                : (usesBlueprints ? gm.defaultSchematic() : null);

        if (!usesBlueprints || schem == null) {
            if (usesBlueprints && schem == null && pre.schematicName() != null && !pre.schematicName().isBlank()) {
                OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.SCHEMATIC_NOT_FOUND,
                        Map.of("schematic", pre.schematicName()));
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                        impl, actorId, SkyErrorCodes.SCHEMATIC_NOT_FOUND, null, pre.attributes());
                return CompletableFuture.completedFuture(fail);
            }
            state.evacuateOnlinePlayersInside(impl);
            return state.clearAllIslandWorlds(impl, engine)
                    .handle((v, err) -> {
                        if (err != null) {
                            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                                    impl, actorId, SkyErrorCodes.INTERNAL_ERROR, err, pre.attributes());
                            return OperationResult.<Void>fail(SkyErrorCodes.INTERNAL_ERROR, null,
                                    Map.of("detail", String.valueOf(err.getMessage())), null);
                        }
                        return OperationResult.ok();
                    })
                    .thenCompose(clearRes -> {
                        if (clearRes.isFailure()) {
                            return CompletableFuture.completedFuture(clearRes);
                        }
                        return finalizeReset(opId, impl, gm, actor, actorId, world, null, impl.geometry().centerY(), null, pre);
                    });
        }

        if (!Files.isRegularFile(schem) || !Files.isReadable(schem)) {
            OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.SCHEMATIC_NOT_FOUND,
                    Map.of("schematic", schem.getFileName().toString()));
            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                    impl, actorId, SkyErrorCodes.SCHEMATIC_NOT_FOUND, null, pre.attributes());
            return CompletableFuture.completedFuture(fail);
        }

        int pasteY = pre.pasteYOverride() != null
                ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, pre.pasteYOverride()))
                : impl.geometry().centerY();
        SchematicPasteOptions overrideOpts = pre.attribute(ATTR_PASTE_OPTIONS, SchematicPasteOptions.class).orElse(null);
        SchematicPasteOptions pasteOpts = state.buildPasteOptions(impl, overrideOpts, pre.bundleId(), actorId, world);
        CompletableFuture<?> preflight = state.blueprintServiceSupplier.get().findParser(schem).isPresent()
                ? CompletableFuture.completedFuture(null)
                : engine.analyzeBlockCounts(schem);

        return preflight.handle((ignored, pfErr) -> pfErr).thenCompose(pfErr -> {
            if (pfErr != null) {
                state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                        impl, actorId, SkyErrorCodes.PASTE_FAILED, pfErr, pre.attributes());
                return CompletableFuture.completedFuture(OperationResult.<Void>fail(SkyErrorCodes.PASTE_FAILED, null,
                        Map.of("detail", String.valueOf(pfErr.getMessage())), null));
            }
            state.evacuateOnlinePlayersInside(impl);
            return state.clearAllIslandWorlds(impl, engine)
                    .handle((v, clearErr) -> clearErr)
                    .thenCompose((Throwable clearErr) -> {
                        if (clearErr != null) {
                            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                                    impl, actorId, SkyErrorCodes.INTERNAL_ERROR, clearErr, pre.attributes());
                            return CompletableFuture.completedFuture(OperationResult.<PasteResult>fail(
                                    SkyErrorCodes.INTERNAL_ERROR, null,
                                    Map.of("detail", String.valueOf(clearErr.getMessage())), null));
                        }
                        CompletableFuture<PasteResult> pasteFuture;
                        try {
                            pasteFuture = state.pasteSchematic(
                                    schem, world,
                                    impl.geometry().centerX(), pasteY, impl.geometry().centerZ(), pasteOpts);
                        } catch (Throwable syncErr) {
                            pasteFuture = CompletableFuture.failedFuture(syncErr);
                        }
                        return pasteFuture.<CompletableFuture<OperationResult<PasteResult>>>handle((res, pasteErr) -> {
                            if (pasteErr == null) {
                                return CompletableFuture.completedFuture(OperationResult.ok(res));
                            }
                            state.fireOperationFailed(opId, IslandOperationFailedEvent.OperationType.RESET,
                                    impl, actorId, SkyErrorCodes.PASTE_FAILED, pasteErr, pre.attributes());
                            Path fallbackSchem = pre.attribute(ATTR_FALLBACK_SCHEMATIC, Path.class)
                                    .orElse(gm.defaultSchematic());
                            if (fallbackSchem != null && !fallbackSchem.equals(schem)
                                    && Files.isRegularFile(fallbackSchem) && Files.isReadable(fallbackSchem)) {
                                int fallbackY = pre.attribute(ATTR_FALLBACK_Y, Integer.class)
                                        .orElse(impl.geometry().centerY());
                                SchematicPasteOptions fbOverride = pre.attribute(ATTR_FALLBACK_PASTE_OPTIONS, SchematicPasteOptions.class)
                                        .orElse(null);
                                SchematicPasteOptions fbOpts = state.buildPasteOptions(impl, fbOverride, null, actorId, world);
                                return state.pasteSchematic(
                                        fallbackSchem, world,
                                        impl.geometry().centerX(), fallbackY, impl.geometry().centerZ(), fbOpts
                                ).handle((fbRes, fbErr) -> {
                                    if (fbErr == null && fbRes != null) {
                                        state.markPastedChunksDirty(impl, world.getName(), fbRes);
                                        state.storage.queueDirtyChunksWrite(impl);
                                    }
                                    return OperationResult.<PasteResult>fail(SkyErrorCodes.PASTE_FAILED, null,
                                            Map.of("detail", String.valueOf(pasteErr.getMessage())), null);
                                });
                            }
                            return CompletableFuture.completedFuture(OperationResult.<PasteResult>fail(
                                    SkyErrorCodes.PASTE_FAILED, null,
                                    Map.of("detail", String.valueOf(pasteErr.getMessage())), null));
                        }).thenCompose(Function.identity());
                    })
                    .thenCompose(pasteRes -> {
                        if (pasteRes.isFailure()) {
                            return CompletableFuture.completedFuture(OperationResult.<Void>fail(
                                    pasteRes.errorCode() != null ? pasteRes.errorCode() : SkyErrorCodes.PASTE_FAILED,
                                    pasteRes.deniedBySource(), pasteRes.params(), pasteRes.customReason()));
                        }
                        return finalizeReset(opId, impl, gm, actor, actorId, world, schem, pasteY, pasteRes.value(), pre);
                    });
        });
    }

    private CompletableFuture<OperationResult<Void>> finalizeReset(
            UUID opId,
            IslandImpl impl,
            GameModeAddon gm,
            @Nullable Player actor,
            UUID actorId,
            World world,
            @Nullable Path schem,
            int pasteY,
            @Nullable PasteResult pasteResult,
            IslandPreResetEvent pre
    ) {
        state.applyClearPolicyToTeam(impl, state.lifecycleConfig.get().onReset());
        impl.meta().remove(IslandCoreState.KEY_NETHER_PASTED);
        impl.meta().remove(IslandCoreState.KEY_END_PASTED);
        if (pre.bundleId() != null && !pre.bundleId().isBlank()) {
            impl.meta().set(KEY_BUNDLE_ID, pre.bundleId());
        }
        impl.membership().clearCoops();
        state.storage.clearCoops(impl.id());
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        impl.dirtyChunks().clearAll();
        state.markPastedChunksDirty(impl, world.getName(), pasteResult);
        state.storage.queueDirtyChunksWrite(impl);
        geometryService.touchActivity(impl);

        return geometryService.resetHomesToDefault(impl).thenApply(ignored -> {
            if (schem != null && !state.islandDefaults.get().lazyPasteExtraDimensions()) {
                geometryService.ensureDimensionPasted(impl, World.Environment.NETHER);
                geometryService.ensureDimensionPasted(impl, World.Environment.THE_END);
            }
            state.syncBus.publishIslandUpdate(impl.id());
            if (!pre.adminBypass() && gm.resetCooldownSeconds() > 0) {
                state.cooldowns().setCooldown(actorId, cooldownKey(gm.gameModeId(), "reset"),
                        Duration.ofSeconds(gm.resetCooldownSeconds()));
            }
            state.recordAudit(impl.id(), AuditAction.RESET, actorId, null,
                    pre.schematicName() != null ? pre.schematicName() : "default");

            Map<String, Object> postAttrs = new LinkedHashMap<>(pre.attributes());
            postAttrs.put(ATTR_PASTE_WORLD, world);
            if (pasteResult != null) {
                postAttrs.put(ATTR_PASTE_RESULT, pasteResult);
            }

            if (Bukkit.getServer() != null) {
                if (schem != null && pasteResult != null) {
                    IslandPoint pasteOrigin = IslandPoint.of(world.getName(),
                            impl.geometry().centerX(), pasteY, impl.geometry().centerZ());
                    PaperRuntime.callEventAsync(state.plugin, () -> new IslandSchematicPasteEvent(
                            impl, schem, pre.bundleId(), World.Environment.NORMAL, pasteOrigin, pasteResult, true));
                }
                PaperRuntime.callEventAsync(state.plugin, () -> new IslandPostResetEvent(opId, impl, actorId, postAttrs, true));
                if (actor != null) {
                    state.scheduler.runForEntity(actor, () -> {
                        gm.onIslandReset(impl, actor);
                        CoreConfig.FeedbackSection fb = state.feedback();
                        fb.islandResetSound().play(actor);
                        fb.islandResetParticle().spawn(actor, actor.getLocation());
                    }, null);
                } else {
                    gm.onIslandReset(impl, null);
                }
            } else {
                PaperRuntime.callEvent(new IslandPostResetEvent(opId, impl, actorId, postAttrs, PaperRuntime.isCurrentThreadAsync()));
            }
            return OperationResult.ok();
        });
    }

    @Override
    public CompletableFuture<OperationResult<Void>> deleteIsland(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (state.islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
            OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.ISLAND_HAS_MEMBERS);
            state.traceOperationDenied(impl.owner(), "delete", fail);
            return CompletableFuture.completedFuture(fail);
        }
        if (!state.maintenanceConfig.get().softDeleteEnabled()) {
            return hardDeleteIsland(impl);
        }
        UUID opId = UUID.randomUUID();
        IslandPreDeleteEvent pre = new IslandPreDeleteEvent(opId, impl, false, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            OperationResult<Void> cancelled = pre.toCancelledResult();
            state.traceOperationDenied(impl.owner(), "delete", cancelled);
            return CompletableFuture.completedFuture(cancelled);
        }
        if (state.maintenanceConfig.get().autoSnapshotBeforeDelete()) {
            try {
                state.snapshotService.createSnapshot(impl, "auto-delete-" + System.currentTimeMillis(), impl.owner());
            } catch (Throwable ignored) {
            }
        }
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.SOFT_DELETED);
        impl.identity().setDeletedAt(now);
        impl.membership().clearCoops();
        state.storage.clearCoops(impl.id());
        state.spatialIndex.unindex(impl);
        state.softDeletedIslands.put(impl.id(), impl);

        state.evacuateOnlinePlayersInside(impl);
        state.applyClearPolicyToTeam(impl, state.lifecycleConfig.get().onDelete());
        state.queueOfflineEvacuation(impl, impl.owner());
        for (IslandMember m : impl.membership().members()) {
            state.queueOfflineEvacuation(impl, m.playerId());
        }
        return state.storage.updateIslandStatus(impl.id(), IslandStatus.SOFT_DELETED)
                .thenCompose(v -> state.storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(),
                        impl.identity().lastActiveAt(), now))
                .thenApply(v -> {
                    state.syncBus.publishIslandDelete(impl.id());
                    if (Bukkit.getServer() != null) {
                        PaperRuntime.callEventAsync(state.plugin, () -> new IslandPostDeleteEvent(impl, true));
                    } else {
                        PaperRuntime.callEvent(new IslandPostDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync()));
                    }
                    if (state.profiler != null) {
                        state.profiler.recordIslandDelete();
                    }
                    state.recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "soft-deleted");
                    return OperationResult.ok();
                });
    }

    @Override
    public CompletableFuture<OperationResult<Void>> hardDeleteIsland(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        boolean alreadySoftDeleted = impl.identity().status() == IslandStatus.SOFT_DELETED;
        if (!alreadySoftDeleted) {
            if (state.islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
                OperationResult<Void> fail = OperationResult.fail(SkyErrorCodes.ISLAND_HAS_MEMBERS);
                state.traceOperationDenied(impl.owner(), "hard-delete", fail);
                return CompletableFuture.completedFuture(fail);
            }
            UUID opId = UUID.randomUUID();
            IslandPreDeleteEvent pre = new IslandPreDeleteEvent(opId, impl, true, PaperRuntime.isCurrentThreadAsync());
            PaperRuntime.callEvent(pre);
            if (pre.isCancelled()) {
                OperationResult<Void> cancelled = pre.toCancelledResult();
                state.traceOperationDenied(impl.owner(), "hard-delete", cancelled);
                return CompletableFuture.completedFuture(cancelled);
            }
            state.evacuateOnlinePlayersInside(impl);
            state.applyClearPolicyToTeam(impl, state.lifecycleConfig.get().onDelete());
            state.queueOfflineEvacuation(impl, impl.owner());
            for (IslandMember m : impl.membership().members()) {
                state.queueOfflineEvacuation(impl, m.playerId());
            }
        }
        impl.identity().setStatus(IslandStatus.DELETING);
        state.spatialIndex.syncActiveStatus(impl);
        state.storage.updateIslandStatus(impl.id(), IslandStatus.DELETING);
        state.softDeletedIslands.remove(impl.id());

        CompletableFuture<Void> clearFuture = state.clearAllIslandWorlds(impl, state.worldEditSupplier.get());

        return clearFuture.thenCompose(v -> {
            impl.identity().setStatus(IslandStatus.DELETED);
            impl.membership().clearCoops();
            state.spatialIndex.unindex(impl);
            state.allocatorFor(impl.gameModeId()).releaseSlot(
                    impl.spiralIndex(), impl.geometry().gridX(), impl.geometry().gridZ());
            return state.storage.deleteIslandCompletely(impl, true).thenApply(ignored -> {
                state.syncBus.publishIslandDelete(impl.id());
                if (!alreadySoftDeleted) {
                    if (Bukkit.getServer() != null) {
                        PaperRuntime.callEventAsync(state.plugin, () -> new IslandPostDeleteEvent(impl, true));
                    } else {
                        PaperRuntime.callEvent(new IslandPostDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync()));
                    }
                    if (state.profiler != null) {
                        state.profiler.recordIslandDelete();
                    }
                    state.recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "hard-deleted");
                }
                return OperationResult.ok();
            });
        });
    }

    @Override
    public CompletableFuture<Boolean> undeleteIsland(UUID islandId) {
        IslandImpl impl = state.softDeletedIslands.get(islandId);
        if (impl == null) {
            return CompletableFuture.completedFuture(false);
        }
        if (state.spatialIndex.getIslandByMember(impl.owner(), impl.gameModeId()).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException("OWNER_ALREADY_HAS_ISLAND"));
        }
        state.softDeletedIslands.remove(islandId);
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.ACTIVE);
        impl.identity().setDeletedAt(null);
        impl.identity().setLastActiveAt(now);
        state.spatialIndex.index(impl);
        return state.storage.updateIslandStatus(impl.id(), IslandStatus.ACTIVE)
                .thenCompose(v -> state.storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(), now, null))
                .thenApply(v -> {
                    state.syncBus.publishIslandUpdate(impl.id());
                    state.recordAudit(impl.id(), AuditAction.RESTORE, impl.owner(), null, "undeleted");
                    return true;
                });
    }

    @Override
    public CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(inactivityThreshold);
        int softRetentionDays = Math.max(1, state.maintenanceConfig.get().softDeleteRetentionDays());
        Instant softCutoff = now.minus(Duration.ofDays(softRetentionDays));

        List<CompletableFuture<OperationResult<Void>>> ops = new ArrayList<>();
        for (Island active : state.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl)) {
                continue;
            }
            if (Boolean.TRUE.equals(impl.meta().get(IslandCoreState.KEY_PURGE_PROTECTED).orElse(false))) {
                continue;
            }
            if (impl.identity().lastActiveAt().isBefore(cutoff)) {
                ops.add(hardDeleteIsland(impl));
            }
        }
        for (IslandImpl soft : List.copyOf(state.softDeletedIslands.values())) {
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
    public Collection<Island> softDeletedSnapshot() {
        return List.copyOf(state.softDeletedIslands.values());
    }

    @Override
    public Optional<Island> findSoftDeleted(UUID islandId) {
        return Optional.ofNullable(state.softDeletedIslands.get(islandId));
    }
}
