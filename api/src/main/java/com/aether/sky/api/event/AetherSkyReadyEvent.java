package com.aether.sky.api.event;

import org.bukkit.event.HandlerList;

public final class AetherSkyReadyEvent extends AetherSkyEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    public AetherSkyReadyEvent() {
        super(false);
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
