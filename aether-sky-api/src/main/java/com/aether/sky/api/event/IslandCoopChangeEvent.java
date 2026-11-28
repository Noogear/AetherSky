package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public final class IslandCoopChangeEvent extends IslandEvent {

    public enum Action {
        ADD,
        UPDATE,
        REMOVE,
        EXPIRE
    }

    private static final HandlerList HANDLERS = new HandlerList();
    private final Action action;
    private final UUID targetId;
    private final @Nullable IslandCoop coop;

    public IslandCoopChangeEvent(Island island, Action action, UUID targetId, @Nullable IslandCoop coop, boolean async) {
        super(island, async);
        this.action = action;
        this.targetId = targetId;
        this.coop = coop;
    }

    public Action action() {
        return action;
    }

    public UUID targetId() {
        return targetId;
    }

    public @Nullable IslandCoop coop() {
        return coop;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
