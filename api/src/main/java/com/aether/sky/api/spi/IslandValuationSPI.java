package com.aether.sky.api.spi;

import com.aether.sky.api.island.Island;

@FunctionalInterface
public interface IslandValuationSPI {
    long valuationPoints(Island island);
}
