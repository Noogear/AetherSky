package com.aether.sky.api.event;

import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public final class IslandPreCreateEvent extends AetherSkyEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID ownerId;
    private final GameModeAddon gameMode;
    private @Nullable String schematicName;
    private boolean cancelled;

    public IslandPreCreateEvent(UUID ownerId, GameModeAddon gameMode, @Nullable String schematicName, boolean async) {
        super(async);
        this.ownerId = ownerId;
        this.gameMode = gameMode;
        this.schematicName = schematicName;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public GameModeAddon gameMode() {
        return gameMode;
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
