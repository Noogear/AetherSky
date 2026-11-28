package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;

import java.util.UUID;

public final class IslandMemberLeaveEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;
    private final boolean kicked;

    public IslandMemberLeaveEvent(Island island, UUID playerId, boolean kicked, boolean async) {
        super(island, async);
        this.playerId = playerId;
        this.kicked = kicked;
    }

    public UUID playerId() {
        return playerId;
    }

    public boolean kicked() {
        return kicked;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
