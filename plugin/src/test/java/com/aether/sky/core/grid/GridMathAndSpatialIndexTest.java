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
        for (int spacing : List.of(16, 24, 32, 33, 64)) {
            for (int grid : List.of(-2, -1, 0, 1, 2)) {
                int min = GridMath.gridToSlotMinChunk(grid, spacing);
                int shift = GridMath.spacingShift(spacing);
                for (int chunk : new int[]{min - 1, min, min + spacing - 1, min + spacing}) {
                    int expected = Math.floorDiv(chunk, spacing);
                    assertEquals(expected, GridMath.chunkToGridCoord(chunk, spacing));
                    if (shift >= 0) assertEquals(expected, chunk >> shift);
                }
                for (int size = 1; size <= spacing; size++) {
                    int center = GridMath.gridToCenterBlock(grid, spacing);
                    var g = new IslandImpl(UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                            0, "sky", grid, grid, center, 100, center, spacing, size, spacing,
                            UUID.randomUUID(), new PermissionRegistryImpl()).geometry();
                    assertEquals(0, g.minBlockX() & 15);
                    assertEquals(15, g.maxBlockX() & 15);
                    assertEquals(size << 4, g.maxBlockX() - g.minBlockX() + 1);
                    assertTrue(g.contains(center, center));
                    assertTrue(g.minChunkX() >= min);
                    assertTrue(g.maxChunkX() < min + spacing);
                    if (spacing == 32) {
                        assertEquals(grid, g.minChunkX() >> 5);
                        assertEquals(grid, g.maxChunkX() >> 5);
                    }
                }
            }
        }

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
        alloc.initialize(0L, List.of(), List.of());

        var s0 = alloc.claimNext(key -> true, 16);
        var s1 = alloc.claimNext(key -> true, 16);
        var s2 = alloc.claimNext(key -> true, 16);
        assertEquals(0L, s0.spiralIndex());
        assertEquals(1L, s1.spiralIndex());
        assertEquals(2L, s2.spiralIndex());

        alloc.releaseSlot(s1.spiralIndex(), PendingSlotClear.CLEAN);
        alloc.releaseSlot(s0.spiralIndex(), PendingSlotClear.CLEAN);

        var reused0 = alloc.claimNext(key -> true, 16);
        assertTrue(reused0.recycled());
        assertEquals(0L, reused0.spiralIndex());

        var reused1 = alloc.claimNext(key -> true, 16);
        assertTrue(reused1.recycled());
        assertEquals(1L, reused1.spiralIndex());

        var fresh = alloc.claimNext(key -> true, 16);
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
                1L, "skyblock", 1, 0, 768, 100, 256, 32, 8, 24, owner, registry
        );
        index.index(isl);

        assertTrue(index.getIslandAt("skyblock", 768, 256).isPresent());
        assertTrue(index.getIslandAt("skyblock", 831, 192).isPresent());
        assertTrue(index.getIslandAt("skyblock", 832, 256).isEmpty());
        assertTrue(index.getIslandAt("other_world", 768, 256).isEmpty());

        int threads = 8;
        CountDownLatch latch = new CountDownLatch(threads);
        AtomicInteger hits = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                pool.submit(() -> {
                    try {
                        for (int i = 0; i < 500; i++) {
                            if (index.getIslandAt("skyblock", 768, 256).isPresent()) {
                                hits.incrementAndGet();
                            }
                            if (i % 100 == 0) {
                                IslandImpl extra = new IslandImpl(
                                        UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                                        10L + tid * 10L + i, "skyblock", 10 + tid, 10 + i,
                                        (10 + tid) * 512 + 256, 100, (10 + i) * 512 + 256, 32, 8, 24,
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
                1L, "sky", 1, 0, 768, 100, 256, 32, 8, 24, UUID.randomUUID(), registry
        );
        index.index(isl);

        assertEquals(isl.id(), index.getIslandAt("sky", 768, 256).orElseThrow().id());
        assertEquals(isl.id(), index.getIslandAt("sky_nether", 768, 256).orElseThrow().id());
        assertEquals(isl.id(), index.getIslandAt("sky_the_end", 768, 256).orElseThrow().id());
        assertTrue(index.getIslandAt("sky_nether", 832, 256).isEmpty());

        index.unindex(isl);
        assertTrue(index.getIslandAt("sky_nether", 768, 256).isEmpty());
        assertTrue(index.getIslandAt("sky_the_end", 768, 256).isEmpty());
    }
    @Test
    void chunkCacheInvalidatesHitsAndMissesOnEveryGeometryChange() {
        var index = new SpatialIslandIndex();
        index.registerWorldAlias("sky", "sky_nether");
        var island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, UUID.randomUUID(),
                new PermissionRegistryImpl());
        assertTrue(index.getIslandAtChunk("sky_nether", 16, 16).isEmpty());
        int epoch = index.worldGeometryEpoch("sky");
        index.index(island);
        assertTrue(index.worldGeometryEpoch("sky_nether") > epoch);
        assertSame(island, index.getIslandAtChunk("sky_nether", 16, 16).orElseThrow());
        assertTrue(index.getIslandAtChunk("sky", 20, 16).isEmpty());
        island.geometry().setSizeChunks(9);
        index.notifyGeometryChanged(island);
        assertSame(island, index.getIslandAtChunk("sky", 20, 16).orElseThrow());
        island.geometry().setSizeChunks(1);
        index.notifyGeometryChanged(island);
        assertTrue(index.getIslandAtChunk("sky", 20, 16).isEmpty());
        island.identity().setStatus(IslandStatus.SOFT_DELETED);
        index.syncActiveStatus(island);
        assertTrue(index.getIslandAtChunk("sky_nether", 16, 16).isEmpty());
        island.identity().setStatus(IslandStatus.ACTIVE);
        index.syncActiveStatus(island);
        assertSame(island, index.getIslandAtChunk("sky", 16, 16).orElseThrow());
        index.unindex(island);
        assertTrue(index.getIslandAtChunk("sky", 16, 16).isEmpty());
    }
    @Test
    void protectionDefersRecycledSlotsAndFailedScanPreservesNextIndex() {
        var allocator = new SpiralSlotAllocator();
        var pending = new PendingSlotClear(new byte[]{1}, java.util.Set.of("sky"));
        allocator.initialize(1, List.of(new RecycledSlotEntry(0, pending, 10)), List.of());
        assertThrows(NoAvailableSlotException.class, () -> allocator.claimNext(key -> false, 3));
        assertEquals(1, allocator.currentNextIndex());
        assertEquals(1, allocator.claimNext(key -> key != GridMath.pack(0, 0), 3).spiralIndex());
        var recycled = allocator.claimNext(key -> true, 3);
        assertEquals(0, recycled.spiralIndex());
        assertEquals(pending, recycled.pendingClear());
    }

    @Test
    void occupiedSlotsDoNotConsumeProtectedMaxSkipBudget() {
        var allocator = new SpiralSlotAllocator();
        List<Long> occupied = List.of(
                GridMath.spiralIndexToGrid(0),
                GridMath.spiralIndexToGrid(1),
                GridMath.spiralIndexToGrid(2),
                GridMath.spiralIndexToGrid(3)
        );
        allocator.initialize(0, List.of(), occupied);
        long blocked = GridMath.spiralIndexToGrid(4);
        var claimed = allocator.claimNext(key -> key != blocked, 1);
        assertEquals(5L, claimed.spiralIndex());
        assertEquals(6L, allocator.currentNextIndex());
    }
}
