package com.aether.sky.core.grid;

import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.IntPredicate;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpatialLookupBenchmarkTest {
    private static final int SAMPLES = 1 << 20;
    private static final int PROBES = 16;

    @Test
    void measuresRepeatedChunkLookupsAgainstThePreviousGridAlgorithm() {
        var index = new SpatialIslandIndex();
        var registry = new PermissionRegistryImpl();
        long[][] shards = new long[64][];
        long[] keys = LongStream.range(-2048, 2048).map(x -> GridMath.pack((int) x, 0)).toArray();
        for (int shard = 0; shard < shards.length; shard++) {
            int bucket = shard;
            shards[shard] = Arrays.stream(keys).filter(key -> oldShard(key) == bucket).sorted().toArray();
        }
        for (int gx = -2048; gx < 2048; gx++) {
            index.index(new IslandImpl(UUID.randomUUID(), "classic", Instant.EPOCH, IslandStatus.ACTIVE,
                    gx + 2048L, "sky", gx, 0, GridMath.gridToCenterBlock(gx, 32), 100, 256,
                    32, 8, 24, UUID.randomUUID(), registry));
        }

        int[] oldX = new int[PROBES];
        int[] chunkX = new int[PROBES];
        for (int probe = 0; probe < PROBES; probe++) {
            oldX[probe] = (probe * 127 - 1024) * 512 + ((probe & 1) == 0 ? 32 : 96);
            chunkX[probe] = (oldX[probe] + 256) >> 4;
        }
        IntPredicate old = x -> {
            int gx = Math.floorDiv(x + 256, 512);
            long key = GridMath.pack(gx, 0);
            return Arrays.binarySearch(shards[oldShard(key)], key) >= 0 && Math.abs(x - gx * 512) <= 63;
        };
        IntPredicate cached = cx -> index.findIslandAtChunk("sky", cx, 16) != null;

        for (int round = 0; round < 5; round++) {
            run(oldX, old, false);
            run(chunkX, cached, false);
            run(chunkX, cached, true);
        }
        var baseline = measure(oldX, old, false);
        var directCache = measure(chunkX, cached, false);
        var sameChunk = measure(chunkX, cached, true);
        assertEquals(SAMPLES / 2, baseline.hits());
        assertEquals(baseline.hits(), directCache.hits());
        assertEquals(baseline.hits(), sameChunk.hits());
        System.out.printf("Synthetic spatial lookup: old %s, cached %s, same-chunk %s%n",
                baseline, directCache, sameChunk);
    }

    private static int oldShard(long key) {
        long hash = (key ^ (key >>> 33)) * 0xff51afd7ed558ccdL;
        return (int) (hash ^ (hash >>> 33)) & 63;
    }

    private static int run(int[] probes, IntPredicate lookup, boolean skipRepeated) {
        int hits = 0;
        int previous = Integer.MIN_VALUE;
        boolean hit = false;
        for (int sample = 0; sample < SAMPLES; sample++) {
            int coordinate = probes[(sample >>> 3) & (PROBES - 1)];
            if (!skipRepeated || coordinate != previous) {
                hit = lookup.test(coordinate);
                previous = coordinate;
            }
            if (hit) hits++;
        }
        return hits;
    }

    private static Result measure(int[] probes, IntPredicate lookup, boolean skipRepeated) {
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        long thread = Thread.currentThread().threadId();
        long allocated = bean == null ? -1 : bean.getThreadAllocatedBytes(thread);
        long start = System.nanoTime();
        int hits = run(probes, lookup, skipRepeated);
        double nsPerQuery = (System.nanoTime() - start) / (double) SAMPLES;
        double bytesPerQuery = allocated < 0 ? -1 : (bean.getThreadAllocatedBytes(thread) - allocated) / (double) SAMPLES;
        return new Result(hits, nsPerQuery, bytesPerQuery);
    }

    private record Result(int hits, double nsPerQuery, double bytesPerQuery) {}
}
