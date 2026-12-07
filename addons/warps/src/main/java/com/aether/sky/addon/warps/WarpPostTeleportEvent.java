package com.aether.sky.addon.warps;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class WarpPostTeleportEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Island island;
    private final Player visitor;
    private final WarpRecord warp;
    private final boolean countedAsNewVisit;
    private final long paidFeeScaled;

    WarpPostTeleportEvent(Island island, Player visitor, WarpRecord warp, boolean countedAsNewVisit, long paidFeeScaled) {
        this.island = island;
        this.visitor = visitor;
        this.warp = warp;
        this.countedAsNewVisit = countedAsNewVisit;
        this.paidFeeScaled = paidFeeScaled;
    }

    public Island island() { return island; }
    public Player visitor() { return visitor; }
    public WarpRecord warp() { return warp; }
    public boolean countedAsNewVisit() { return countedAsNewVisit; }
    public long paidFeeScaled() { return paidFeeScaled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
