package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;

import java.util.UUID;

public final class IslandMemberJoinEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;

    public IslandMemberJoinEvent(Island island, UUID playerId, boolean async) {
        super(island, async);
        this.playerId = playerId;
    }

    public UUID playerId() {
        return playerId;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
