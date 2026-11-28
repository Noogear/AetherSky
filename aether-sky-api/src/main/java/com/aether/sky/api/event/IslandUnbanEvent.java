package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;

import java.util.UUID;

public final class IslandUnbanEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID targetId;

    public IslandUnbanEvent(Island island, UUID targetId, boolean async) {
        super(island, async);
        this.targetId = targetId;
    }

    public UUID targetId() {
        return targetId;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
