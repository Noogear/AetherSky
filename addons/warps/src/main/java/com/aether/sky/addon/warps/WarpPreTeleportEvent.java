package com.aether.sky.addon.warps;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class WarpPreTeleportEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Island island;
    private final Player visitor;
    private final WarpRecord warp;
    private final TeleportSource source;
    private long visitCostScaled;
    private boolean cancelled;

    WarpPreTeleportEvent(Island island, Player visitor, WarpRecord warp, long fee, TeleportSource source) {
        this.island = island;
        this.visitor = visitor;
        this.warp = warp;
        this.visitCostScaled = fee;
        this.source = source;
    }

    public Island island() { return island; }
    public Player visitor() { return visitor; }
    public WarpRecord warp() { return warp; }
    public TeleportSource source() { return source; }
    public long visitCostScaled() { return visitCostScaled; }
    public void setVisitCostScaled(long fee) { this.visitCostScaled = Math.max(0, fee); }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
