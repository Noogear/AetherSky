package com.aether.sky.core.world;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.island.SpatialIndex;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Identifies and physically deletes unoccupied Anvil region ({@code r.<rx>.<rz>.mca}) files
 * that no longer intersect any active or soft-deleted island and have no loaded chunks.
 */
public final class RegionPurgeService {

    private static final Pattern MCA_PATTERN = Pattern.compile("^r\\.(-?\\d+)\\.(-?\\d+)\\.mca$");

    public record RegionCandidate(int regionX, int regionZ, Path file, long sizeBytes) {
    }

    public record PurgeReport(int scannedRegions, int candidateRegions, int deletedRegions, long reclaimedBytes) {
    }

    private final SpatialIndex spatial;

    public RegionPurgeService(SpatialIndex spatial) {
        this.spatial = spatial;
    }

    public List<RegionCandidate> scanPurgeableRegions(World world, Collection<? extends Island> extraProtectedIslands) {
        Path regionDir = resolveRegionDir(world);
        return scanPurgeableRegionsInDir(regionDir, world.getName(), world, extraProtectedIslands);
    }

    public List<RegionCandidate> scanPurgeableRegionsInDir(
            Path regionDir,
            String worldName,
            @Nullable World liveWorld,
            Collection<? extends Island> extraProtectedIslands
    ) {
        if (!Files.isDirectory(regionDir)) {
            return List.of();
        }
        List<IslandGeometry> occupied = new ArrayList<>();
        for (Island isl : spatial.allActiveIslands()) {
            if (worldName.equals(isl.geometry().primaryWorld())) {
                occupied.add(isl.geometry());
            }
        }
        if (extraProtectedIslands != null) {
            for (Island isl : extraProtectedIslands) {
                if (worldName.equals(isl.geometry().primaryWorld())) {
                    occupied.add(isl.geometry());
                }
            }
        }

        List<RegionCandidate> candidates = new ArrayList<>();
        try (Stream<Path> files = Files.list(regionDir)) {
            files.filter(Files::isRegularFile).forEach(file -> {
                Matcher m = MCA_PATTERN.matcher(file.getFileName().toString());
                if (!m.matches()) {
                    return;
                }
                int rx = Integer.parseInt(m.group(1));
                int rz = Integer.parseInt(m.group(2));
                int minBlockX = rx << 9;
                int maxBlockX = minBlockX + 511;
                int minBlockZ = rz << 9;
                int maxBlockZ = minBlockZ + 511;

                if (intersectsAny(minBlockX, maxBlockX, minBlockZ, maxBlockZ, occupied)) {
                    return;
                }
                if (liveWorld != null && hasAnyLoadedChunk(liveWorld, rx, rz)) {
                    return;
                }
                try {
                    candidates.add(new RegionCandidate(rx, rz, file, Files.size(file)));
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
        return candidates;
    }

    public PurgeReport purgeEmptyRegions(World world, Collection<? extends Island> extraProtectedIslands) {
        Path regionDir = resolveRegionDir(world);
        return purgeEmptyRegionsInDir(regionDir, world.getName(), world, extraProtectedIslands);
    }

    public PurgeReport purgeEmptyRegionsInDir(
            Path regionDir,
            String worldName,
            @Nullable World liveWorld,
            Collection<? extends Island> extraProtectedIslands
    ) {
        int totalMca = countMcaFiles(regionDir);
        List<RegionCandidate> candidates = scanPurgeableRegionsInDir(regionDir, worldName, liveWorld, extraProtectedIslands);
        int deleted = 0;
        long bytes = 0L;
        for (RegionCandidate c : candidates) {
            try {
                if (Files.deleteIfExists(c.file())) {
                    deleted++;
                    bytes += c.sizeBytes();
                }
            } catch (IOException ignored) {
            }
        }
        return new PurgeReport(totalMca, candidates.size(), deleted, bytes);
    }

    private static boolean intersectsAny(int minX, int maxX, int minZ, int maxZ, List<IslandGeometry> occupied) {
        for (IslandGeometry g : occupied) {
            int islMinX = g.centerX() - g.maxRadius();
            int islMaxX = g.centerX() + g.maxRadius();
            int islMinZ = g.centerZ() - g.maxRadius();
            int islMaxZ = g.centerZ() + g.maxRadius();
            if (maxX >= islMinX && minX <= islMaxX && maxZ >= islMinZ && minZ <= islMaxZ) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyLoadedChunk(World world, int rx, int rz) {
        int baseCx = rx << 5;
        int baseCz = rz << 5;
        for (int dx = 0; dx < 32; dx++) {
            for (int dz = 0; dz < 32; dz++) {
                if (world.isChunkLoaded(baseCx + dx, baseCz + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int countMcaFiles(Path regionDir) {
        if (!Files.isDirectory(regionDir)) {
            return 0;
        }
        try (Stream<Path> s = Files.list(regionDir)) {
            return (int) s.filter(p -> Files.isRegularFile(p) && MCA_PATTERN.matcher(p.getFileName().toString()).matches()).count();
        } catch (IOException ex) {
            return 0;
        }
    }

    private static Path resolveRegionDir(World world) {
        Path folder = world.getWorldFolder().toPath();
        return switch (world.getEnvironment()) {
            case NETHER -> folder.resolve("DIM-1").resolve("region");
            case THE_END -> folder.resolve("DIM1").resolve("region");
            default -> folder.resolve("region");
        };
    }
}
