package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.block.Biome;
import org.bukkit.event.Cancellable;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired before an island's biome is changed.
 */
public final class IslandBiomeChangeEvent extends IslandEvent implements Cancellable {

    private final Biome biome;
    private final @Nullable UUID actorId;
    private boolean cancelled;

    public IslandBiomeChangeEvent(Island island, Biome biome, @Nullable UUID actorId, boolean async) {
        super(island, async);
        this.biome = biome;
        this.actorId = actorId;
    }

    public Biome biome() {
        return biome;
    }

    public @Nullable UUID actorId() {
        return actorId;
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
