package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandPermission;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Fired right before AetherSky denies a player action due to missing island permission.
 * Cancelling this event overrides the denial and allows the action to proceed; addons may also
 * tag {@link #setDecisionSource(String)} or {@link #setErrorCode(ErrorCode)} for {@code /asky why} tracing.
 */
public final class IslandProtectionDenyEvent extends AetherSkyEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final @Nullable Island island;
    private final Player player;
    private final Location location;
    private final IslandPermission permission;
    private boolean cancelled;
    private @Nullable String decisionSource;
    private @Nullable ErrorCode errorCode;
    private @Nullable Component customReason;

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

    public @Nullable Island island() { return island; }
    public Player player() { return player; }
    public Location location() { return location; }
    public IslandPermission permission() { return permission; }

    public @Nullable String decisionSource() { return decisionSource; }
    public void setDecisionSource(@Nullable String decisionSource) { this.decisionSource = decisionSource; }

    public @Nullable ErrorCode errorCode() { return errorCode; }
    public void setErrorCode(@Nullable ErrorCode errorCode) { this.errorCode = errorCode; }

    public @Nullable Component customReason() { return customReason; }
    public void setCustomReason(@Nullable Component customReason) { this.customReason = customReason; }

    /**
     * Convenience helper for addons overriding a protection deny with explicit attribution for {@code /asky why}.
     */
    public void allowBy(String addonId) {
        this.cancelled = true;
        this.decisionSource = addonId;
    }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }

    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
