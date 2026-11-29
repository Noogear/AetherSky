package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;

/**
 * Fired before a team chat message is delivered to island members.
 */
public final class IslandChatEvent extends IslandEvent implements Cancellable {

    private final Player sender;
    private String message;
    private boolean cancelled;

    public IslandChatEvent(Island island, Player sender, String message, boolean async) {
        super(island, async);
        this.sender = sender;
        this.message = message;
    }

    public Player sender() {
        return sender;
    }

    public String message() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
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
