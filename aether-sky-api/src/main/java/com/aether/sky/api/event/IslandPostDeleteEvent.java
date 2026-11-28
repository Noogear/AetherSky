package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;

public final class IslandPostDeleteEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    public IslandPostDeleteEvent(Island island, boolean async) {
        super(island, async);
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
