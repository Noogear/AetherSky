package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandWarp;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;

/**
 * Fired before a player teleports to a named island warp.
 */
public final class IslandWarpTeleportEvent extends IslandEvent implements Cancellable {

    private final Player player;
    private final IslandWarp warp;
    private boolean cancelled;

    public IslandWarpTeleportEvent(Island island, Player player, IslandWarp warp, boolean async) {
        super(island, async);
        this.player = player;
        this.warp = warp;
    }

    public Player player() {
        return player;
    }

    public IslandWarp warp() {
        return warp;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    private static final org.bukkit.event.HandlerList HANDLERS = new org.bukkit.event.HandlerList();

    @Override
    public @org.jetbrains.annotations.NotNull org.bukkit.event.HandlerList getHandlers() {
        return HANDLERS;
    }

    public static org.bukkit.event.HandlerList getHandlerList() {
        return HANDLERS;
    }
}
