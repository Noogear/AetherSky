package com.aether.sky.core.diagnostics;

import java.util.concurrent.atomic.LongAdder;

/**
 * Lock-free runtime performance and event counter profiler for AetherSky core operations.
 */
public final class CoreProfiler {

    private final long startedAtMillis = System.currentTimeMillis();
    private final LongAdder protectionChecks = new LongAdder();
    private final LongAdder protectionDenies = new LongAdder();
    private final LongAdder protectionNanos = new LongAdder();
    private final LongAdder limitBlocks = new LongAdder();
    private final LongAdder islandCreates = new LongAdder();
    private final LongAdder islandDeletes = new LongAdder();
    private final LongAdder dbFlushes = new LongAdder();
    private final LongAdder syncPolls = new LongAdder();
    private final LongAdder housekeepingRuns = new LongAdder();

    public void recordProtectionCheck(boolean denied, long elapsedNanos) {
        protectionChecks.increment();
        if (denied) {
            protectionDenies.increment();
        }
        if (elapsedNanos > 0L) {
            protectionNanos.add(elapsedNanos);
        }
    }

    public void recordLimitBlock() {
        limitBlocks.increment();
    }

    public void recordIslandCreate() {
        islandCreates.increment();
    }

    public void recordIslandDelete() {
        islandDeletes.increment();
    }

    public void recordDbFlush() {
        dbFlushes.increment();
    }

    public void recordSyncPoll() {
        syncPolls.increment();
    }

    public void recordHousekeepingRun() {
        housekeepingRuns.increment();
    }

    public long uptimeSeconds() {
        return Math.max(0L, (System.currentTimeMillis() - startedAtMillis) / 1000L);
    }

    public long protectionChecks() {
        return protectionChecks.sum();
    }

    public long protectionDenies() {
        return protectionDenies.sum();
    }

    public double avgProtectionMicros() {
        long checks = protectionChecks.sum();
        if (checks == 0L) {
            return 0.0;
        }
        return (protectionNanos.sum() / 1000.0) / checks;
    }

    public long limitBlocks() {
        return limitBlocks.sum();
    }

    public long islandCreates() {
        return islandCreates.sum();
    }

    public long islandDeletes() {
        return islandDeletes.sum();
    }

    public long dbFlushes() {
        return dbFlushes.sum();
    }

    public long syncPolls() {
        return syncPolls.sum();
    }

    public long housekeepingRuns() {
        return housekeepingRuns.sum();
    }
}
