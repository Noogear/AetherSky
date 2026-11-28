package com.aether.sky.core.grid;

import java.util.Collection;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Allocates deterministic non-overlapping spiral slot indices in O(1), preferring recycled slots
 * (ordered lowest-first so the world stays compact) before advancing {@code nextIndex}.
 */
public final class SpiralSlotAllocator {

    public record ClaimedSlot(long spiralIndex, int gridX, int gridZ, boolean recycled) {
    }

    private final AtomicLong nextIndex = new AtomicLong(0L);
    private final PriorityQueue<Long> recycledQueue = new PriorityQueue<>();
    private final ConcurrentHashMap.KeySetView<Long, Boolean> activeInFlight = ConcurrentHashMap.newKeySet();
    private final ReentrantLock lock = new ReentrantLock();

    public void initialize(long savedNextIndex, Collection<Long> recycledIndices, Collection<Long> occupiedGridKeys, int spacing) {
        lock.lock();
        try {
            nextIndex.set(Math.max(0L, savedNextIndex));
            recycledQueue.clear();
            for (Long idx : recycledIndices) {
                if (idx != null && idx >= 0) {
                    recycledQueue.add(idx);
                }
            }
            activeInFlight.clear();
            activeInFlight.addAll(occupiedGridKeys);
        } finally {
            lock.unlock();
        }
    }

    public ClaimedSlot claimNext() {
        lock.lock();
        try {
            while (!recycledQueue.isEmpty()) {
                long idx = recycledQueue.poll();
                long packed = GridMath.spiralIndexToGrid(idx);
                if (activeInFlight.add(packed)) {
                    return new ClaimedSlot(idx, GridMath.unpackX(packed), GridMath.unpackZ(packed), true);
                }
            }
            while (true) {
                long idx = nextIndex.getAndIncrement();
                long packed = GridMath.spiralIndexToGrid(idx);
                if (activeInFlight.add(packed)) {
                    return new ClaimedSlot(idx, GridMath.unpackX(packed), GridMath.unpackZ(packed), false);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    public void releaseSlot(long spiralIndex, int gridX, int gridZ) {
        lock.lock();
        try {
            activeInFlight.remove(GridMath.pack(gridX, gridZ));
            if (spiralIndex >= 0 && !recycledQueue.contains(spiralIndex)) {
                recycledQueue.add(spiralIndex);
            }
        } finally {
            lock.unlock();
        }
    }

    public void markOccupied(int gridX, int gridZ) {
        activeInFlight.add(GridMath.pack(gridX, gridZ));
    }

    public long currentNextIndex() {
        return nextIndex.get();
    }
}
