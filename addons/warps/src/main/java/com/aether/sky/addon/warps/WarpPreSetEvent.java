package com.aether.sky.addon.warps;

import com.aether.sky.api.island.Island;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class WarpPreSetEvent extends Event implements Cancellable {
    public enum OperationType { CREATE, MOVE, RENAME, UPDATE_META }

    private static final HandlerList HANDLERS = new HandlerList();
    private final OperationType operation;
    private final Island island;
    private final Player actor;
    private final String warpName;
    private final Location location;
    private boolean cancelled;
    private String cancelReason;
    private double cost;

    WarpPreSetEvent(OperationType operation, Island island, Player actor, String warpName, Location location, double cost) {
        this.operation = operation;
        this.island = island;
        this.actor = actor;
        this.warpName = warpName;
        this.location = location;
        this.cost = cost;
    }

    public OperationType operation() { return operation; }
    public Island island() { return island; }
    public Player actor() { return actor; }
    public String warpName() { return warpName; }
    public Location location() { return location == null ? null : location.clone(); }
    public double cost() { return cost; }
    public void setCost(double cost) { this.cost = cost; }
    public String cancelReason() { return cancelReason; }
    public void setCancelReason(String reason) { this.cancelReason = reason; }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
