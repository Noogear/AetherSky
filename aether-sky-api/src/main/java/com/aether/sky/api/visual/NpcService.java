package com.aether.sky.api.visual;

import com.aether.sky.api.island.IslandPoint;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NpcService {

    boolean isAvailable();

    NpcHandle spawn(UUID islandId, IslandPoint point, Component displayName, @Nullable String skinPlayerName);

    Optional<NpcHandle> get(UUID npcId);

    void remove(UUID npcId);

    void removeAllForIsland(UUID islandId);

    default Collection<NpcHandle> listForIsland(UUID islandId) {
        return List.of();
    }
}
