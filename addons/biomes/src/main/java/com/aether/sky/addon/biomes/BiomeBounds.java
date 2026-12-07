package com.aether.sky.addon.biomes;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Inclusive 3D block bounds for a biome replacement operation, guaranteed to stay clipped
 * inside the target island's protection boundary and world height range.
 */
public record BiomeBounds(
        int minX,
        int maxX,
        int minY,
        int maxY,
        int minZ,
        int maxZ
) {
    public BiomeBounds {
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException(
                    "Invalid biome bounds: [" + minX + ".." + maxX + ", " + minY + ".." + maxY + ", " + minZ + ".." + maxZ + "]");
        }
    }

    public static BiomeBounds forIsland(Island island, World world) {
        return forIsland(island.geometry(), world.getMinHeight(), world.getMaxHeight() - 1);
    }

    public static BiomeBounds forIsland(IslandGeometry geom, int minY, int maxY) {
        return new BiomeBounds(
                geom.minBlockX(), geom.maxBlockX(),
                minY, maxY,
                geom.minBlockZ(), geom.maxBlockZ()
        );
    }

    public static @Nullable BiomeBounds forChunkClipped(IslandGeometry geom, int chunkX, int chunkZ, int minY, int maxY) {
        if (!geom.containsChunk(chunkX, chunkZ) || minY > maxY) return null;
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        return new BiomeBounds(minX, minX | 15, minY, maxY, minZ, minZ | 15);
    }

    public static @Nullable BiomeBounds forRangeClipped(
            IslandGeometry geom,
            int centerX,
            int centerZ,
            int radius,
            int minY,
            int maxY
    ) {
        int r = Math.max(0, radius);
        return clip(geom, centerX - r, centerX + r, minY, maxY, centerZ - r, centerZ + r);
    }

    public static @Nullable BiomeBounds clip(
            IslandGeometry geom,
            int rawMinX,
            int rawMaxX,
            int minY,
            int maxY,
            int rawMinZ,
            int rawMaxZ
    ) {
        int cMinX = Math.max(geom.minBlockX(), rawMinX);
        int cMaxX = Math.min(geom.maxBlockX(), rawMaxX);
        int cMinZ = Math.max(geom.minBlockZ(), rawMinZ);
        int cMaxZ = Math.min(geom.maxBlockZ(), rawMaxZ);
        if (cMinX > cMaxX || cMinZ > cMaxZ || minY > maxY) {
            return null;
        }
        return new BiomeBounds(cMinX, cMaxX, minY, maxY, cMinZ, cMaxZ);
    }

    public int widthX() {
        return maxX - minX + 1;
    }

    public int heightY() {
        return maxY - minY + 1;
    }

    public int lengthZ() {
        return maxZ - minZ + 1;
    }

    public long areaBlocks() {
        return (long) widthX() * (long) lengthZ();
    }

    public int minChunkX() {
        return minX >> 4;
    }

    public int maxChunkX() {
        return maxX >> 4;
    }

    public int minChunkZ() {
        return minZ >> 4;
    }

    public int maxChunkZ() {
        return maxZ >> 4;
    }

    public int chunkCount() {
        return (maxChunkX() - minChunkX() + 1) * (maxChunkZ() - minChunkZ() + 1);
    }

    public List<long[]> chunkCoords() {
        int count = chunkCount();
        List<long[]> out = new ArrayList<>(count);
        for (int cx = minChunkX(); cx <= maxChunkX(); cx++) {
            for (int cz = minChunkZ(); cz <= maxChunkZ(); cz++) {
                out.add(new long[]{cx, cz});
            }
        }
        return out;
    }

    /**
     * Exact 4x4x4 biome grid cell X indices covering {@code [minX, maxX]} without boundary gaps.
     */
    public int minCellX() {
        return minX >> 2;
    }

    public int maxCellX() {
        return maxX >> 2;
    }

    public int minCellY() {
        return minY >> 2;
    }

    public int maxCellY() {
        return maxY >> 2;
    }

    public int minCellZ() {
        return minZ >> 2;
    }

    public int maxCellZ() {
        return maxZ >> 2;
    }

    public int clampXForCell(int cellX) {
        return Math.max(minX, Math.min(maxX, cellX << 2));
    }

    public int clampYForCell(int cellY) {
        return Math.max(minY, Math.min(maxY, cellY << 2));
    }

    public int clampZForCell(int cellZ) {
        return Math.max(minZ, Math.min(maxZ, cellZ << 2));
    }
}
