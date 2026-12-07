package com.aether.sky.addon.warps;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class WarpSponsorPurchaseEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Island island;
    private final Player actor;
    private final WarpRecord warp;
    private final String tierId;
    private int durationMinutes;
    private double cost;
    private boolean cancelled;

    WarpSponsorPurchaseEvent(Island island, Player actor, WarpRecord warp, WarpsConfig.SponsorTier tier) {
        this.island = island;
        this.actor = actor;
        this.warp = warp;
        this.tierId = tier.id();
        this.durationMinutes = tier.durationMinutes();
        this.cost = tier.cost();
    }

    public Island island() { return island; }
    public Player actor() { return actor; }
    public WarpRecord warp() { return warp; }
    public String tierId() { return tierId; }
    public int durationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int minutes) { this.durationMinutes = minutes; }
    public double cost() { return cost; }
    public void setCost(double cost) { this.cost = cost; }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
