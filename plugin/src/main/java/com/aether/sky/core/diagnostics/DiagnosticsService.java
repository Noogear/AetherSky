package com.aether.sky.core.diagnostics;
import com.aether.config.core.AetherDataLayout;

import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.PaperRuntime;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;

/**
 * Exports structured diagnostic dump reports to {@code plugins/AetherSky/dumps/} for troubleshooting.
 */
public final class DiagnosticsService {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final AetherSkyCore core;
    private final Path dumpsDir;

    public DiagnosticsService(AetherSkyCore core, Path dataDir) {
        this.core = core;
        this.dumpsDir = AetherDataLayout.of(dataDir).dumpsDir();
    }

    public CompletableFuture<Path> writeDump() {
        return CompletableFuture.supplyAsync(() -> {
            String report = buildReport();
            Path target = dumpsDir.resolve("aethersky-dump-" + FILE_TS.format(Instant.now()) + ".txt");
            try {
                Files.createDirectories(target.getParent());
                Files.writeString(target, report, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to write diagnostics dump " + target, ex);
            }
            return target;
        }, core.executors().io());
    }

    public String buildReport() {
        CoreProfiler p = core.profiler();
        StringBuilder sb = new StringBuilder(1024);
        sb.append("=== AetherSky Diagnostics Dump ===\n");
        sb.append("GeneratedAtUTC: ").append(Instant.now()).append("\n");
        sb.append("Runtime: ").append(PaperRuntime.isFolia() ? "Folia" : "Paper").append("\n");
        sb.append("JavaVersion: ").append(System.getProperty("java.version")).append("\n");
        try {
            sb.append("ServerVersion: ").append(Bukkit.getVersion()).append("\n");
        } catch (Throwable ignored) {
        }
        sb.append("\n--- Storage & Cluster ---\n");
        sb.append("DatabaseType: ").append(core.config().database().type()).append("\n");
        sb.append("TablePrefix: ").append(core.config().database().tablePrefix()).append("\n");
        sb.append("ClusterDistributed: ").append(core.syncBus().isDistributed()).append("\n");
        sb.append("ClusterNodeId: ").append(core.syncBus().nodeId()).append("\n");
        sb.append("WorldEngine: ").append(core.worldEdit().engineId()).append("\n");
        sb.append("\n--- State & Counts ---\n");
        sb.append("ActiveIslands: ").append(core.spatial().allActiveIslands().size()).append("\n");
        sb.append("RegisteredPermissions: ").append(core.permissions().allPermissions().size()).append("\n");
        sb.append("RegisteredSettings: ").append(core.permissions().allSettings().size()).append("\n");
        sb.append("LoadedAddons: ").append(core.addons().addons().size()).append("\n");
        for (AetherAddon addon : core.addons().addons()) {
            sb.append("  - ").append(addon.context() != null ? addon.context().description().id() : addon.getClass().getSimpleName())
                    .append(" v").append(addon.context() != null ? addon.context().description().version() : "unknown")
                    .append(" [").append(addon.state()).append("]\n");
        }
        sb.append("\n--- Core SPIs ---\n");
        sb.append("EconomyAvailable: ").append(core.economy().isAvailable()).append("\n");
        sb.append("ScannerAvailable: ").append(core.scanner().isAvailable()).append("\n");
        sb.append("BankAvailable: ").append(core.bank().isAvailable()).append("\n");
        sb.append("BlockLimitsConfigured: ").append(core.config().limits().effectiveBlockLimits().size()).append("\n");
        sb.append("EntityLimitsConfigured: ").append(core.config().limits().effectiveEntityLimits().size()).append("\n");
        sb.append("\n--- Profiler ---\n");
        sb.append("UptimeSeconds: ").append(p.uptimeSeconds()).append("\n");
        sb.append("ProtectionChecks: ").append(p.protectionChecks())
                .append(" (denies=").append(p.protectionDenies())
                .append(", avgMicros=").append(String.format("%.2f", p.avgProtectionMicros())).append(")\n");
        sb.append("LimitBlocks: ").append(p.limitBlocks()).append("\n");
        sb.append("IslandCreates: ").append(p.islandCreates()).append("\n");
        sb.append("IslandDeletes: ").append(p.islandDeletes()).append("\n");
        sb.append("DbFlushes: ").append(p.dbFlushes()).append("\n");
        sb.append("SyncPolls: ").append(p.syncPolls()).append("\n");
        sb.append("HousekeepingRuns: ").append(p.housekeepingRuns()).append("\n");
        sb.append("RemoteOnlinePlayers: ").append(core.clusterPresence().remoteOnlineCount()).append("\n");
        sb.append("LatestRelease: ").append(core.updateChecker().latestVersion() != null ? core.updateChecker().latestVersion() : "unknown").append("\n");
        return sb.toString();
    }
}
