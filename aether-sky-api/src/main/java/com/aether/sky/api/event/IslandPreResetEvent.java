package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

public final class IslandPreResetEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final @Nullable Player actor;
    private @Nullable String schematicName;
    private boolean cancelled;

    public IslandPreResetEvent(Island island, @Nullable Player actor, @Nullable String schematicName, boolean async) {
        super(island, async);
        this.actor = actor;
        this.schematicName = schematicName;
    }

    public @Nullable Player actor() {
        return actor;
    }

    public @Nullable String schematicName() {
        return schematicName;
    }

    public void setSchematicName(@Nullable String schematicName) {
        this.schematicName = schematicName;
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
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
