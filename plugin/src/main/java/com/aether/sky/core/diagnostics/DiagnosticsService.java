package com.aether.sky.core.diagnostics;

import com.aether.config.core.AetherDataLayout;
import com.aether.extension.ServiceRegistry;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.core.AetherSkyCore;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Exports structured diagnostic dump reports and builds {@code /asky doctor} platform health reports.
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

    /**
     * Builds the concise, actionable {@code /asky doctor} health &amp; microkernel inspection report.
     */
    public String buildDoctorReport() {
        StringBuilder sb = new StringBuilder(1536);
        sb.append("=== AetherSky Doctor ===\n");
        sb.append("Runtime: ").append(PaperRuntime.isFolia() ? "Folia" : "Paper")
                .append(" | WorldEngine: ").append(core.worldEdit().engineId())
                .append(" | DB: ").append(core.database().dialectKind())
                .append(" (prefix=").append(core.database().tablePrefix()).append(")\n");
        sb.append("Cluster: ").append(core.syncBus().isDistributed() ? "DISTRIBUTED" : "LOCAL")
                .append(" (node=").append(core.syncBus().nodeId()).append(")\n");

        Map<String, Integer> schemas = core.mutableStorage().readSchemaVersionsSync();
        sb.append("\n[Schema Versions] (").append(schemas.size()).append(")\n");
        for (Map.Entry<String, Integer> entry : schemas.entrySet()) {
            sb.append(" - ").append(entry.getKey()).append(" = v").append(entry.getValue()).append('\n');
        }

        var addons = core.addons().addons();
        sb.append("\n[Addons] (").append(addons.size()).append(")\n");
        if (addons.isEmpty()) {
            sb.append(" - (none loaded; running in pure Core microkernel mode)\n");
        } else {
            for (AetherAddon addon : addons) {
                var desc = addon.context() != null ? addon.context().description() : null;
                sb.append(" - ").append(desc != null ? desc.id() : addon.getClass().getSimpleName())
                        .append(" v").append(desc != null ? desc.version() : "?")
                        .append(" [").append(addon.state()).append("]");
                if (addon instanceof GameModeAddon gm) {
                    sb.append(" (GameMode=").append(gm.gameModeId())
                            .append(", cmd=/").append(gm.primaryCommand()).append(')');
                }
                if (desc != null && (!desc.depend().isEmpty() || !desc.softDepend().isEmpty())) {
                    sb.append(" deps=").append(desc.depend());
                    if (!desc.softDepend().isEmpty()) {
                        sb.append(" soft=").append(desc.softDepend());
                    }
                }
                sb.append('\n');
            }
        }

        List<ServiceRegistry.Registration<?>> allRegs = core.services().snapshotAll();
        Map<Class<?>, List<ServiceRegistry.Registration<?>>> grouped = new java.util.LinkedHashMap<>();
        for (ServiceRegistry.Registration<?> reg : allRegs) {
            grouped.computeIfAbsent(reg.type(), k -> new ArrayList<>()).add(reg);
        }
        sb.append("\n[ServiceRegistry] (").append(grouped.size()).append(" contracts, ")
                .append(allRegs.size()).append(" registrations)\n");
        for (Map.Entry<Class<?>, List<ServiceRegistry.Registration<?>>> entry : grouped.entrySet()) {
            List<ServiceRegistry.Registration<?>> stack = entry.getValue();
            if (stack.isEmpty()) {
                continue;
            }
            ServiceRegistry.Registration<?> active = stack.getFirst();
            sb.append(" - ").append(entry.getKey().getSimpleName())
                    .append(" -> ").append(active.ownerId())
                    .append(" [").append(active.priority()).append("]");
            if (stack.size() > 1) {
                sb.append(" (fallbacks=").append(stack.size() - 1).append(')');
            }
            sb.append('\n');
        }

        sb.append(" - Economy provider: ").append(core.economy().providerName())
                .append(", Vault proxy: ").append(core.economy().isProxyActive())
                .append(", fail-closed: ").append(core.economy().isFailClosed()).append('\n');

        if (org.bukkit.Bukkit.getServer() != null) {
            var services = org.bukkit.Bukkit.getServicesManager();
            var economySpi = services == null ? null : services.load(com.aether.economy.AetherEconomySPI.class);
            if (economySpi != null) sb.append(economySpi.routingSummary());
        }

        var phNamespaces = core.placeholders().namespaces();
        sb.append("\n[Extension Registries]\n");
        sb.append(" - Placeholder namespaces (").append(phNamespaces.size()).append("): ").append(phNamespaces).append('\n');
        sb.append(" - Command slots: ").append(core.commandRegistryImpl().registeredSlotSummary()).append('\n');
        sb.append(" - Islands: active=").append(core.spatial().allActiveIslands().size())
                .append(", softDeleted=").append(core.lifecycle().softDeletedSnapshot().size()).append('\n');

        List<String> warnings = new ArrayList<>();
        Optional<GameModeAddon> activeGm = core.addons().activeGameMode();
        if (activeGm.isEmpty()) {
            warnings.add("No GameModeAddon loaded (install AS-Skyblock or another GameModeAddon to create player islands).");
        } else if (Bukkit.getServer() != null) {
            GameModeAddon gm = activeGm.get();
            String primaryWorld = gm.primaryWorldSpec().worldName();
            if (Bukkit.getWorld(primaryWorld) == null) {
                warnings.add("GameMode '" + gm.gameModeId() + "' primary world '" + primaryWorld + "' is not loaded!");
            }
        }
        if (!core.economy().isAvailable()) {
            warnings.add(core.economy().isFailClosed()
                    ? "Economy unavailable. Paid island actions are blocked."
                    : "Economy unavailable. Paid island actions run free.");
        }
        if (!core.ui().isAvailable()) {
            warnings.add("No UiService active (players use pure command workflow).");
        }
        sb.append("\n[Health Checks]\n");
        if (warnings.isEmpty()) {
            sb.append(" - OK: No issues detected.\n");
        } else {
            for (String w : warnings) {
                sb.append(" - WARN: ").append(w).append('\n');
            }
        }
        return sb.toString();
    }

    public String buildReport() {
        CoreProfiler p = core.profiler();
        StringBuilder sb = new StringBuilder(2048);
        sb.append("=== AetherSky Diagnostics Dump ===\n");
        sb.append("GeneratedAtUTC: ").append(Instant.now()).append("\n");
        sb.append("JavaVersion: ").append(System.getProperty("java.version")).append("\n");
        try {
            if (Bukkit.getServer() != null) {
                sb.append("ServerVersion: ").append(Bukkit.getVersion()).append("\n");
            }
        } catch (Throwable ignored) {
        }
        sb.append('\n').append(buildDoctorReport());
        sb.append("\n--- Profiler ---\n");
        sb.append("RegisteredPermissions: ").append(core.permissions().allPermissions().size()).append("\n");
        sb.append("RegisteredSettings: ").append(core.permissions().allSettings().size()).append("\n");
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
