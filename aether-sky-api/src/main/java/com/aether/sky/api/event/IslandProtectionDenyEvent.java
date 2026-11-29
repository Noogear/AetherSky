package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandPermission;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.jetbrains.annotations.Nullable;

/**
 * Fired right before AetherSky denies a player action due to missing island permission.
 * Cancelling this event overrides the denial and allows the action to proceed
 * (useful for chest shops, quest NPCs, or custom region addons).
 */
public final class IslandProtectionDenyEvent extends AetherSkyEvent implements Cancellable {

    private final @Nullable Island island;
    private final Player player;
    private final Location location;
    private final IslandPermission permission;
    private boolean cancelled;

    public IslandProtectionDenyEvent(
            @Nullable Island island,
            Player player,
            Location location,
            IslandPermission permission,
            boolean async
    ) {
        super(async);
        this.island = island;
        this.player = player;
        this.location = location;
        this.permission = permission;
    }

    public @Nullable Island island() {
        return island;
    }

    public Player player() {
        return player;
    }

    public Location location() {
        return location;
    }

    public IslandPermission permission() {
        return permission;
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
