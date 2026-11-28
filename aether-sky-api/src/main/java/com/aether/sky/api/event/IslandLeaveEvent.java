package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

public final class IslandLeaveEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;

    public IslandLeaveEvent(Island island, Player player) {
        super(island, false);
        this.player = player;
    }

    public Player player() {
        return player;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
