package com.aether.sky.addon.biomes;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Seamless client-side biome refresher.
 * <p>
 * On Paper/Folia 1.21.4+, prefers Minecraft's native {@code ClientboundChunksBiomesPacket} path
 * ({@code ServerChunkCache.chunkMap.resendBiomesForChunks(List<ChunkAccess>)}) so players viewing
 * modified chunks see foliage/grass/sky/weather changes instantaneously with zero chunk flicker or
 * block/entity re-transmission. Falls back gracefully to {@link World#refreshChunk(int, int)} if
 * internal server signatures change in future versions.
 */
final class ClientBiomeRefresher {

    private static volatile boolean initialized;
    private static volatile @Nullable Method craftWorldGetHandle;
    private static volatile @Nullable Method serverLevelGetChunkSource;
    private static volatile @Nullable Field chunkSourceChunkMap;
    private static volatile @Nullable Method chunkMapResendBiomes;
    private static volatile @Nullable Method craftChunkGetHandle;
    private static volatile @Nullable Object fullChunkStatus;

    private ClientBiomeRefresher() {
    }

    /**
     * Refreshes only loaded chunks currently observed by at least one online player.
     */
    static CompletableFuture<Integer> refreshObservedChunks(
            @Nullable Plugin plugin,
            boolean isFolia,
            World world,
            List<long[]> chunkCoords
    ) {
        if (plugin == null || !plugin.isEnabled() || Bukkit.getServer() == null || chunkCoords.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        if (isFolia) {
            List<CompletableFuture<Integer>> perChunk = new ArrayList<>(chunkCoords.size());
            for (long[] pair : chunkCoords) {
                int cx = (int) pair[0];
                int cz = (int) pair[1];
                CompletableFuture<Integer> one = new CompletableFuture<>();
                Bukkit.getRegionScheduler().execute(plugin, world, cx, cz, () -> {
                    try {
                        if (world.isChunkLoaded(cx, cz) && !world.getPlayersSeeingChunk(cx, cz).isEmpty()) {
                            Chunk chunk = world.getChunkAt(cx, cz);
                            refreshLoadedChunksOnOwningThread(world, List.of(chunk));
                            one.complete(1);
                        } else {
                            one.complete(0);
                        }
                    } catch (Throwable ignored) {
                        one.complete(0);
                    }
                });
                perChunk.add(one);
            }
            return CompletableFuture.allOf(perChunk.toArray(CompletableFuture[]::new))
                    .thenApply(v -> perChunk.stream().mapToInt(CompletableFuture::join).sum());
        }

        CompletableFuture<Integer> done = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                List<Chunk> observed = new ArrayList<>();
                for (long[] pair : chunkCoords) {
                    int cx = (int) pair[0];
                    int cz = (int) pair[1];
                    if (world.isChunkLoaded(cx, cz) && !world.getPlayersSeeingChunk(cx, cz).isEmpty()) {
                        observed.add(world.getChunkAt(cx, cz));
                    }
                }
                if (!observed.isEmpty()) {
                    refreshLoadedChunksOnOwningThread(world, observed);
                }
                done.complete(observed.size());
            } catch (Throwable ignored) {
                done.complete(0);
            }
        };
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getGlobalRegionScheduler().execute(plugin, task);
        }
        return done;
    }

    /**
     * Refreshes a single chunk already running on its owning region/main thread.
     */
    static void refreshLoadedChunkOnOwningThread(World world, Chunk chunk) {
        if (world == null || chunk == null) {
            return;
        }
        try {
            if (chunk.getPlayersSeeingChunk().isEmpty()) {
                return;
            }
            refreshLoadedChunksOnOwningThread(world, List.of(chunk));
        } catch (Throwable ignored) {
        }
    }

    private static void refreshLoadedChunksOnOwningThread(World world, List<Chunk> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        if (trySendNativeBiomePacket(world, chunks)) {
            return;
        }
        for (Chunk chunk : chunks) {
            try {
                world.refreshChunk(chunk.getX(), chunk.getZ());
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean trySendNativeBiomePacket(World world, List<Chunk> chunks) {
        ensureHandles(world, chunks.getFirst());
        Method getHandle = craftWorldGetHandle;
        Method getChunkSource = serverLevelGetChunkSource;
        Field chunkMapField = chunkSourceChunkMap;
        Method resendBiomes = chunkMapResendBiomes;
        Method chunkHandle = craftChunkGetHandle;
        if (getHandle == null || getChunkSource == null || chunkMapField == null || resendBiomes == null || chunkHandle == null) {
            return false;
        }
        try {
            Object serverLevel = getHandle.invoke(world);
            Object chunkSource = getChunkSource.invoke(serverLevel);
            Object chunkMap = chunkMapField.get(chunkSource);
            if (chunkMap == null) {
                return false;
            }
            List<Object> nmsChunks = new ArrayList<>(chunks.size());
            for (Chunk chunk : chunks) {
                Object nmsChunk = chunkHandle.getParameterCount() == 1
                        ? chunkHandle.invoke(chunk, fullChunkStatus)
                        : chunkHandle.invoke(chunk);
                if (nmsChunk != null) {
                    nmsChunks.add(nmsChunk);
                }
            }
            if (nmsChunks.isEmpty()) {
                return true;
            }
            resendBiomes.invoke(chunkMap, nmsChunks);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureHandles(World sampleWorld, Chunk sampleChunk) {
        if (initialized) {
            return;
        }
        synchronized (ClientBiomeRefresher.class) {
            if (initialized) {
                return;
            }
            try {
                Method cwHandle = sampleWorld.getClass().getMethod("getHandle");
                Object serverLevel = cwHandle.invoke(sampleWorld);
                if (serverLevel == null) {
                    return;
                }
                Method getSource = serverLevel.getClass().getMethod("getChunkSource");
                Object chunkSource = getSource.invoke(serverLevel);
                if (chunkSource == null) {
                    return;
                }
                Field mapField = findChunkMapField(chunkSource.getClass());
                if (mapField == null) {
                    return;
                }
                mapField.setAccessible(true);
                Object chunkMap = mapField.get(chunkSource);
                if (chunkMap == null) {
                    return;
                }
                Method resend = findResendBiomesMethod(chunkMap.getClass());
                if (resend == null) {
                    return;
                }
                resend.setAccessible(true);

                Method chHandle = findCraftChunkHandleMethod(sampleChunk.getClass());
                Object fullStatus = null;
                if (chHandle != null && chHandle.getParameterCount() == 1) {
                    fullStatus = resolveFullChunkStatus(chHandle.getParameterTypes()[0]);
                    if (fullStatus == null) {
                        chHandle = null;
                    }
                }
                if (chHandle == null) {
                    return;
                }
                chHandle.setAccessible(true);

                craftWorldGetHandle = cwHandle;
                serverLevelGetChunkSource = getSource;
                chunkSourceChunkMap = mapField;
                chunkMapResendBiomes = resend;
                craftChunkGetHandle = chHandle;
                fullChunkStatus = fullStatus;
            } catch (Throwable ignored) {
                // Gracefully falls back to World#refreshChunk
            } finally {
                initialized = true;
            }
        }
    }

    private static @Nullable Field findChunkMapField(Class<?> chunkSourceClass) {
        try {
            return chunkSourceClass.getField("chunkMap");
        } catch (NoSuchFieldException ignored) {
        }
        for (Class<?> c = chunkSourceClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equals("chunkMap") || findResendBiomesMethod(f.getType()) != null) {
                    return f;
                }
            }
        }
        return null;
    }

    private static @Nullable Method findResendBiomesMethod(Class<?> type) {
        for (Method m : type.getMethods()) {
            if (m.getName().equals("resendBiomesForChunks") && m.getParameterCount() == 1
                    && List.class.isAssignableFrom(m.getParameterTypes()[0])) {
                return m;
            }
        }
        return null;
    }

    private static @Nullable Method findCraftChunkHandleMethod(Class<?> craftChunkClass) {
        for (Method m : craftChunkClass.getMethods()) {
            if (m.getName().equals("getHandle") && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].getSimpleName().contains("ChunkStatus")) {
                return m;
            }
        }
        try {
            return craftChunkClass.getMethod("getHandle");
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static @Nullable Object resolveFullChunkStatus(Class<?> chunkStatusClass) {
        try {
            Field full = chunkStatusClass.getField("FULL");
            return full.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
