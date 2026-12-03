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
final class IslandLifecycleOps {
    private final IslandManagerImpl mgr;

    IslandLifecycleOps(IslandManagerImpl mgr) {
        this.mgr = mgr;
    }

    public CompletableFuture<Void> resetIsland(Island island, @Nullable Player actor, @Nullable String schematicName) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (!mgr.resetInFlight.add(impl.id())) {
            return CompletableFuture.failedFuture(new IllegalStateException("RESET_IN_PROGRESS"));
        }
        try {
            return doResetIsland(impl, actor, schematicName)
                    .whenComplete((v, err) -> mgr.resetInFlight.remove(impl.id()));
        } catch (Throwable ex) {
            mgr.resetInFlight.remove(impl.id());
            return CompletableFuture.failedFuture(ex);
        }
    }

    private CompletableFuture<Void> doResetIsland(IslandImpl impl, @Nullable Player actor, @Nullable String schematicName) {
        GameModeAddon gm = mgr.gameModeLookup.apply(impl.gameModeId());
        if (gm == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("GameMode not loaded: " + impl.gameModeId()));
        }
        int baseMaxResets = mgr.lifecycleConfig.get().maxResets();
        int maxResets = baseMaxResets > 0
                ? mgr.quotaResolver.resolveQuota(actor, impl, "resets", baseMaxResets)
                : 0;
        if (actor != null && maxResets > 0 && !actor.hasPermission("aethersky.admin.bypass") && mgr.playerDataService != null) {
            int used = mgr.playerDataService.getOrDefault(actor.getUniqueId()).resetCount();
            if (used >= maxResets) {
                return CompletableFuture.failedFuture(new IllegalStateException("MAX_RESETS_EXCEEDED:" + maxResets));
            }
        }
        IslandPreResetEvent pre = new IslandPreResetEvent(impl, actor, schematicName, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        if (mgr.maintenanceConfig.get().autoSnapshotBeforeReset()) {
            try {
                mgr.snapshotService.createSnapshot(impl, "auto-reset-" + System.currentTimeMillis(), actor != null ? actor.getUniqueId() : impl.owner());
            } catch (Throwable ignored) {
            }
        }
        World world = Bukkit.getWorld(impl.geometry().primaryWorld());
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("World not loaded: " + impl.geometry().primaryWorld()));
        }

        final boolean usesBlueprints = gm.supportsBlueprints();
        String previousBundleId = impl.meta().get(IslandManagerImpl.KEY_BUNDLE_ID).orElse(null);
        String effectiveKey = (pre.schematicName() != null && !pre.schematicName().isBlank())
                ? pre.schematicName()
                : previousBundleId;
        BlueprintBundle bundle = usesBlueprints ? mgr.resolveBundle(gm, effectiveKey) : null;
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
            int used = mgr.bundleUsageCounts.getOrDefault(usageKey, 0);
            if (used >= bundle.maxUses() && !actor.hasPermission("aethersky.admin.bypass")) {
                return CompletableFuture.failedFuture(new IllegalStateException("BLUEPRINT_MAX_USES:" + bundle.maxUses()));
            }
        }

        WorldEditEngine engine = mgr.worldEditSupplier.get();

        if (!usesBlueprints) {
            UUID payerId = resolveResetPayer(impl, actor);
            double chargedAmount = chargeResetCost(impl, actor, mgr.economyConfig.get().resetIslandCost());
            mgr.evacuateOnlinePlayersInside(impl);
            return mgr.clearAllIslandWorlds(impl, engine)
                    .handle((v, err) -> {
                        if (err != null) {
                            if (chargedAmount > 0.0 && payerId != null) {
                                mgr.economySupplier.get().deposit(payerId, chargedAmount);
                            }
                            throw new RuntimeException("Reset clear failed for island " + impl.id(), err);
                        }
                        return v;
                    })
                    .thenCompose(v -> {
                        mgr.applyClearPolicyToTeam(impl, mgr.lifecycleConfig.get().onReset());
                        impl.meta().remove(IslandManagerImpl.KEY_NETHER_PASTED);
                        impl.meta().remove(IslandManagerImpl.KEY_END_PASTED);
                        impl.membership().clearCoops();
                        impl.clearWarps();
                        mgr.templateService.rebuildReverseLinks(impl);
                        impl.recompilePermissions(mgr.templateService::getInternal);
                        impl.dirtyChunks().clearAll();
                        mgr.markPastedChunksDirty(impl, world.getName(), null);
                        mgr.storage.queueDirtyChunksWrite(impl);
                        if (actor != null && mgr.playerDataService != null) {
                            mgr.playerDataService.incrementResetCount(actor.getUniqueId());
                        }
                        mgr.touchActivity(impl);
                        return mgr.resetHomesToDefault(impl);
                    })
                    .thenAccept(ignored -> {
                        mgr.syncBus.publishIslandUpdate(impl.id());
                        if (Bukkit.getServer() != null) {
                            PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandPostResetEvent(impl, true));
                mgr.recordAudit(impl.id(), AuditAction.RESET, actor != null ? actor.getUniqueId() : impl.owner(), null, schematicName != null ? schematicName : "default");
                            if (actor != null) {
                                mgr.scheduler.runForEntity(actor, () -> {
                                    gm.onIslandReset(impl, actor);
                                    CoreConfig.FeedbackSection fb = mgr.feedback();
                                    fb.islandResetSound().play(actor);
                                    fb.islandResetParticle().spawn(actor, actor.getLocation());
                                }, null);
                            } else {
                                gm.onIslandReset(impl, null);
                            }
                        }
                    });
        }

        Path schem = mgr.resolveSchematic(gm, effectiveKey, bundle);
        if (schem == null || !Files.isRegularFile(schem) || !Files.isReadable(schem)) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "SCHEMATIC_NOT_FOUND:" + (effectiveKey != null ? effectiveKey : "default")));
        }

        UUID actorId = actor != null ? actor.getUniqueId() : impl.owner();
        SchematicPasteOptions pasteOpts = mgr.buildPasteOptions(impl, bundle, actorId, world);
        Integer bundleHeight = bundle != null ? bundle.heightFor(World.Environment.NORMAL) : null;
        int pasteY = bundleHeight != null
                ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, bundleHeight))
                : impl.geometry().centerY();

        boolean useCustomParser = mgr.blueprintService != null && mgr.blueprintService.hasCustomParser(schem);
        CompletableFuture<?> preflight = useCustomParser
                ? CompletableFuture.completedFuture(null)
                : engine.analyzeBlockCounts(schem);

        double totalResetCost = mgr.economyConfig.get().resetIslandCost() + (switchedBundle ? bundle.cost() : 0.0);

        return preflight.thenCompose(ignoredPreflight -> {
            final UUID payerId = resolveResetPayer(impl, actor);
            final double chargedAmount = chargeResetCost(impl, actor, totalResetCost);
            mgr.evacuateOnlinePlayersInside(impl);
            return mgr.clearAllIslandWorlds(impl, engine)
                    .handle((v, clearErr) -> {
                        if (clearErr != null) {
                            if (chargedAmount > 0.0 && payerId != null) {
                                mgr.economySupplier.get().deposit(payerId, chargedAmount);
                            }
                            throw new RuntimeException("Reset clear failed for island " + impl.id(), clearErr);
                        }
                        return v;
                    })
                    .thenCompose(v -> {
                        CompletableFuture<PasteResult> pasteFuture;
                        try {
                            pasteFuture = mgr.pasteSchematic(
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
                            if (chargedAmount > 0.0 && payerId != null) {
                                mgr.economySupplier.get().deposit(payerId, chargedAmount);
                            }
                            BlueprintBundle prevBundle = previousBundleId != null ? mgr.resolveBundle(gm, previousBundleId) : null;
                            Path fallbackSchem = previousBundleId != null
                                    ? mgr.resolveSchematic(gm, previousBundleId, prevBundle)
                                    : gm.defaultSchematic();
                            if (fallbackSchem != null && !fallbackSchem.equals(schem)
                                    && Files.isRegularFile(fallbackSchem) && Files.isReadable(fallbackSchem)) {
                                Integer prevHeight = prevBundle != null ? prevBundle.heightFor(World.Environment.NORMAL) : null;
                                int fallbackY = prevHeight != null
                                        ? Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 1, prevHeight))
                                        : impl.geometry().centerY();
                                SchematicPasteOptions fallbackOpts = mgr.buildPasteOptions(impl, prevBundle, actorId, world);
                                return mgr.pasteSchematic(
                                        fallbackSchem, world,
                                        impl.geometry().centerX(), fallbackY, impl.geometry().centerZ(),
                                        fallbackOpts
                                ).<PasteResult>handle((fbRes, fbErr) -> {
                                    if (fbErr == null && fbRes != null) {
                                        mgr.markPastedChunksDirty(impl, world.getName(), fbRes);
                                        mgr.storage.queueDirtyChunksWrite(impl);
                                        if (mgr.plugin != null && mgr.plugin.getComponentLogger() != null) {
                                            mgr.plugin.getComponentLogger().warn("Reset paste failed for island {}; restored fallback schematic {}",
                                                    impl.id(), fallbackSchem.getFileName(), pasteErr);
                                        }
                                        throw new RuntimeException("Reset failed (restored previous island schematic) for island " + impl.id(), pasteErr);
                                    }
                                    if (mgr.plugin != null && mgr.plugin.getComponentLogger() != null) {
                                        mgr.plugin.getComponentLogger().error("Reset paste AND fallback restore failed for island {}", impl.id(), fbErr != null ? fbErr : pasteErr);
                                    }
                                    throw new RuntimeException("Reset failed for island " + impl.id(), pasteErr);
                                });
                            }
                            if (mgr.plugin != null && mgr.plugin.getComponentLogger() != null) {
                                mgr.plugin.getComponentLogger().error("Reset paste failed for island {}", impl.id(), pasteErr);
                            }
                            return CompletableFuture.<PasteResult>failedFuture(
                                    new RuntimeException("Reset failed for island " + impl.id(), pasteErr));
                        }).thenCompose(Function.identity());
                    })
                    .thenCompose(res -> {
                        mgr.applyClearPolicyToTeam(impl, mgr.lifecycleConfig.get().onReset());
                        impl.meta().remove(IslandManagerImpl.KEY_NETHER_PASTED);
                        impl.meta().remove(IslandManagerImpl.KEY_END_PASTED);
                        if (bundle != null) {
                            impl.meta().set(IslandManagerImpl.KEY_BUNDLE_ID, bundle.id());
                            if (switchedBundle && bundle.maxUses() > 0 && usageKey != null) {
                                int nextUse = mgr.bundleUsageCounts.merge(usageKey, 1, Integer::sum);
                                mgr.storage.setSystemMeta(usageKey, String.valueOf(nextUse));
                            }
                        }
                        impl.membership().clearCoops();
                        impl.clearWarps();
                        mgr.templateService.rebuildReverseLinks(impl);
                        impl.recompilePermissions(mgr.templateService::getInternal);
                        impl.dirtyChunks().clearAll();
                        mgr.markPastedChunksDirty(impl, world.getName(), res);
                        mgr.storage.queueDirtyChunksWrite(impl);
                        if (actor != null && mgr.playerDataService != null) {
                            mgr.playerDataService.incrementResetCount(actor.getUniqueId());
                        }
                        mgr.touchActivity(impl);
                        return mgr.resetHomesToDefault(impl).thenApply(ignored -> res);
                    })
                    .thenAccept(res -> {
                        mgr.applyBundlePostPaste(impl, world, actorId, bundle, res);
                        if (!mgr.islandDefaults.get().lazyPasteExtraDimensions()) {
                            mgr.ensureDimensionPasted(impl, World.Environment.NETHER);
                            mgr.ensureDimensionPasted(impl, World.Environment.THE_END);
                        }
                        mgr.syncBus.publishIslandUpdate(impl.id());
                        if (Bukkit.getServer() != null) {
                            IslandPoint pasteOrigin = IslandPoint.of(world.getName(), impl.geometry().centerX(),
                                    pasteY, impl.geometry().centerZ());
                            PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandSchematicPasteEvent(
                                    impl, schem, bundle != null ? bundle.id() : null,
                                    World.Environment.NORMAL, pasteOrigin, res, true));
                            PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandPostResetEvent(impl, true));
                mgr.recordAudit(impl.id(), AuditAction.RESET, actor != null ? actor.getUniqueId() : impl.owner(), null, schematicName != null ? schematicName : "default");
                            if (actor != null) {
                                mgr.scheduler.runForEntity(actor, () -> {
                                    gm.onIslandReset(impl, actor);
                                    CoreConfig.FeedbackSection fb = mgr.feedback();
                                    fb.islandResetSound().play(actor);
                                    fb.islandResetParticle().spawn(actor, actor.getLocation());
                                }, null);
                            } else {
                                gm.onIslandReset(impl, null);
                            }
                        }
                    });
        });
    }

    private @Nullable UUID resolveResetPayer(IslandImpl impl, @Nullable Player actor) {
        if (actor == null) {
            return null;
        }
        CoreConfig.EconomySection ecoCfg = mgr.economyConfig.get();
        return ecoCfg.effectiveChargeTarget() == CoreConfig.ChargeTarget.OWNER ? impl.owner() : actor.getUniqueId();
    }

    private double chargeResetCost(IslandImpl impl, @Nullable Player actor, double totalResetCost) {
        if (actor == null || totalResetCost <= 0.0) {
            return 0.0;
        }
        CoreConfig.EconomySection ecoCfg = mgr.economyConfig.get();
        EconomyService eco = mgr.economySupplier.get();
        if (!ecoCfg.enabled() || !eco.isAvailable() || actor.hasPermission(ecoCfg.bypassPermission())) {
            return 0.0;
        }
        UUID payerId = resolveResetPayer(impl, actor);
        if (payerId == null) {
            return 0.0;
        }
        Player payerOnline = Bukkit.getServer() != null ? Bukkit.getPlayer(payerId) : null;
        if (payerOnline != null && payerOnline.hasPermission(ecoCfg.bypassPermission())) {
            return 0.0;
        }
        if (!eco.has(payerId, totalResetCost) || !eco.withdraw(payerId, totalResetCost)) {
            throw new IllegalStateException("INSUFFICIENT_FUNDS:" + eco.format(totalResetCost));
        }
        return totalResetCost;
    }

    public CompletableFuture<Void> deleteIsland(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (mgr.islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("ISLAND_HAS_MEMBERS"));
        }
        if (!mgr.maintenanceConfig.get().softDeleteEnabled()) {
            return hardDeleteIsland(impl);
        }
        IslandPreDeleteEvent pre = new IslandPreDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(pre);
        if (pre.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        if (mgr.maintenanceConfig.get().autoSnapshotBeforeDelete()) {
            try {
                mgr.snapshotService.createSnapshot(impl, "auto-delete-" + System.currentTimeMillis(), impl.owner());
            } catch (Throwable ignored) {
            }
        }
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.SOFT_DELETED);
        impl.identity().setDeletedAt(now);
        impl.membership().clearCoops();
        mgr.spatialIndex.unindex(impl);
        mgr.softDeletedIslands.put(impl.id(), impl);

        mgr.evacuateOnlinePlayersInside(impl);
        mgr.applyClearPolicyToTeam(impl, mgr.lifecycleConfig.get().onDelete());
        mgr.memberOps.queueOfflineEvacuation(impl, impl.owner());
        for (IslandMember m : impl.membership().members()) {
            mgr.memberOps.queueOfflineEvacuation(impl, m.playerId());
        }
        return mgr.storage.updateIslandStatus(impl.id(), IslandStatus.SOFT_DELETED)
                .thenCompose(v -> mgr.storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(),
                        impl.identity().lastActiveAt(), now))
                .thenRun(() -> {
                    mgr.syncBus.publishIslandDelete(impl.id());
                    PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandPostDeleteEvent(impl, true));
        if (mgr.profiler != null) { mgr.profiler.recordIslandDelete(); }
        mgr.recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "deleted");
                });
    }

    public CompletableFuture<Void> hardDeleteIsland(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        boolean alreadySoftDeleted = impl.identity().status() == IslandStatus.SOFT_DELETED;
        if (!alreadySoftDeleted) {
            if (mgr.islandDefaults.get().preventDeletionWithMembers() && !impl.membership().members().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException("ISLAND_HAS_MEMBERS"));
            }
            IslandPreDeleteEvent pre = new IslandPreDeleteEvent(impl, PaperRuntime.isCurrentThreadAsync());
            PaperRuntime.callEvent(pre);
            if (pre.isCancelled()) {
                return CompletableFuture.completedFuture(null);
            }
            mgr.evacuateOnlinePlayersInside(impl);
            mgr.applyClearPolicyToTeam(impl, mgr.lifecycleConfig.get().onDelete());
            mgr.memberOps.queueOfflineEvacuation(impl, impl.owner());
            for (IslandMember m : impl.membership().members()) {
                mgr.memberOps.queueOfflineEvacuation(impl, m.playerId());
            }
        }
        impl.identity().setStatus(IslandStatus.DELETING);
        mgr.storage.updateIslandStatus(impl.id(), IslandStatus.DELETING);
        mgr.softDeletedIslands.remove(impl.id());

        CompletableFuture<Void> clearFuture = mgr.clearAllIslandWorlds(impl, mgr.worldEditSupplier.get());

        return clearFuture.thenCompose(v -> {
            impl.identity().setStatus(IslandStatus.DELETED);
            impl.membership().clearCoops();
            impl.clearWarps();
            mgr.spatialIndex.unindex(impl);
            mgr.allocatorFor(impl.gameModeId()).releaseSlot(impl.spiralIndex(), impl.geometry().gridX(), impl.geometry().gridZ());
            return mgr.storage.deleteIslandCompletely(impl, true).thenRun(() -> {
                mgr.syncBus.publishIslandDelete(impl.id());
                if (!alreadySoftDeleted) {
                    PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandPostDeleteEvent(impl, true));
        if (mgr.profiler != null) { mgr.profiler.recordIslandDelete(); }
        mgr.recordAudit(impl.id(), AuditAction.DELETE, impl.owner(), null, "deleted");
                }
            });
        });
    }

    public CompletableFuture<Boolean> undeleteIsland(UUID islandId) {
        IslandImpl impl = mgr.softDeletedIslands.get(islandId);
        if (impl == null) {
            return CompletableFuture.completedFuture(false);
        }
        if (mgr.spatialIndex.getIslandByMember(impl.owner(), impl.gameModeId()).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException("OWNER_ALREADY_HAS_ISLAND"));
        }
        mgr.softDeletedIslands.remove(islandId);
        Instant now = Instant.now();
        impl.identity().setStatus(IslandStatus.ACTIVE);
        impl.identity().setDeletedAt(null);
        impl.identity().setLastActiveAt(now);
        mgr.spatialIndex.index(impl);
        return mgr.storage.updateIslandStatus(impl.id(), IslandStatus.ACTIVE)
                .thenCompose(v -> mgr.storage.updateIslandIdentityMeta(
                        impl.id(), impl.identity().name(), impl.identity().description(), now, null))
                .thenApply(v -> {
                    mgr.syncBus.publishIslandUpdate(impl.id());
                    mgr.recordAudit(impl.id(), AuditAction.RESTORE, impl.owner(), null, "undeleted");
                    return true;
                });
    }

    public CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(inactivityThreshold);
        int softRetentionDays = Math.max(1, mgr.maintenanceConfig.get().softDeleteRetentionDays());
        Instant softCutoff = now.minus(Duration.ofDays(softRetentionDays));

        List<CompletableFuture<Void>> ops = new ArrayList<>();
        for (Island active : mgr.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl)) {
                continue;
            }
            if (Boolean.TRUE.equals(impl.meta().get(IslandManagerImpl.KEY_PURGE_PROTECTED).orElse(false))) {
                continue;
            }
            if (impl.identity().lastActiveAt().isBefore(cutoff)) {
                ops.add(hardDeleteIsland(impl));
            }
        }
        for (IslandImpl soft : List.copyOf(mgr.softDeletedIslands.values())) {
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

}
