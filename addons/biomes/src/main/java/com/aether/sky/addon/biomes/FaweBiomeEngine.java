package com.aether.sky.addon.biomes;

import com.aether.sky.api.AetherSkyProvider;
import com.fastasyncworldedit.core.extent.processor.lighting.RelightMode;
import com.fastasyncworldedit.core.util.TaskManager;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.biome.BiomeTypes;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Classload-isolated async FastAsyncWorldEdit biome engine.
 * <p>
 * Runs completely off the main server thread via FAWE's {@link TaskManager#async(Runnable)},
 * disables history/undo ({@code changeSetNull}) and relighting ({@code RelightMode.NONE}),
 * iterates exact 4x4x4 biome cells (64x fewer calls than per-block loops with zero boundary gaps),
 * and pushes seamless biome-only client updates via {@link ClientBiomeRefresher}.
 */
final class FaweBiomeEngine implements BiomeMutationEngine {

    private final AetherSkyProvider api;

    FaweBiomeEngine(AetherSkyProvider api) {
        this.api = api;
    }

    static boolean isFawePresent() {
        if (Bukkit.getServer() == null) {
            return false;
        }
        if (!Bukkit.getPluginManager().isPluginEnabled("FastAsyncWorldEdit")) {
            return false;
        }
        try {
            Class.forName("com.fastasyncworldedit.core.util.TaskManager");
            Class.forName("com.sk89q.worldedit.EditSession");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public String backendId() {
        return "fawe";
    }

    @Override
    public boolean isAvailable(boolean isFolia, BiomesConfig config) {
        if (isFolia && !config.allowFaweOnFolia()) {
            return false;
        }
        return isFawePresent();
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
        com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
        BiomeType weBiome = adaptBiome(biome, biomeKey);
        if (weBiome == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("FAWE does not recognize biome: " + biomeKey));
        }

        List<long[]> allChunks = bounds.chunkCoords();
        boolean onlyLoaded = config.faweOnlyLoadedChunks() && scope == BiomeScope.ISLAND;
        List<long[]> targetChunks;
        if (onlyLoaded) {
            targetChunks = new ArrayList<>();
            for (long[] pair : allChunks) {
                if (world.isChunkLoaded((int) pair[0], (int) pair[1])) {
                    targetChunks.add(pair);
                }
            }
            if (targetChunks.isEmpty()) {
                return CompletableFuture.completedFuture(new MutationStats(backendId(), 0, 0L));
            }
        } else {
            targetChunks = allChunks;
        }

        CompletableFuture<Integer> mutated = new CompletableFuture<>();
        Runnable asyncWork = () -> {
            try (EditSession session = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(weWorld)
                    .fastMode(true)
                    .changeSetNull()
                    .limitUnlimited()
                    .relightMode(RelightMode.NONE)
                    .checkMemory(false)
                    .build()) {
                int minCellY = bounds.minCellY();
                int maxCellY = bounds.maxCellY();
                if (onlyLoaded) {
                    for (long[] pair : targetChunks) {
                        int chunkMinX = Math.max(bounds.minX(), (int) pair[0] << 4);
                        int chunkMaxX = Math.min(bounds.maxX(), ((int) pair[0] << 4) + 15);
                        int chunkMinZ = Math.max(bounds.minZ(), (int) pair[1] << 4);
                        int chunkMaxZ = Math.min(bounds.maxZ(), ((int) pair[1] << 4) + 15);
                        writeAlignedCells(session, weBiome,
                                chunkMinX, chunkMaxX, bounds.minY(), bounds.maxY(), chunkMinZ, chunkMaxZ,
                                minCellY, maxCellY);
                    }
                } else {
                    writeAlignedCells(session, weBiome,
                            bounds.minX(), bounds.maxX(), bounds.minY(), bounds.maxY(), bounds.minZ(), bounds.maxZ(),
                            minCellY, maxCellY);
                }
                session.flushQueue();
                mutated.complete(targetChunks.size());
            } catch (Throwable ex) {
                mutated.completeExceptionally(ex);
            }
        };

        TaskManager tm = TaskManager.taskManager();
        if (tm != null) {
            tm.async(asyncWork);
        } else {
            api.executors().io().execute(asyncWork);
        }

        return mutated.thenCompose(chunksCount -> {
            if (!config.seamlessClientRefresh()) {
                long elapsed = (System.nanoTime() - startNano) / 1_000_000L;
                return CompletableFuture.completedFuture(new MutationStats(backendId(), chunksCount, elapsed));
            }
            return ClientBiomeRefresher.refreshObservedChunks(api.plugin(), api.isFolia(), world, targetChunks)
                    .handle((refreshed, err) -> {
                        long elapsed = (System.nanoTime() - startNano) / 1_000_000L;
                        return new MutationStats(backendId(), chunksCount, elapsed);
                    });
        });
    }

    private static void writeAlignedCells(
            EditSession session,
            BiomeType weBiome,
            int minX,
            int maxX,
            int minY,
            int maxY,
            int minZ,
            int maxZ,
            int minCellY,
            int maxCellY
    ) {
        int minCellX = minX >> 2;
        int maxCellX = maxX >> 2;
        int minCellZ = minZ >> 2;
        int maxCellZ = maxZ >> 2;
        for (int cx = minCellX; cx <= maxCellX; cx++) {
            int bx = Math.max(minX, Math.min(maxX, cx << 2));
            for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                int bz = Math.max(minZ, Math.min(maxZ, cz << 2));
                for (int cy = minCellY; cy <= maxCellY; cy++) {
                    int by = Math.max(minY, Math.min(maxY, cy << 2));
                    session.setBiome(bx, by, bz, weBiome);
                }
            }
        }
    }

    private static BiomeType adaptBiome(Biome biome, NamespacedKey biomeKey) {
        try {
            BiomeType adapted = BukkitAdapter.adapt(biome);
            if (adapted != null) {
                return adapted;
            }
        } catch (Throwable ignored) {
        }
        return BiomeTypes.get(biomeKey.asString());
    }
}
