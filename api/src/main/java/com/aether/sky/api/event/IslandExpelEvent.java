package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

import java.util.UUID;

public final class IslandExpelEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID targetId;
    private boolean cancelled;

    public IslandExpelEvent(Island island, UUID targetId, boolean async) {
        super(island, async);
        this.targetId = targetId;
    }

    public UUID targetId() {
        return targetId;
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
