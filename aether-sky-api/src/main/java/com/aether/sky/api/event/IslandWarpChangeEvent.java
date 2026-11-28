package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandWarp;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

public final class IslandWarpChangeEvent extends IslandEvent {

    public enum Action {
        SET,
        DELETE
    }

    private static final HandlerList HANDLERS = new HandlerList();
    private final Action action;
    private final String warpName;
    private final @Nullable IslandWarp warp;

    public IslandWarpChangeEvent(Island island, Action action, String warpName, @Nullable IslandWarp warp, boolean async) {
        super(island, async);
        this.action = action;
        this.warpName = warpName;
        this.warp = warp;
    }

    public Action action() {
        return action;
    }

    public String warpName() {
        return warpName;
    }

    public @Nullable IslandWarp warp() {
        return warp;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
