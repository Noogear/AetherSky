package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.jetbrains.annotations.Nullable;

/**
 * Fired when an island block or entity placement/spawn hits its configured limit.
 * Cancelling this event allows the placement or spawn to proceed.
 */
public final class IslandLimitReachedEvent extends IslandEvent implements Cancellable {

    public enum LimitKind {
        BLOCK,
        ENTITY
    }

    private final LimitKind kind;
    private final String targetKey;
    private final int currentCount;
    private final int limit;
    private final @Nullable Player actor;
    private boolean cancelled;

    public IslandLimitReachedEvent(
            Island island,
            LimitKind kind,
            String targetKey,
            int currentCount,
            int limit,
            @Nullable Player actor,
            boolean async
    ) {
        super(island, async);
        this.kind = kind;
        this.targetKey = targetKey;
        this.currentCount = currentCount;
        this.limit = limit;
        this.actor = actor;
    }

    public LimitKind kind() {
        return kind;
    }

    public String targetKey() {
        return targetKey;
    }

    public int currentCount() {
        return currentCount;
    }

    public int limit() {
        return limit;
    }

    public @Nullable Player actor() {
        return actor;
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
