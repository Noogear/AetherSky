package com.aether.sky.api.visual;

import com.aether.config.paper.MessageTemplate;
import com.aether.sky.api.island.IslandPoint;

import java.util.List;
import java.util.UUID;

public interface HologramHandle {

    UUID id();

    UUID islandId();

    IslandPoint point();

    List<MessageTemplate> lines();

    void updateLines(List<MessageTemplate> lines);

    void remove();
}
