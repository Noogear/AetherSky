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
final class IslandWorldAndLocationOps {
    private final IslandManagerImpl mgr;

    IslandWorldAndLocationOps(IslandManagerImpl mgr) {
        this.mgr = mgr;
    }

    public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point) {
        return setHome(island, name, point, null);
    }

    public CompletableFuture<Void> setHome(Island island, String name, IslandPoint point, @Nullable UUID actorId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        boolean isNewNamedHome = !"default".equalsIgnoreCase(name) && impl.geometry().home(name).isEmpty();
        final Optional<IslandPoint> prevHome = impl.geometry().home(name);
        final UUID payerId = resolvePayer(impl, actorId);
        final double charged;
        if (isNewNamedHome) {
            try {
                charged = withdrawOrThrow(payerId, mgr.economyConfig.get().createHomeCost());
            } catch (IllegalStateException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        } else {
            charged = 0.0;
        }
        impl.geometry().putHome(name, point);
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.SET, name, point, PaperRuntime.isCurrentThreadAsync()));
        return mgr.storage.updateHomes(impl.id(), impl.geometry().homes()).whenComplete((v, err) -> {
            if (err != null) {
                if (prevHome.isPresent()) {
                    impl.geometry().putHome(name, prevHome.get());
                } else {
                    impl.geometry().removeHome(name);
                }
                refundEconomy(payerId, charged);
            } else {
                mgr.syncBus.publishIslandUpdate(impl.id());
            }
        });
    }

    public CompletableFuture<Boolean> deleteHome(Island island, String name) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if ("default".equalsIgnoreCase(name)) {
            return CompletableFuture.completedFuture(false);
        }
        boolean removed = impl.geometry().removeHome(name);
        if (!removed) {
            return CompletableFuture.completedFuture(false);
        }
        mgr.syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.DELETE, name, null, PaperRuntime.isCurrentThreadAsync()));
        return mgr.storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    public CompletableFuture<Boolean> renameHome(Island island, String oldName, String newName) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if ("default".equalsIgnoreCase(oldName) || newName == null || newName.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        IslandPoint existing = impl.geometry().home(oldName).orElse(null);
        if (existing == null || impl.geometry().home(newName).isPresent()) {
            return CompletableFuture.completedFuture(false);
        }
        impl.geometry().removeHome(oldName);
        impl.geometry().putHome(newName, existing);
        mgr.syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RENAME, newName, existing, PaperRuntime.isCurrentThreadAsync()));
        return mgr.storage.updateHomes(impl.id(), impl.geometry().homes()).thenApply(v -> true);
    }

    public CompletableFuture<Void> resetHomesToDefault(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        impl.geometry().clearHomes();
        IslandPoint defPt = IslandPoint.of(
                impl.geometry().primaryWorld(),
                impl.geometry().centerX() + 0.5,
                impl.geometry().centerY() + 1.0,
                impl.geometry().centerZ() + 0.5
        );
        impl.geometry().putHome("default", defPt);
        mgr.syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandHomeChangeEvent(
                impl, IslandHomeChangeEvent.Action.RESET, "default", defPt, PaperRuntime.isCurrentThreadAsync()));
        return mgr.storage.updateHomes(impl.id(), impl.geometry().homes());
    }

    public CompletableFuture<Integer> evacuateVisitors(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(0);
        }
        int evacuated = 0;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!impl.membership().isTrusted(online.getUniqueId())
                    && !online.hasPermission("aethersky.admin.bypass")
                    && mgr.isInsideIsland(online, impl)) {
                mgr.evacuatePlayer(online);
                if (mgr.messages != null) {
                    mgr.messages.send(online, "island.evacuated");
                }
                evacuated++;
            }
        }
        return CompletableFuture.completedFuture(evacuated);
    }

    public CompletableFuture<Void> ensureDimensionPasted(Island island, World.Environment environment) {
        if (environment == World.Environment.NORMAL) {
            return CompletableFuture.completedFuture(null);
        }
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        IslandMetaKey<Boolean> flagKey = environment == World.Environment.NETHER ? IslandManagerImpl.KEY_NETHER_PASTED : IslandManagerImpl.KEY_END_PASTED;
        if (impl.meta().get(flagKey).orElse(false)) {
            return CompletableFuture.completedFuture(null);
        }
        GameModeAddon gm = mgr.gameModeLookup.apply(impl.gameModeId());
        if (gm == null || !gm.supportsBlueprints() || mgr.worldManager == null) {
            return CompletableFuture.completedFuture(null);
        }
        String targetWorldName = mgr.worldManager.worldForGameMode(gm.gameModeId(), environment).orElse(null);
        if (targetWorldName == null) {
            return CompletableFuture.completedFuture(null);
        }
        World targetWorld = Bukkit.getWorld(targetWorldName);
        String bundleId = impl.meta().get(IslandManagerImpl.KEY_BUNDLE_ID).orElse(null);
        BlueprintBundle bundle = mgr.resolveBundle(gm, bundleId);
        Path schem = gm.resolveSchematic(bundleId, environment);
        if (targetWorld == null || schem == null || !Files.exists(schem)) {
            return CompletableFuture.completedFuture(null);
        }
        String flightKey = impl.id() + ":" + environment.name();
        CompletableFuture<Void> created = new CompletableFuture<>();
        CompletableFuture<Void> existing = mgr.dimensionPasteInFlight.putIfAbsent(flightKey, created);
        if (existing != null) {
            return existing;
        }
        try {
            Integer bundleHeight = bundle != null ? bundle.heightFor(environment) : null;
            int rawY = bundleHeight != null ? bundleHeight : impl.geometry().centerY();
            int targetY = Math.max(targetWorld.getMinHeight() + 16,
                    Math.min(targetWorld.getMaxHeight() - 32, rawY));
            SchematicPasteOptions opts = mgr.buildPasteOptions(impl, bundle, impl.owner(), targetWorld);
            mgr.pasteSchematic(schem, targetWorld, impl.geometry().centerX(), targetY, impl.geometry().centerZ(), opts)
                    .thenAccept(res -> {
                        mgr.markPastedChunksDirty(impl, targetWorldName, res);
                        impl.meta().set(flagKey, true);
                        mgr.storage.queueDirtyChunksWrite(impl);
                        if (Bukkit.getServer() != null) {
                            IslandPoint pasteOrigin = IslandPoint.of(targetWorldName,
                                    impl.geometry().centerX(), targetY, impl.geometry().centerZ());
                            PaperRuntime.callEventAsync(mgr.plugin, () -> new IslandSchematicPasteEvent(
                                    impl, schem, bundleId, environment, pasteOrigin, res, true));
                        }
                    })
                    .whenComplete((v, err) -> {
                        mgr.dimensionPasteInFlight.remove(flightKey, created);
                        if (err != null) {
                            created.completeExceptionally(err);
                        } else {
                            created.complete(null);
                        }
                    });
        } catch (Throwable ex) {
            mgr.dimensionPasteInFlight.remove(flightKey, created);
            created.completeExceptionally(ex);
        }
        return created;
    }

    public CompletableFuture<Void> setBiome(Island island, Biome biome) {
        return setBiome(island, biome, World.Environment.NORMAL, null);
    }

    public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment) {
        return setBiome(island, biome, environment, null);
    }

    public CompletableFuture<Void> setBiome(Island island, Biome biome, World.Environment environment, @Nullable UUID actorId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        String worldName = (environment == World.Environment.NORMAL || mgr.worldManager == null)
                ? impl.geometry().primaryWorld()
                : mgr.worldManager.worldForGameMode(impl.gameModeId(), environment).orElse(null);
        if (worldName == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Dimension world not configured: " + environment));
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("World not loaded: " + worldName));
        }
        UUID effectiveActor = actorId != null ? actorId : impl.owner();
        IslandBiomeChangeEvent biomeEvent = new IslandBiomeChangeEvent(impl, biome, effectiveActor, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(biomeEvent);
        if (biomeEvent.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        final UUID payerId = resolvePayer(impl, actorId);
        final double charged;
        try {
            charged = withdrawOrThrow(payerId, mgr.economyConfig.get().changeBiomeCost());
        } catch (IllegalStateException ex) {
            return CompletableFuture.failedFuture(ex);
        }
        return mgr.worldEditSupplier.get().setBiome(
                world,
                impl.geometry().minBlockX(), impl.geometry().maxBlockX(),
                impl.geometry().minBlockZ(), impl.geometry().maxBlockZ(),
                biome
        ).whenComplete((v, err) -> {
            if (err != null) {
                refundEconomy(payerId, charged);
            } else {
                mgr.recordAudit(impl.id(), AuditAction.BIOME_CHANGE, effectiveActor, null, biome.key().value());
                CoreConfig.FeedbackSection fb = mgr.feedback();
                mgr.playPlayerFeedback(effectiveActor, fb.biomeChangeSound(), fb.biomeChangeParticle());
            }
        });
    }

    public CompletableFuture<Void> setName(Island island, @Nullable String name) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        String sanitized = name != null && !name.isBlank() ? name.trim() : null;
        impl.identity().setName(sanitized);
        mgr.syncBus.publishIslandUpdate(impl.id());
        return mgr.storage.updateIslandIdentityMeta(
                impl.id(), sanitized, impl.identity().description(),
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    public CompletableFuture<Void> setDescription(Island island, @Nullable String description) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        String sanitized = description != null && !description.isBlank() ? description.trim() : null;
        impl.identity().setDescription(sanitized);
        mgr.syncBus.publishIslandUpdate(impl.id());
        return mgr.storage.updateIslandIdentityMeta(
                impl.id(), impl.identity().name(), sanitized,
                impl.identity().lastActiveAt(), impl.identity().deletedAt());
    }

    public CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic) {
        return setWarp(island, name, location, isPublic, null);
    }

    public CompletableFuture<IslandWarp> setWarp(Island island, String name, IslandPoint location, boolean isPublic, @Nullable UUID actorId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("WARP_NAME_BLANK"));
        }
        String trimmed = name.trim();
        Optional<IslandWarp> prevWarp = impl.warp(trimmed);
        boolean updatingExisting = prevWarp.isPresent();
        Player warpOwner = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int maxWarps = mgr.quotaResolver.resolveQuota(warpOwner, impl, "warps", mgr.islandDefaults.get().maxWarps());
        if (!updatingExisting && impl.warpsSnapshot().size() >= maxWarps) {
            return CompletableFuture.failedFuture(new IllegalStateException("MAX_WARPS_REACHED:" + maxWarps));
        }
        final UUID payerId = resolvePayer(impl, actorId);
        final double charged;
        if (!updatingExisting) {
            try {
                charged = withdrawOrThrow(payerId, mgr.economyConfig.get().createWarpCost());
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
        UUID effectiveActor = actorId != null ? actorId : impl.owner();
        return mgr.storage.upsertWarp(warp).whenComplete((v, err) -> {
            if (err != null) {
                if (prevWarp.isPresent()) {
                    impl.putWarp(prevWarp.get());
                } else {
                    impl.removeWarp(trimmed);
                }
                refundEconomy(payerId, charged);
            } else {
                mgr.syncBus.publishIslandUpdate(impl.id());
                mgr.recordAudit(impl.id(), AuditAction.WARP_CREATE, effectiveActor, null, warp.name());
            }
        }).thenApply(v -> warp);
    }

    public CompletableFuture<Boolean> deleteWarp(Island island, String name) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (name == null || name.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        IslandWarp removed = impl.removeWarp(name.trim());
        if (removed == null) {
            return CompletableFuture.completedFuture(false);
        }
        mgr.syncBus.publishIslandUpdate(impl.id());
        PaperRuntime.callEvent(new IslandWarpChangeEvent(
                impl, IslandWarpChangeEvent.Action.DELETE, removed.name(), removed, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), AuditAction.WARP_DELETE, impl.owner(), null, removed.name());
        return mgr.storage.deleteWarp(impl.id(), removed.name()).thenApply(v -> true);
    }

    public Collection<IslandWarp> getWarps(Island island) {
        return IslandManagerImpl.requireImpl(island).warpsSnapshot();
    }

    public Collection<IslandWarp> allPublicWarps() {
        List<IslandWarp> out = new ArrayList<>();
        for (Island isl : mgr.spatialIndex.allActiveIslands()) {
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

    public CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (impl.membership().isTrusted(targetId) || Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(false);
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline() || !mgr.isInsideIsland(target, impl)) {
            return CompletableFuture.completedFuture(false);
        }
        IslandExpelEvent expelEvent = new IslandExpelEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(expelEvent);
        if (expelEvent.isCancelled()) {
            return CompletableFuture.completedFuture(false);
        }
        mgr.evacuatePlayer(target);
        if (mgr.messages != null) {
            mgr.messages.send(target, "island.expelled");
        }
        return CompletableFuture.completedFuture(true);
    }

    public void touchActivity(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        Instant now = Instant.now();
        impl.identity().setLastActiveAt(now);
        long nowMs = now.toEpochMilli();
        Long prev = mgr.lastActivityWriteMs.get(impl.id());
        if (prev == null || nowMs - prev >= IslandManagerImpl.ACTIVITY_PERSIST_THROTTLE_MS) {
            mgr.lastActivityWriteMs.put(impl.id(), nowMs);
            mgr.storage.updateIslandIdentityMeta(
                    impl.id(), impl.identity().name(), impl.identity().description(),
                    now, impl.identity().deletedAt());
        }
    }

    public CompletableFuture<Boolean> reloadIslandFromStorage(UUID islandId) {
        return mgr.storage.queryAsync(conn -> mgr.storage.loadSingleIslandSync(islandId, mgr.permissionRegistry))
                .thenApply(loaded -> {
                    if (loaded == null || loaded.identity().status() == IslandStatus.DELETED) {
                        if (mgr.spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            mgr.spatialIndex.unindex(existingImpl);
                        }
                        mgr.softDeletedIslands.remove(islandId);
                        return false;
                    }
                    if (loaded.identity().status() == IslandStatus.SOFT_DELETED) {
                        if (mgr.spatialIndex.getIslandById(islandId).orElse(null) instanceof IslandImpl existingImpl) {
                            mgr.spatialIndex.unindex(existingImpl);
                        }
                        mgr.softDeletedIslands.put(islandId, loaded);
                        return true;
                    }
                    loaded.setMetaChangeHook(mgr.storage::queueMetaChange);
                    mgr.templateService.rebuildReverseLinks(loaded);
                    loaded.recompilePermissions(mgr.templateService::getInternal);
                    mgr.spatialIndex.index(loaded);
                    mgr.softDeletedIslands.remove(islandId);
                    return true;
                });
    }

    CompletableFuture<Void> clearAllIslandWorlds(IslandImpl impl, WorldEditEngine engine) {
        List<String> worldNames = new ArrayList<>();
        worldNames.add(impl.geometry().primaryWorld());
        if (mgr.worldManager != null) {
            for (String w : mgr.worldManager.worldsForGameMode(impl.gameModeId())) {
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

    public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius) {
        return setProtectionRadius(island, newRadius, null);
    }

    public CompletableFuture<Void> setProtectionRadius(Island island, int newRadius, @Nullable UUID actorId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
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
        final UUID payerId = resolvePayer(impl, actorId);
        final double charged;
        if (delta > 0) {
            try {
                charged = withdrawOrThrow(payerId, delta * mgr.economyConfig.get().expandRadiusCostPerBlock());
            } catch (IllegalStateException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        } else {
            charged = 0.0;
        }
        impl.geometry().setProtectionRadius(resolvedRadius);
        if (mgr.radiusChangedHook != null) {
            mgr.radiusChangedHook.accept(impl);
        }
        return mgr.storage.updateProtectionRadius(impl.id(), impl.geometry().protectionRadius())
                .whenComplete((v, err) -> {
                    if (err != null) {
                        impl.geometry().setProtectionRadius(oldRadius);
                        if (mgr.radiusChangedHook != null) {
                            mgr.radiusChangedHook.accept(impl);
                        }
                        refundEconomy(payerId, charged);
                    } else {
                        mgr.syncBus.publishIslandUpdate(impl.id());
                        CoreConfig.FeedbackSection fb = mgr.feedback();
                        mgr.playPlayerFeedback(actorId != null ? actorId : impl.owner(),
                                fb.radiusChangeSound(), fb.radiusChangeParticle());
                    }
                });
    }

    public RadiusBounds radiusBounds(Island island) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        GameModeAddon gm = mgr.gameModeLookup.apply(impl.gameModeId());
        int min = gm != null ? gm.minProtectionRadius() : 1;
        int initial = gm != null ? gm.defaultProtectionRadius() : impl.geometry().protectionRadius();
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(impl.owner()) : null;
        int effectiveMax = mgr.quotaResolver.resolveQuota(ownerPlayer, impl, "radius", impl.geometry().maxRadius());
        return RadiusBounds.resolve(min, initial, effectiveMax, impl.geometry().spacing());
    }

    public double radiusChangeCost(Island island, int newRadius) {
        CoreConfig.EconomySection ecoCfg = mgr.economyConfig.get();
        int delta = newRadius - island.geometry().protectionRadius();
        if (!ecoCfg.enabled() || !mgr.economySupplier.get().isAvailable() || delta <= 0) {
            return 0.0;
        }
        return delta * ecoCfg.expandRadiusCostPerBlock();
    }

    public CompletableFuture<Void> setMaxRadius(Island island, int newMaxRadius) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        int cap = RadiusBounds.spacingCap(impl.geometry().spacing());
        if (newMaxRadius < 1 || newMaxRadius > cap) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("RADIUS_OUT_OF_RANGE:1:" + cap));
        }
        impl.geometry().setMaxRadius(newMaxRadius);
        if (mgr.radiusChangedHook != null) {
            mgr.radiusChangedHook.accept(impl);
        }
        mgr.syncBus.publishIslandUpdate(impl.id());
        return mgr.storage.updateRadii(impl.id(), impl.geometry().protectionRadius(), impl.geometry().maxRadius());
    }

    static RadiusBounds resolveCreationRadius(GameModeAddon gm, @Nullable BlueprintBundle bundle) {
        int initial = bundle != null && bundle.initialRadius() > 0 ? bundle.initialRadius() : gm.defaultProtectionRadius();
        int max = bundle != null && bundle.maxRadius() > 0 ? bundle.maxRadius() : gm.maxProtectionRadius();
        return RadiusBounds.resolve(gm.minProtectionRadius(), initial, max, gm.islandSpacing());
    }

    private UUID resolvePayer(IslandImpl impl, @Nullable UUID actorId) {
        CoreConfig.EconomySection ecoCfg = mgr.economyConfig.get();
        if (ecoCfg.effectiveChargeTarget() == CoreConfig.ChargeTarget.ACTOR && actorId != null) {
            return actorId;
        }
        return impl.owner();
    }

    private double withdrawOrThrow(UUID payerId, double amount) {
        CoreConfig.EconomySection ecoCfg = mgr.economyConfig.get();
        EconomyService eco = mgr.economySupplier.get();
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

    void refundEconomy(UUID payerId, double amount) {
        if (amount > 0.0) {
            mgr.economySupplier.get().deposit(payerId, amount);
        }
    }

}
