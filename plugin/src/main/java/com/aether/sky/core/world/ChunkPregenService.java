package com.aether.sky.core.world;

import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Folia-safe asynchronous chunk pre-generator that warms upcoming spiral island slots
 * in bounded batches to smooth peak island creation latency.
 */
public final class ChunkPregenService {

    public record PregenStatus(boolean running, String worldName, int completedChunks, int totalChunks) {
    }

    private final AetherScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicInteger completed = new AtomicInteger(0);
    private final AtomicInteger total = new AtomicInteger(0);
    private volatile String activeWorld = "";

    public ChunkPregenService(Plugin plugin) {
        this.scheduler = new AetherScheduler(plugin);
    }

    public PregenStatus status() {
        return new PregenStatus(running.get(), activeWorld, completed.get(), total.get());
    }

    public boolean cancel() {
        if (!running.get()) {
            return false;
        }
        cancelled.set(true);
        return true;
    }

    public CompletableFuture<PregenStatus> pregenUpcomingSlots(
            GameModeAddon gameMode,
            SpiralSlotAllocator allocator,
            int slotCount,
            int chunkRadiusPerSlot
    ) {
        if (!running.compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(new IllegalStateException("PREGEN_ALREADY_RUNNING"));
        }
        String worldName = gameMode.primaryWorldSpec().worldName();
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            running.set(false);
            return CompletableFuture.failedFuture(new IllegalStateException("WORLD_NOT_LOADED:" + worldName));
        }

        cancelled.set(false);
        completed.set(0);
        activeWorld = worldName;

        int spacing = gameMode.islandSpacing();
        long startIdx = allocator.currentNextIndex();
        int r = Math.max(0, Math.min(chunkRadiusPerSlot, 6));
        Deque<long[]> queue = new ArrayDeque<>();
        for (int i = 0; i < Math.max(1, slotCount); i++) {
            long packed = GridMath.spiralIndexToGrid(startIdx + i);
            int centerCx = GridMath.gridToCenterBlock(GridMath.unpackX(packed), spacing) >> 4;
            int centerCz = GridMath.gridToCenterBlock(GridMath.unpackZ(packed), spacing) >> 4;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    queue.add(new long[]{centerCx + dx, centerCz + dz});
                }
            }
        }
        total.set(queue.size());

        CompletableFuture<PregenStatus> result = new CompletableFuture<>();
        drainNextBatch(world, queue, 4, result);
        return result;
    }

    private void drainNextBatch(World world, Deque<long[]> queue, int batchSize, CompletableFuture<PregenStatus> result) {
        if (cancelled.get() || queue.isEmpty()) {
            running.set(false);
            result.complete(status());
            return;
        }
        int count = Math.min(batchSize, queue.size());
        CompletableFuture<?>[] futures = new CompletableFuture<?>[count];
        for (int i = 0; i < count; i++) {
            long[] c = queue.poll();
            futures[i] = world.getChunkAtAsync((int) c[0], (int) c[1], true)
                    .whenComplete((chunk, err) -> completed.incrementAndGet());
        }
        CompletableFuture.allOf(futures).whenComplete((v, err) ->
                scheduler.runAsync(() -> drainNextBatch(world, queue, batchSize, result))
        );
    }
}
