package com.aether.sky.core.world;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.PendingSlotClear;
import com.aether.sky.core.grid.RecycledSlotEntry;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.island.ClusterLockCoordinator;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class PendingSlotDrainService {
    public record Status(String backend, java.util.Map<String, String> capabilities, long nextIndex, int recycled, int pending, long dirtyChunks,
                         int blocked, boolean running) {}

    private final IslandCoreState islands;
    private final HikariStorageEngine storage;
    private final PersistentChunkGuard guard;
    private final ClusterSyncBus cluster;
    private final Supplier<WorldEditEngine> engine;
    private final Executor io;
    private final AtomicReference<AtomicBoolean> current = new AtomicReference<>();

    public PendingSlotDrainService(IslandCoreState islands, HikariStorageEngine storage,
                                   PersistentChunkGuard guard, ClusterSyncBus cluster,
                                   Supplier<WorldEditEngine> engine, Executor io) {
        this.islands = islands;
        this.storage = storage;
        this.guard = guard;
        this.cluster = cluster;
        this.engine = engine;
        this.io = io;
    }

    public CompletableFuture<Status> status(GameModeAddon mode) {
        return guard.snapshot(mode).thenApplyAsync(protectedChunks -> {
            SpiralSlotAllocator allocator = islands.allocatorFor(mode.gameModeId());
            List<RecycledSlotEntry> entries;
            long next;
            if (cluster.isDistributed()) {
                try {
                    var snapshot = storage.loadSlotAllocationStateSync(mode.gameModeId());
                    next = snapshot.nextIndex();
                    entries = snapshot.recycled();
                } catch (java.sql.SQLException error) {
                    throw new CompletionException(error);
                }
            } else {
                next = allocator.currentNextIndex();
                entries = allocator.recycledSlots();
            }
            int pending = 0;
            long chunks = 0;
            for (RecycledSlotEntry entry : entries) {
                if (!entry.pendingClear().isClean()) {
                    pending++;
                    var dirty = new IslandImpl.DirtyChunksImpl();
                    dirty.deserialize(entry.pendingClear().dirtyChunksBlob());
                    chunks += dirty.dirtyWorldNames().stream().mapToLong(name -> dirty.snapshotDirtyChunks(name).size()).sum();
                }
            }
            WorldEditEngine worldEngine = engine.get();
            return new Status(worldEngine.engineId(), worldEngine.capabilities(), next, entries.size(), pending, chunks,
                    protectedChunks.blockedGridKeys().size(), current.get() != null);
        }, io);
    }

    public boolean stop() {
        AtomicBoolean task = current.get();
        return task != null && !task.getAndSet(true);
    }

    public CompletableFuture<Integer> drain(GameModeAddon mode, int maxSlots) {
        AtomicBoolean cancelled = new AtomicBoolean();
        if (!current.compareAndSet(null, cancelled)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Slot drain is already running"));
        }
        return drainNext(mode, Math.clamp(maxSlots, 1, 500), 0, cancelled)
                .whenComplete((result, error) -> current.compareAndSet(cancelled, null));
    }

    private CompletableFuture<Integer> drainNext(GameModeAddon mode, int maxSlots, int total, AtomicBoolean cancelled) {
        if (total >= maxSlots || cancelled.get()) {
            return CompletableFuture.completedFuture(total);
        }
        SpiralSlotAllocator allocator = islands.allocatorFor(mode.gameModeId());
        return guard.snapshot(mode).thenApplyAsync(snapshot -> cancelled.get() ? null : claim(mode, allocator, snapshot), io)
                .thenCompose(entry -> {
                    if (entry == null) {
                        return CompletableFuture.completedFuture(total);
                    }
                    long key = GridMath.spiralIndexToGrid(entry.spiralIndex());
                    var clear = CompletableFuture.completedFuture(null).thenCompose(ignored -> cancelled.get()
                            ? CompletableFuture.completedFuture(null)
                            : islands.clearRecycledSlotWorlds(mode, GridMath.unpackX(key), GridMath.unpackZ(key),
                            entry.pendingClear()));
                    return clear.thenCompose(ignored -> {
                        if (cancelled.get()) {
                            return CompletableFuture.completedFuture(entry);
                        }
                        return storage.clearPendingSlotData(mode.gameModeId(), entry.spiralIndex()).thenApply(v ->
                                new RecycledSlotEntry(entry.spiralIndex(), PendingSlotClear.CLEAN, entry.recycledAtMillis()));
                    }).handle((cleaned, error) -> releaseMarker(mode, entry).handle((ignored, releaseError) -> {
                        if (releaseError != null) {
                            throw new CompletionException(releaseError);
                        }
                        allocator.returnDrainSlot(error == null ? cleaned : entry);
                        if (error != null) {
                            throw new CompletionException(error);
                        }
                        return cleaned.pendingClear().isClean() ? total + 1 : total;
                    })).thenCompose(java.util.function.Function.identity()).thenCompose(count ->
                            drainNext(mode, maxSlots, count, cancelled));
                });
    }

    private RecycledSlotEntry claim(GameModeAddon mode, SpiralSlotAllocator allocator,
                                    PersistentChunkGuard.Snapshot snapshot) {
        String id = mode.gameModeId();
        boolean distributed = cluster.isDistributed();
        String lock = "slot:" + id;
        if (distributed && !ClusterLockCoordinator.acquireWithRetry(cluster, lock, Duration.ofSeconds(15), 5, 150L).join()) {
            throw new IllegalStateException("Slot allocation is busy for " + id);
        }
        try {
            if (distributed) {
                islands.refreshAllocator(id, allocator);
            }
            RecycledSlotEntry entry = allocator.claimNextDirtyRecycledForDrain(key -> !snapshot.blockedGridKeys().contains(key));
            if (entry != null && distributed) {
                try {
                    storage.setSystemMeta(marker(mode, entry), cluster.nodeId()).join();
                } catch (RuntimeException error) {
                    allocator.returnDrainSlot(entry);
                    throw error;
                }
            }
            return entry;
        } catch (java.sql.SQLException error) {
            throw new CompletionException(error);
        } finally {
            if (distributed) {
                cluster.releaseLock(lock);
            }
        }
    }

    private CompletableFuture<Void> releaseMarker(GameModeAddon mode, RecycledSlotEntry entry) {
        return cluster.isDistributed() ? storage.setSystemMeta(marker(mode, entry), null)
                : CompletableFuture.completedFuture(null);
    }

    private static String marker(GameModeAddon mode, RecycledSlotEntry entry) {
        return "slot-drain:" + mode.gameModeId() + ":" + entry.spiralIndex();
    }
}
