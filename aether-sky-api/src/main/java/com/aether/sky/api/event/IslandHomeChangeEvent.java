package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

public final class IslandHomeChangeEvent extends IslandEvent {

    public enum Action {
        SET,
        DELETE,
        RENAME,
        RESET
    }

    private static final HandlerList HANDLERS = new HandlerList();
    private final Action action;
    private final String homeName;
    private final @Nullable IslandPoint location;

    public IslandHomeChangeEvent(Island island, Action action, String homeName, @Nullable IslandPoint location, boolean async) {
        super(island, async);
        this.action = action;
        this.homeName = homeName;
        this.location = location;
    }

    public Action action() {
        return action;
    }

    public String homeName() {
        return homeName;
    }

    public @Nullable IslandPoint location() {
        return location;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
