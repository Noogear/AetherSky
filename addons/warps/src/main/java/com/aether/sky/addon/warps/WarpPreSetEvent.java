package com.aether.sky.addon.warps;

import com.aether.sky.api.island.Island;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Cancellable pre-operation event fired by {@code AS-Warps} before creating or updating an island warp.
 * Listeners may cancel creation or override the computed {@link #cost()}.
 */
public final class WarpPreSetEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Island island;
    private final Player actor;
    private final String warpName;
    private final Location location;
    private final boolean isPublic;
    private final boolean isNew;
    private final boolean adminBypass;
    private double cost;
    private boolean cancelled;
    private @Nullable String cancelReason;

    public WarpPreSetEvent(
            Island island,
            Player actor,
            String warpName,
            Location location,
            boolean isPublic,
            boolean isNew,
            boolean adminBypass,
            double cost,
            boolean async
    ) {
        super(async);
        this.island = Objects.requireNonNull(island, "island");
        this.actor = Objects.requireNonNull(actor, "actor");
        this.warpName = Objects.requireNonNull(warpName, "warpName");
        this.location = Objects.requireNonNull(location, "location");
        this.isPublic = isPublic;
        this.isNew = isNew;
        this.adminBypass = adminBypass;
        this.cost = Math.max(0.0, cost);
    }

    public Island island() { return island; }
    public Player actor() { return actor; }
    public String warpName() { return warpName; }
    public Location location() { return location; }
    public boolean isPublic() { return isPublic; }
    public boolean isNew() { return isNew; }
    public boolean adminBypass() { return adminBypass; }
    public double cost() { return cost; }

    public void setCost(double cost) {
        this.cost = Math.max(0.0, cost);
    }

    public @Nullable String cancelReason() { return cancelReason; }

    public void setCancelReason(@Nullable String cancelReason) {
        this.cancelReason = cancelReason;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
