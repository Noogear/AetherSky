package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

public final class IslandSizeChangeEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final int oldSizeChunks;
    private final int newSizeChunks;
    private boolean cancelled;

    public IslandSizeChangeEvent(Island island, int oldSizeChunks, int newSizeChunks, boolean async) {
        super(island, async);
        this.oldSizeChunks = oldSizeChunks;
        this.newSizeChunks = newSizeChunks;
    }

    public int oldSizeChunks() {
        return oldSizeChunks;
    }

    public int newSizeChunks() {
        return newSizeChunks;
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
