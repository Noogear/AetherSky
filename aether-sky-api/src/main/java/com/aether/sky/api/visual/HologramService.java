package com.aether.sky.api.visual;

import com.aether.config.paper.MessageTemplate;
import com.aether.sky.api.island.IslandPoint;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HologramService {

    boolean isAvailable();

    HologramHandle create(UUID islandId, IslandPoint point, List<MessageTemplate> lines);

    Optional<HologramHandle> get(UUID hologramId);

    void remove(UUID hologramId);

    void removeAllForIsland(UUID islandId);

    default Collection<HologramHandle> listForIsland(UUID islandId) {
        return List.of();
    }
}
