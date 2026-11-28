package com.aether.sky.core.world;

import com.aether.sky.api.world.WorldEditEngine;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Tracks admin cuboid selections ({@code pos1}/{@code pos2}) and delegates Sponge v2 schematic
 * capture to {@link WorldEditEngine}.
 */
public final class SchematicCaptureService {

    private static final int MAX_CAPTURE_BLOCKS = 2_000_000;

    private final Path schematicsDir;
    private final Supplier<WorldEditEngine> engineSupplier;
    private final Map<UUID, Location> pos1Map = new ConcurrentHashMap<>();
    private final Map<UUID, Location> pos2Map = new ConcurrentHashMap<>();

    public SchematicCaptureService(Path dataDir, Supplier<WorldEditEngine> engineSupplier) {
        this.schematicsDir = dataDir.resolve("schematics");
        this.engineSupplier = engineSupplier;
    }

    public Path schematicsDir() {
        return schematicsDir;
    }

    public void setPos1(UUID playerId, Location loc) {
        pos1Map.put(playerId, loc.clone());
    }

    public void setPos2(UUID playerId, Location loc) {
        pos2Map.put(playerId, loc.clone());
    }

    public @Nullable Location getPos1(UUID playerId) {
        return pos1Map.get(playerId);
    }

    public @Nullable Location getPos2(UUID playerId) {
        return pos2Map.get(playerId);
    }

    public CompletableFuture<Path> capture(UUID playerId, String fileName) {
        Location p1 = pos1Map.get(playerId);
        Location p2 = pos2Map.get(playerId);
        if (p1 == null || p2 == null || p1.getWorld() == null || !p1.getWorld().equals(p2.getWorld())) {
            return CompletableFuture.failedFuture(new IllegalStateException("NEED_BOTH_POSITIONS"));
        }
        String sanitized = fileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!sanitized.endsWith(".schem")) {
            sanitized = sanitized + ".schem";
        }
        int minX = Math.min(p1.getBlockX(), p2.getBlockX());
        int minY = Math.min(p1.getBlockY(), p2.getBlockY());
        int minZ = Math.min(p1.getBlockZ(), p2.getBlockZ());
        int maxX = Math.max(p1.getBlockX(), p2.getBlockX());
        int maxY = Math.max(p1.getBlockY(), p2.getBlockY());
        int maxZ = Math.max(p1.getBlockZ(), p2.getBlockZ());
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (volume <= 0 || volume > MAX_CAPTURE_BLOCKS) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Volume exceeds capture limit (" + MAX_CAPTURE_BLOCKS + " blocks)"));
        }
        Path target = schematicsDir.resolve(sanitized);
        World world = p1.getWorld();
        return engineSupplier.get()
                .captureRegion(world, minX, minY, minZ, maxX, maxY, maxZ, target)
                .thenApply(v -> target);
    }
}
