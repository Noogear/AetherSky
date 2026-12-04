package com.aether.sky.addon.biomes;

import com.aether.sky.api.AetherSkyProvider;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Folia-native throttled biome mutation backend (used on Folia or whenever FAWE is unavailable).
 * <p>
 * Processes chunks in bounded per-tick batches via {@code world.getChunkAtAsync}, writes exact
 * 4x4x4 biome grid cells without boundary omissions, and immediately pushes seamless client biome
 * updates on each chunk's owning region thread.
 */
final class NativeFoliaBiomeEngine implements BiomeMutationEngine {

    private final AetherSkyProvider api;

    NativeFoliaBiomeEngine(AetherSkyProvider api) {
        this.api = api;
    }

    @Override
    public String backendId() {
        return "native-folia";
    }

    @Override
    public boolean isAvailable(boolean isFolia, BiomesConfig config) {
        return true;
    }

    @Override
    public CompletableFuture<MutationStats> applyBiome(
            World world,
            BiomeBounds bounds,
            Biome biome,
            NamespacedKey biomeKey,
            BiomeScope scope,
            BiomesConfig config
    ) {
        long startNano = System.nanoTime();
        Deque<long[]> queue = new ArrayDeque<>(bounds.chunkCoords());
        if (queue.isEmpty()) {
            return CompletableFuture.completedFuture(new MutationStats(backendId(), 0, 0L));
        }

        // For CHUNK and RANGE scopes, always load the targeted chunks; for full ISLAND scope honor config.
        boolean generateMissing = scope != BiomeScope.ISLAND || config.nativeGenerateUnloadedChunks();
        int batchCap = Math.max(1, config.nativeChunksPerTick());
        boolean refresh = config.seamlessClientRefresh();
        AtomicInteger updatedChunks = new AtomicInteger(0);
        CompletableFuture<MutationStats> done = new CompletableFuture<>();

        drainBatch(world, bounds, biome, generateMissing, batchCap, refresh, queue, updatedChunks, startNano, done);
        return done;
    }

    private void drainBatch(
            World world,
            BiomeBounds bounds,
            Biome biome,
            boolean generateMissing,
            int batchCap,
            boolean refresh,
            Deque<long[]> queue,
            AtomicInteger updatedChunks,
            long startNano,
            CompletableFuture<MutationStats> done
    ) {
        List<CompletableFuture<Void>> batch = new ArrayList<>(Math.min(batchCap, queue.size()));
        for (int i = 0; i < batchCap && !queue.isEmpty(); i++) {
            long[] pair = queue.poll();
            int cx = (int) pair[0];
            int cz = (int) pair[1];
            CompletableFuture<Void> chunkFuture = world.getChunkAtAsync(cx, cz, generateMissing)
                    .thenAccept(chunk -> {
                        if (chunk == null) {
                            return;
                        }
                        applyToLoadedChunk(world, chunk, bounds, biome, refresh);
                        updatedChunks.incrementAndGet();
                    });
            batch.add(chunkFuture);
        }

        CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            if (err != null) {
                done.completeExceptionally(err);
                return;
            }
            if (queue.isEmpty()) {
                long elapsed = (System.nanoTime() - startNano) / 1_000_000L;
                done.complete(new MutationStats(backendId(), updatedChunks.get(), elapsed));
                return;
            }
            Plugin plugin = api.plugin();
            if (plugin != null && plugin.isEnabled() && Bukkit.getServer() != null) {
                Bukkit.getGlobalRegionScheduler().runDelayed(
                        plugin,
                        task -> drainBatch(world, bounds, biome, generateMissing, batchCap, refresh,
                                queue, updatedChunks, startNano, done),
                        1L
                );
            } else {
                drainBatch(world, bounds, biome, generateMissing, batchCap, refresh,
                        queue, updatedChunks, startNano, done);
            }
        });
    }

    static void applyToLoadedChunk(World world, Chunk chunk, BiomeBounds bounds, Biome biome, boolean refresh) {
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int bx0 = Math.max(bounds.minX(), baseX);
        int bx1 = Math.min(bounds.maxX(), baseX + 15);
        int bz0 = Math.max(bounds.minZ(), baseZ);
        int bz1 = Math.min(bounds.maxZ(), baseZ + 15);
        if (bx0 > bx1 || bz0 > bz1) {
            return;
        }
        int minCellX = bx0 >> 2;
        int maxCellX = bx1 >> 2;
        int minCellZ = bz0 >> 2;
        int maxCellZ = bz1 >> 2;
        int minCellY = bounds.minCellY();
        int maxCellY = bounds.maxCellY();
        for (int cx = minCellX; cx <= maxCellX; cx++) {
            int wx = Math.max(bx0, Math.min(bx1, cx << 2));
            for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                int wz = Math.max(bz0, Math.min(bz1, cz << 2));
                for (int cy = minCellY; cy <= maxCellY; cy++) {
                    int wy = bounds.clampYForCell(cy);
                    world.setBiome(wx, wy, wz, biome);
                }
            }
        }
        if (refresh) {
            ClientBiomeRefresher.refreshLoadedChunkOnOwningThread(world, chunk);
        }
    }
}
