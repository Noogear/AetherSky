package com.aether.sky.core.world;

import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.grid.GridMath;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class PersistentChunkGuard {
    public record Snapshot(Set<Long> blockedGridKeys, Map<String, Set<Long>> blockedChunksByWorld,
                           Set<Long> manuallyReservedGridKeys, int maxSlotSkip) {
        public static final Snapshot EMPTY = new Snapshot(Set.of(), Map.of(), Set.of(), 4096);

        public boolean blocksExpansion(IslandGeometry geometry, int newSize) {
            if (newSize <= geometry.sizeChunks()) {
                return false;
            }
            if (manuallyReservedGridKeys.contains(GridMath.pack(geometry.gridX(), geometry.gridZ()))) {
                return true;
            }
            int minX = (geometry.centerX() >> 4) - (newSize >>> 1);
            int minZ = (geometry.centerZ() >> 4) - (newSize >>> 1);
            for (Set<Long> chunks : blockedChunksByWorld.values()) {
                for (long key : chunks) {
                    int x = GridMath.unpackX(key);
                    int z = GridMath.unpackZ(key);
                    if (x >= minX && x < minX + newSize && z >= minZ && z < minZ + newSize
                            && !geometry.containsChunk(x, z)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private final AetherScheduler scheduler;
    private final Supplier<CoreConfig.ProtectionSection> config;

    public PersistentChunkGuard(AetherScheduler scheduler, Supplier<CoreConfig.ProtectionSection> config) {
        this.scheduler = scheduler;
        this.config = config;
    }

    public boolean allowsAdminBypass() {
        return config.get().effectivePersistentChunkProtection().allowAdminBypass();
    }

    public CompletableFuture<Snapshot> snapshot(GameModeAddon mode) {
        var protection = config.get();
        if (!protection.effectivePersistentChunkProtection().enabled() || Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(Snapshot.EMPTY);
        }
        CompletableFuture<Snapshot> result = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                result.complete(collect(mode, protection));
            } catch (RuntimeException error) {
                result.completeExceptionally(error);
            }
        };
        if (PaperRuntime.isFolia() ? Bukkit.isGlobalTickThread() : Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            scheduler.runGlobal(task);
        }
        return result;
    }

    private static Snapshot collect(GameModeAddon mode, CoreConfig.ProtectionSection protection) {
        var cfg = protection.effectivePersistentChunkProtection();
        Set<Long> reserved = new HashSet<>();
        if (cfg.reservedGridSlots() != null) {
            for (String value : cfg.reservedGridSlots()) {
                String[] parts = value.split(",", -1);
                if (parts.length != 2) {
                    throw new IllegalArgumentException("Invalid reserved grid slot: " + value);
                }
                reserved.add(GridMath.pack(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())));
            }
        }
        Set<String> ignored = cfg.ignoredPlugins() == null ? Set.of("aethersky") : cfg.ignoredPlugins().stream()
                .map(plugin -> plugin.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        Set<Long> grids = new HashSet<>(reserved);
        Map<String, Set<Long>> worlds = new HashMap<>();
        for (String name : mode.allWorldNames()) {
            World world = Bukkit.getWorld(name);
            Set<Long> chunks = new HashSet<>();
            if (world != null) {
                if (cfg.protectWorldSpawnChunks()) {
                    var spawn = world.getSpawnLocation();
                    chunks.add(GridMath.pack(spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4));
                }
                if (PaperRuntime.isFolia()) {
                    // Folia versions whose aggregate ticket APIs resolve live chunks require coordinate lookups.
                    for (Chunk chunk : world.getLoadedChunks()) {
                        int x = chunk.getX();
                        int z = chunk.getZ();
                        if ((cfg.protectForceLoadedChunks() && world.isChunkForceLoaded(x, z))
                                || (cfg.protectPluginManagedChunks() && world.getPluginChunkTickets(x, z).stream()
                                .anyMatch(plugin -> !ignored.contains(plugin.getName().toLowerCase(Locale.ROOT))))) {
                            chunks.add(GridMath.pack(x, z));
                        }
                    }
                } else {
                    if (cfg.protectForceLoadedChunks()) {
                        world.getForceLoadedChunks().forEach(chunk -> chunks.add(GridMath.pack(chunk.getX(), chunk.getZ())));
                    }
                    if (cfg.protectPluginManagedChunks()) {
                        world.getPluginChunkTickets().forEach((plugin, tickets) -> {
                            if (!ignored.contains(plugin.getName().toLowerCase(Locale.ROOT))) {
                                tickets.forEach(chunk -> chunks.add(GridMath.pack(chunk.getX(), chunk.getZ())));
                            }
                        });
                    }
                }
            }
            var spawnRegion = protection.effectiveSpawnRegion();
            if (cfg.protectSpawnRegion() && spawnRegion.enabled() && name.equals(spawnRegion.worldName())) {
                rectangle(chunks, (spawnRegion.centerX() - spawnRegion.radius()) >> 4,
                        (spawnRegion.centerX() + spawnRegion.radius()) >> 4,
                        (spawnRegion.centerZ() - spawnRegion.radius()) >> 4,
                        (spawnRegion.centerZ() + spawnRegion.radius()) >> 4);
            }
            if (!chunks.isEmpty()) {
                worlds.put(name, Set.copyOf(chunks));
                for (long key : chunks) {
                    grids.add(GridMath.pack(GridMath.chunkToGridCoord(GridMath.unpackX(key), mode.spacingChunks()),
                            GridMath.chunkToGridCoord(GridMath.unpackZ(key), mode.spacingChunks())));
                }
            }
        }
        return new Snapshot(Set.copyOf(grids), Map.copyOf(worlds), Set.copyOf(reserved),
                Math.clamp(cfg.maxSlotSkip(), 16, 100_000));
    }

    private static void rectangle(Set<Long> chunks, int minX, int maxX, int minZ, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                chunks.add(GridMath.pack(x, z));
            }
        }
    }
}
