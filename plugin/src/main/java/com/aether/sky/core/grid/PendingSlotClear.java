package com.aether.sky.core.grid;

import java.util.Set;

public record PendingSlotClear(byte[] dirtyChunksBlob, Set<String> dirtyBiomeWorlds) {
    public static final PendingSlotClear CLEAN = new PendingSlotClear(new byte[0], Set.of());

    public PendingSlotClear {
        dirtyChunksBlob = dirtyChunksBlob.clone();
        dirtyBiomeWorlds = Set.copyOf(dirtyBiomeWorlds);
    }

    @Override
    public byte[] dirtyChunksBlob() {
        return dirtyChunksBlob.clone();
    }

    public boolean isClean() {
        return dirtyChunksBlob.length == 0 && dirtyBiomeWorlds.isEmpty();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PendingSlotClear pending
                && java.util.Arrays.equals(dirtyChunksBlob, pending.dirtyChunksBlob)
                && dirtyBiomeWorlds.equals(pending.dirtyBiomeWorlds);
    }

    @Override
    public int hashCode() {
        return 31 * java.util.Arrays.hashCode(dirtyChunksBlob) + dirtyBiomeWorlds.hashCode();
    }
}
