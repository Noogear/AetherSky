package com.aether.sky.core.world;
import com.aether.config.core.AetherDataLayout;

import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Per-island terrain schematic snapshot service storing {@code .schem} backups under
 * {@code plugins/AetherSky/snapshots/<island-uuid>/}.
 */
public final class IslandSnapshotServiceImpl implements IslandSnapshotService {

    private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Path snapshotsRoot;
    private final Supplier<WorldEditEngine> worldEditSupplier;
    private final Supplier<CoreConfig.MaintenanceSection> maintenanceConfig;
    private final AuditLogService auditLog;

    public IslandSnapshotServiceImpl(
            Path dataDir,
            Supplier<WorldEditEngine> worldEditSupplier,
            Supplier<CoreConfig.MaintenanceSection> maintenanceConfig,
            AuditLogService auditLog
    ) {
        this.snapshotsRoot = AetherDataLayout.of(dataDir).snapshotsDir();
        this.worldEditSupplier = worldEditSupplier;
        this.maintenanceConfig = maintenanceConfig;
        this.auditLog = auditLog;
    }

    @Override
    public CompletableFuture<SnapshotInfo> createSnapshot(Island island, @Nullable String label, @Nullable UUID actorId) {
        IslandGeometry geo = island.geometry();
        World world = Bukkit.getWorld(geo.primaryWorld());
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("WORLD_NOT_LOADED:" + geo.primaryWorld()));
        }
        String sanitized = (label != null && !label.isBlank())
                ? label.trim().replaceAll("[^a-zA-Z0-9._-]", "_")
                : "snap-" + TS_FORMAT.format(Instant.now());
        if (!sanitized.endsWith(".schem")) {
            sanitized = sanitized + ".schem";
        }
        final String fileName = sanitized;
        Path islandDir = snapshotsRoot.resolve(island.id().toString());
        Path target = islandDir.resolve(fileName);
        try {
            Files.createDirectories(islandDir);
        } catch (IOException ex) {
            return CompletableFuture.failedFuture(ex);
        }

        SchematicCaptureOptions opts = new SchematicCaptureOptions(
                geo.minBlockX() - geo.centerX(),
                world.getMinHeight() - geo.centerY(),
                geo.minBlockZ() - geo.centerZ(),
                false, true, true, true, 0.0f, 0.0f
        );
        return worldEditSupplier.get().captureRegion(
                world,
                geo.minBlockX(), world.getMinHeight(), geo.minBlockZ(),
                geo.maxBlockX(), world.getMaxHeight() - 1, geo.maxBlockZ(),
                target,
                opts
        ).thenApply(v -> {
            long size = 0L;
            long now = System.currentTimeMillis();
            try {
                size = Files.exists(target) ? Files.size(target) : 0L;
            } catch (IOException ignored) {
            }
            pruneOldSnapshots(island.id());
            auditLog.record(island.id(), AuditAction.SNAPSHOT_BACKUP, actorId, null, fileName);
            return new SnapshotInfo(fileName, island.id(), geo.primaryWorld(), size, now);
        });
    }

    @Override
    public CompletableFuture<PasteResult> restoreSnapshot(Island island, String snapshotName, @Nullable UUID actorId) {
        String clean = sanitizeName(snapshotName);
        Path source = snapshotsRoot.resolve(island.id().toString()).resolve(clean);
        if (!Files.exists(source)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("SNAPSHOT_NOT_FOUND:" + clean));
        }
        IslandGeometry geo = island.geometry();
        World world = Bukkit.getWorld(geo.primaryWorld());
        if (world == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("WORLD_NOT_LOADED:" + geo.primaryWorld()));
        }
        WorldEditEngine engine = worldEditSupplier.get();
        SchematicPasteOptions opts = new SchematicPasteOptions(
                true, true, true, 0,
                new SchematicPasteOptions.ClipBounds(
                        geo.minBlockX(), geo.maxBlockX(),
                        world.getMinHeight(), world.getMaxHeight() - 1,
                        geo.minBlockZ(), geo.maxBlockZ()
                ),
                java.util.Map.of()
        );
        return engine.clearRegion(world, geo.minBlockX(), geo.maxBlockX(), geo.minBlockZ(), geo.maxBlockZ(), new WorldEditEngine.ClearOptions(island.dirtyChunks().snapshotDirtyChunks(geo.primaryWorld()), null, false))
                .thenCompose(v -> engine.paste(source, world, geo.centerX(), geo.centerY(), geo.centerZ(), opts))
                .thenApply(res -> {
                    auditLog.record(island.id(), AuditAction.SNAPSHOT_RESTORE, actorId, null, clean);
                    return res;
                });
    }

    @Override
    public List<SnapshotInfo> listSnapshots(UUID islandId) {
        Path islandDir = snapshotsRoot.resolve(islandId.toString());
        if (!Files.isDirectory(islandDir)) {
            return List.of();
        }
        List<SnapshotInfo> out = new ArrayList<>();
        try (Stream<Path> stream = Files.list(islandDir)) {
            stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".schem"))
                    .forEach(p -> {
                        try {
                            out.add(new SnapshotInfo(
                                    p.getFileName().toString(),
                                    islandId,
                                    "",
                                    Files.size(p),
                                    Files.getLastModifiedTime(p).toMillis()
                            ));
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
        out.sort(Comparator.comparingLong(SnapshotInfo::createdAt).reversed());
        return out;
    }

    @Override
    public boolean deleteSnapshot(UUID islandId, String snapshotName) {
        String clean = sanitizeName(snapshotName);
        Path target = snapshotsRoot.resolve(islandId.toString()).resolve(clean);
        try {
            return Files.deleteIfExists(target);
        } catch (IOException ex) {
            return false;
        }
    }

    private void pruneOldSnapshots(UUID islandId) {
        int max = maintenanceConfig.get().maxSnapshotsPerIsland();
        if (max <= 0) {
            return;
        }
        List<SnapshotInfo> all = listSnapshots(islandId);
        if (all.size() <= max) {
            return;
        }
        for (int i = max; i < all.size(); i++) {
            deleteSnapshot(islandId, all.get(i).name());
        }
    }

    private static String sanitizeName(String raw) {
        String clean = raw == null ? "" : raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!clean.endsWith(".schem")) {
            clean = clean + ".schem";
        }
        return clean;
    }
}
