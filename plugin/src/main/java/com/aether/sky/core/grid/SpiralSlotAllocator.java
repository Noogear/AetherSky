package com.aether.sky.core.grid;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.LongPredicate;

public final class SpiralSlotAllocator {
    public record ClaimedSlot(long spiralIndex, int gridX, int gridZ, boolean recycled, PendingSlotClear pendingClear) {}

    private long nextIndex;
    private final PriorityQueue<RecycledSlotEntry> recycledQueue =
            new PriorityQueue<>(Comparator.comparingLong(RecycledSlotEntry::spiralIndex));
    private final Map<Long, RecycledSlotEntry> recycled = new HashMap<>();
    private final Set<Long> occupied = new HashSet<>();
    private final Set<Long> draining = new HashSet<>();

    public synchronized void initialize(long savedNextIndex, Collection<RecycledSlotEntry> entries,
                                        Collection<Long> occupiedGridKeys) {
        nextIndex = Math.max(0L, savedNextIndex);
        recycledQueue.clear();
        recycled.clear();
        occupied.clear();
        occupied.addAll(occupiedGridKeys);
        for (RecycledSlotEntry entry : entries) {
            if (!draining.contains(entry.spiralIndex()) && recycled.putIfAbsent(entry.spiralIndex(), entry) == null) {
                recycledQueue.add(entry);
            }
        }
    }

    public synchronized ClaimedSlot claimNext(LongPredicate canClaimGridKey, int maxSkip) {
        List<RecycledSlotEntry> deferred = new ArrayList<>();
        try {
            while (!recycledQueue.isEmpty()) {
                RecycledSlotEntry entry = recycledQueue.remove();
                long index = entry.spiralIndex();
                long key = GridMath.spiralIndexToGrid(index);
                if (!occupied.contains(key) && canClaimGridKey.test(key)) {
                    occupied.add(key);
                    recycled.remove(index);
                    return claim(index, key, true, entry.pendingClear());
                }
                deferred.add(entry);
            }
            long probe = nextIndex;
            int skipped = 0;
            while (true) {
                long key = GridMath.spiralIndexToGrid(probe);
                if (occupied.contains(key)) {
                    probe++;
                    continue;
                }
                if (canClaimGridKey.test(key)) {
                    occupied.add(key);
                    nextIndex = probe + 1;
                    return claim(probe, key, false, PendingSlotClear.CLEAN);
                }
                if (++skipped > maxSkip) {
                    throw new NoAvailableSlotException(maxSkip);
                }
                probe++;
            }
        } finally {
            recycledQueue.addAll(deferred);
        }
    }

    private static ClaimedSlot claim(long index, long key, boolean recycled, PendingSlotClear pending) {
        return new ClaimedSlot(index, GridMath.unpackX(key), GridMath.unpackZ(key), recycled, pending);
    }

    public synchronized RecycledSlotEntry claimNextDirtyRecycledForDrain(LongPredicate canClaimGridKey) {
        RecycledSlotEntry entry = recycledQueue.stream()
                .filter(slot -> !slot.pendingClear().isClean())
                .filter(slot -> {
                    long key = GridMath.spiralIndexToGrid(slot.spiralIndex());
                    return !occupied.contains(key) && canClaimGridKey.test(key);
                })
                .min(recycledQueue.comparator()).orElse(null);
        if (entry != null) {
            draining.add(entry.spiralIndex());
            recycledQueue.remove(entry);
            recycled.remove(entry.spiralIndex());
        }
        return entry;
    }

    public synchronized void returnDrainSlot(RecycledSlotEntry entry) {
        draining.remove(entry.spiralIndex());
        releaseSlot(entry.spiralIndex(), entry.pendingClear(), entry.recycledAtMillis());
    }

    public synchronized void releaseSlot(long index, PendingSlotClear pending) {
        releaseSlot(index, pending, System.currentTimeMillis());
    }

    private void releaseSlot(long index, PendingSlotClear pending, long recycledAt) {
        if (index < 0) {
            return;
        }
        occupied.remove(GridMath.spiralIndexToGrid(index));
        RecycledSlotEntry entry = new RecycledSlotEntry(index, pending, recycledAt);
        if (recycled.putIfAbsent(index, entry) == null) {
            recycledQueue.add(entry);
        }
    }

    public synchronized void markOccupied(int gridX, int gridZ) {
        occupied.add(GridMath.pack(gridX, gridZ));
    }

    public synchronized long currentNextIndex() {
        return nextIndex;
    }

    public synchronized List<RecycledSlotEntry> recycledSlots() {
        return List.copyOf(recycled.values());
    }
}
