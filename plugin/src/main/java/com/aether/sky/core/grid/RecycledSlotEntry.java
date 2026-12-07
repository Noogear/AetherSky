package com.aether.sky.core.grid;

public record RecycledSlotEntry(long spiralIndex, PendingSlotClear pendingClear, long recycledAtMillis) {}
