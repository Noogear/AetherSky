package com.aether.sky.core.maintenance;

import com.aether.sky.core.audit.AuditLogServiceImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.player.CooldownServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;

import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Periodic background maintenance service purging expired audit logs, cooldowns,
 * stale cross-server teleport tickets, and expired cluster locks.
 */
public final class HousekeepingService {

    public record RunResult(int purgedAuditRows, int purgedCooldownRows, int purgedStaleTpRows) {
    }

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
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            int deleted = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "cross_server_tp WHERE created_at < ?")) {
                ps.setLong(1, cutoffMs);
                deleted = ps.executeUpdate();
            }
            try (PreparedStatement lockPs = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_locks WHERE expires_at <= ?")) {
                lockPs.setLong(1, System.currentTimeMillis());
                lockPs.executeUpdate();
            } catch (Throwable ignored) {
            }
            return deleted;
        });
    }
}
