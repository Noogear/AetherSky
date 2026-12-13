package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;

/** Level providers fire this after publishing the updated scanner snapshot. */
public final class IslandLevelChangeEvent extends IslandEvent {
    private static final HandlerList HANDLERS = new HandlerList();
    private final long oldLevel;
    private final long newLevel;

    public IslandLevelChangeEvent(Island island, long oldLevel, long newLevel, boolean async) {
        super(island, async);
        this.oldLevel = oldLevel;
        this.newLevel = newLevel;
    }

    public long oldLevel() { return oldLevel; }
    public long newLevel() { return newLevel; }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
