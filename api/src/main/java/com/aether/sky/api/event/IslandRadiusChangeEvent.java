package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

public final class IslandRadiusChangeEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final int oldRadius;
    private int newRadius;
    private boolean cancelled;

    public IslandRadiusChangeEvent(Island island, int oldRadius, int newRadius, boolean async) {
        super(island, async);
        this.oldRadius = oldRadius;
        this.newRadius = newRadius;
    }

    public int oldRadius() {
        return oldRadius;
    }

    public int newRadius() {
        return newRadius;
    }

    public void setNewRadius(int newRadius) {
        this.newRadius = newRadius;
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
