package com.aether.sky.core.grid;

import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GridMathAndSpatialIndexTest {

    @Test
    void gridMathMapsPositiveAndNegativeCoordinatesWithoutOverlap() {
        int spacing = 512;
        assertEquals(0, GridMath.blockToGridCoord(0, spacing));
        assertEquals(0, GridMath.blockToGridCoord(255, spacing));
        assertEquals(1, GridMath.blockToGridCoord(256, spacing));
        assertEquals(0, GridMath.blockToGridCoord(-256, spacing));
        assertEquals(-1, GridMath.blockToGridCoord(-257, spacing));

        long packed = GridMath.pack(-17, 42);
        assertEquals(-17, GridMath.unpackX(packed));
        assertEquals(42, GridMath.unpackZ(packed));

        Set<Long> seen = new HashSet<>();
        for (long i = 0; i < 10_000; i++) {
            long cell = GridMath.spiralIndexToGrid(i);
            assertTrue(seen.add(cell), "Duplicate spiral coordinate at index " + i);
        }
        assertEquals(GridMath.pack(0, 0), GridMath.spiralIndexToGrid(0));
    }

    @Test
    void spiralAllocatorReusesLowestRecycledSlotFirst() {
        SpiralSlotAllocator alloc = new SpiralSlotAllocator();
        alloc.initialize(0L, List.of(), List.of(), 512);

        var s0 = alloc.claimNext();
        var s1 = alloc.claimNext();
        var s2 = alloc.claimNext();
        assertEquals(0L, s0.spiralIndex());
        assertEquals(1L, s1.spiralIndex());
        assertEquals(2L, s2.spiralIndex());

        alloc.releaseSlot(s1.spiralIndex(), s1.gridX(), s1.gridZ());
        alloc.releaseSlot(s0.spiralIndex(), s0.gridX(), s0.gridZ());

        var reused0 = alloc.claimNext();
        assertTrue(reused0.recycled());
        assertEquals(0L, reused0.spiralIndex());

        var reused1 = alloc.claimNext();
        assertTrue(reused1.recycled());
        assertEquals(1L, reused1.spiralIndex());

        var fresh = alloc.claimNext();
        assertFalse(fresh.recycled());
        assertEquals(3L, fresh.spiralIndex());
    }

    @Test
    void spatialIndexSupportsBoundsChecksAndConcurrentReads() throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex index = new SpatialIslandIndex();

        UUID owner = UUID.randomUUID();
        IslandImpl isl = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                1L, "skyblock", 1, 0, 512, 100, 0, 512, 64, 200, owner, registry
        );
        index.index(isl);

        assertTrue(index.getIslandAt("skyblock", 512, 0).isPresent());
        assertTrue(index.getIslandAt("skyblock", 512 + 64, -64).isPresent());
        assertTrue(index.getIslandAt("skyblock", 512 + 65, 0).isEmpty());
        assertTrue(index.getIslandAt("other_world", 512, 0).isEmpty());

        int threads = 8;
        CountDownLatch latch = new CountDownLatch(threads);
        AtomicInteger hits = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                pool.submit(() -> {
                    try {
                        for (int i = 0; i < 500; i++) {
                            if (index.getIslandAt("skyblock", 512, 0).isPresent()) {
                                hits.incrementAndGet();
                            }
                            if (i % 100 == 0) {
                                IslandImpl extra = new IslandImpl(
                                        UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                                        10L + tid * 10L + i, "skyblock", 10 + tid, 10 + i,
                                        (10 + tid) * 512, 100, (10 + i) * 512, 512, 64, 200,
                                        UUID.randomUUID(), registry
                                );
                                index.index(extra);
                            }
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await();
        }
        assertEquals(threads * 500, hits.get());
    }

    @Test
    void spatialIndexWorldAliasesShareGridAcrossDimensions() {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex index = new SpatialIslandIndex();
        index.registerWorldAlias("sky", "sky_nether");
        index.registerWorldAlias("sky", "sky_the_end");

        IslandImpl isl = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                1L, "sky", 1, 0, 512, 100, 0, 512, 64, 200, UUID.randomUUID(), registry
        );
        index.index(isl);

        assertEquals(isl.id(), index.getIslandAt("sky", 512, 0).orElseThrow().id());
        assertEquals(isl.id(), index.getIslandAt("sky_nether", 512, 0).orElseThrow().id());
        assertEquals(isl.id(), index.getIslandAt("sky_the_end", 512, 0).orElseThrow().id());
        assertTrue(index.getIslandAt("sky_nether", 512 + 65, 0).isEmpty());

        index.unindex(isl);
        assertTrue(index.getIslandAt("sky_nether", 512, 0).isEmpty());
        assertTrue(index.getIslandAt("sky_the_end", 512, 0).isEmpty());
    }
}
