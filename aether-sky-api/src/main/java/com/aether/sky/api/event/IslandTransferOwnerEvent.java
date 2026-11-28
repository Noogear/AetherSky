package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

import java.util.UUID;

public final class IslandTransferOwnerEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID previousOwner;
    private final UUID newOwner;
    private boolean cancelled;

    public IslandTransferOwnerEvent(Island island, UUID previousOwner, UUID newOwner, boolean async) {
        super(island, async);
        this.previousOwner = previousOwner;
        this.newOwner = newOwner;
    }

    public UUID previousOwner() {
        return previousOwner;
    }

    public UUID newOwner() {
        return newOwner;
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
