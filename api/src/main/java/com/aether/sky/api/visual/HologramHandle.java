package com.aether.sky.api.visual;

import com.aether.sky.api.island.IslandPoint;
import com.aether.text.CompiledMessage;

import java.util.List;
import java.util.UUID;

public interface HologramHandle {

    UUID id();

    UUID islandId();

    IslandPoint point();

    List<CompiledMessage> lines();

    void updateLines(List<CompiledMessage> lines);

    void remove();
}
