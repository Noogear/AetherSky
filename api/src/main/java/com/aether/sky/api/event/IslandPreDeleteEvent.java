package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

public final class IslandPreDeleteEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private boolean cancelled;

    public IslandPreDeleteEvent(Island island, boolean async) {
        super(island, async);
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
