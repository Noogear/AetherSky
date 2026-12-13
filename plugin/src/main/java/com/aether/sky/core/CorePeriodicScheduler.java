package com.aether.sky.core;

import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.core.island.IslandCoopServiceImpl;
import com.aether.sky.core.island.IslandInviteServiceImpl;
import com.aether.sky.core.island.IslandLifecycleServiceImpl;
import com.aether.sky.core.maintenance.HousekeepingService;
import com.aether.sky.core.storage.DatabaseBackupService;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Owns all periodic background timers for {@link AetherSkyCore} (write-behind flush,
 * coop/invite sweep, SQL cluster poll, housekeeping, auto-purge, and auto-backup).
 */
final class CorePeriodicScheduler {

    private final Plugin plugin;
    private final AetherScheduler scheduler;
    private final Supplier<CoreConfig> configSupplier;
    private final HikariStorageEngine storage;
    private final CoreProfiler profiler;
    private final IslandCoopServiceImpl coopService;
    private final IslandInviteServiceImpl inviteService;
    private final ClusterSyncBus syncBus;
    private final HousekeepingService housekeepingService;
    private final IslandLifecycleServiceImpl lifecycleService;
    private final DatabaseBackupService backupService;

    private @Nullable ScheduledTask flushTask;
    private @Nullable ScheduledTask coopSweepTask;
    private @Nullable ScheduledTask clusterPollTask;
    private @Nullable ScheduledTask housekeepingTask;
    private @Nullable ScheduledTask autoPurgeTask;
    private @Nullable ScheduledTask autoBackupTask;

    CorePeriodicScheduler(
            Plugin plugin,
            AetherScheduler scheduler,
            Supplier<CoreConfig> configSupplier,
            HikariStorageEngine storage,
            CoreProfiler profiler,
            IslandCoopServiceImpl coopService,
            IslandInviteServiceImpl inviteService,
            ClusterSyncBus syncBus,
            HousekeepingService housekeepingService,
            IslandLifecycleServiceImpl lifecycleService,
            DatabaseBackupService backupService
    ) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.configSupplier = configSupplier;
        this.storage = storage;
        this.profiler = profiler;
        this.coopService = coopService;
        this.inviteService = inviteService;
        this.syncBus = syncBus;
        this.housekeepingService = housekeepingService;
        this.lifecycleService = lifecycleService;
        this.backupService = backupService;
    }

    synchronized void cancelAll() {
        flushTask = cancelTask(flushTask);
        coopSweepTask = cancelTask(coopSweepTask);
        clusterPollTask = cancelTask(clusterPollTask);
        housekeepingTask = cancelTask(housekeepingTask);
        autoPurgeTask = cancelTask(autoPurgeTask);
        autoBackupTask = cancelTask(autoBackupTask);
    }

    synchronized void reschedule() {
        cancelAll();
        CoreConfig cfg = configSupplier.get();

        int flushSec = Math.max(1, cfg.performance().writeBehindFlushSeconds());
        this.flushTask = scheduler.runAsyncTimer(
                task -> { storage.flushWriteBehindAsync(); profiler.recordDbFlush(); },
                flushSec, flushSec, TimeUnit.SECONDS
        );

        int coopSweepSec = Math.max(1, cfg.coop().sweepIntervalSeconds());
        this.coopSweepTask = scheduler.runAsyncTimer(
                task -> {
                    coopService.sweepExpiredCoops();
                    inviteService.purgeExpired();
                },
                coopSweepSec, coopSweepSec, TimeUnit.SECONDS
        );

        if (syncBus instanceof SqlClusterSyncBus sqlSync) {
            long pollMs = Math.max(500L, cfg.cluster().pollIntervalMs());
            this.clusterPollTask = scheduler.runAsyncTimer(
                    task -> {
                        sqlSync.pollOnce();
                        profiler.recordSyncPoll();
                        sqlSync.pruneExpired();
                    },
                    pollMs, pollMs, TimeUnit.MILLISECONDS
            );
        }

        long hkMinutes = Math.max(5L, cfg.maintenance().housekeepingIntervalMinutes());
        this.housekeepingTask = scheduler.runAsyncTimer(
                task -> housekeepingService.runOnce(),
                hkMinutes, hkMinutes, TimeUnit.MINUTES
        );

        int autoPurgeDays = cfg.maintenance().autoPurgeInactiveDays();
        if (autoPurgeDays > 0) {
            this.autoPurgeTask = scheduler.runAsyncTimer(
                    task -> lifecycleService.purgeInactiveIslands(Duration.ofDays(autoPurgeDays)),
                    10L, 360L, TimeUnit.MINUTES
            );
        }

        int autoBackupMinutes = cfg.maintenance().autoBackupIntervalMinutes();
        if (autoBackupMinutes > 0) {
            long interval = Math.max(1L, autoBackupMinutes);
            this.autoBackupTask = scheduler.runAsyncTimer(
                    task -> {
                        int retention = configSupplier.get().maintenance().autoBackupRetention();
                        backupService.exportAutoBackup(retention).whenComplete((path, err) -> {
                            if (err != null) {
                                plugin.getComponentLogger().warn("Automatic database backup failed: {}", err.getMessage());
                            } else if (path != null) {
                                plugin.getComponentLogger().info("Created automatic database backup: {}", path.getFileName());
                            }
                        });
                    },
                    interval, interval, TimeUnit.MINUTES
            );
        }
    }

    private static @Nullable ScheduledTask cancelTask(@Nullable ScheduledTask task) {
        if (task != null) {
            task.cancel();
        }
        return null;
    }
}
