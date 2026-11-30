package com.aether.sky.api.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public abstract class AetherSkyEvent extends Event {

    protected AetherSkyEvent() {
        super(false);
    }

    protected AetherSkyEvent(boolean async) {
        super(async);
    }

    @Override
    public abstract HandlerList getHandlers();
}
