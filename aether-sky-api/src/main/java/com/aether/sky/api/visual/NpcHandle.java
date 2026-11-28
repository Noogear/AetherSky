package com.aether.sky.api.visual;

import com.aether.sky.api.island.IslandPoint;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public interface NpcHandle {

    UUID id();

    UUID islandId();

    IslandPoint point();

    Component displayName();

    @Nullable String skinName();

    void remove();
}
