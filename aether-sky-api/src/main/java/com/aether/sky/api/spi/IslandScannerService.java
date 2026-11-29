package com.aether.sky.api.spi;

import com.aether.sky.api.island.Island;
import org.bukkit.Material;

import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Standard SPI for island block counting, worth calculation, and level addons.
 */
public interface IslandScannerService {

    record ScanSnapshot(
            UUID islandId,
            Map<Material, Long> blockCounts,
            double totalWorth,
            long computedLevel,
            long scannedAt
    ) {
    }

    IslandScannerService NOOP = new IslandScannerService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public CompletableFuture<ScanSnapshot> scanIsland(Island island) {
            return CompletableFuture.completedFuture(new ScanSnapshot(island.id(), Map.of(), 0.0, 0L, System.currentTimeMillis()));
        }

        @Override
        public OptionalDouble cachedWorth(UUID islandId) {
            return OptionalDouble.empty();
        }

        @Override
        public OptionalLong cachedLevel(UUID islandId) {
            return OptionalLong.empty();
        }
    };

    boolean isAvailable();

    CompletableFuture<ScanSnapshot> scanIsland(Island island);

    OptionalDouble cachedWorth(UUID islandId);

    OptionalLong cachedLevel(UUID islandId);
}
