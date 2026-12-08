package com.aether.sky.core.maintenance;

import com.aether.sky.core.audit.AuditLogServiceImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.storage.ClusterLockRowTable;
import com.aether.sky.core.storage.CrossServerTpRowTable;
import com.aether.sky.core.storage.HikariStorageEngine;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Periodic background maintenance service purging expired audit logs, cooldowns,
 * stale cross-server teleport tickets, and expired cluster locks.
 */
public final class HousekeepingService {

    public record RunResult(int purgedAuditRows, int purgedCooldownRows, int purgedStaleTpRows) {}

    private final HikariStorageEngine storage;
    private final AuditLogServiceImpl auditLog;
    private final CooldownServiceImpl cooldowns;
    private final Supplier<CoreConfig.MaintenanceSection> maintenanceConfig;
    private final CoreProfiler profiler;

    public HousekeepingService(
            HikariStorageEngine storage,
            AuditLogServiceImpl auditLog,
            CooldownServiceImpl cooldowns,
            Supplier<CoreConfig.MaintenanceSection> maintenanceConfig,
            CoreProfiler profiler
    ) {
        this.storage = storage;
        this.auditLog = auditLog;
        this.cooldowns = cooldowns;
        this.maintenanceConfig = maintenanceConfig;
        this.profiler = profiler;
    }

    public CompletableFuture<RunResult> runOnce() {
        int retentionDays = maintenanceConfig.get().auditRetentionDays();
        long now = System.currentTimeMillis();
        CompletableFuture<Integer> auditFuture = retentionDays > 0
                ? auditLog.purgeOlderThan(now - Duration.ofDays(retentionDays).toMillis())
                : CompletableFuture.completedFuture(0);
        CompletableFuture<Integer> cooldownFuture = cooldowns.purgeExpired();
        CompletableFuture<Integer> tpFuture = purgeStaleCrossServerTeleports(now - Duration.ofMinutes(5).toMillis());

        return CompletableFuture.allOf(auditFuture, cooldownFuture, tpFuture).thenApply(v -> {
            profiler.recordHousekeepingRun();
            return new RunResult(auditFuture.join(), cooldownFuture.join(), tpFuture.join());
        });
    }

    private CompletableFuture<Integer> purgeStaleCrossServerTeleports(long cutoffMs) {
        long now = System.currentTimeMillis();
        return storage.writeAsync(tx -> {
            int deleted = tx.delete(CrossServerTpRowTable.INSTANCE)
                    .where(CrossServerTpRowTable.CREATED_AT.lt(cutoffMs))
                    .execute();
            try {
                tx.delete(ClusterLockRowTable.INSTANCE)
                        .where(ClusterLockRowTable.EXPIRES_AT.lte(now))
                        .execute();
            } catch (Throwable ignored) {
            }
            return deleted;
        });
    }
}
