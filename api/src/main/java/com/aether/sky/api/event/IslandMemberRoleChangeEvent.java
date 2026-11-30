package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired when a member's assigned role on an island changes.
 */
public final class IslandMemberRoleChangeEvent extends IslandEvent {

    private final UUID memberId;
    private final @Nullable UUID previousRoleId;
    private final @Nullable UUID newRoleId;

    public IslandMemberRoleChangeEvent(
            Island island,
            UUID memberId,
            @Nullable UUID previousRoleId,
            @Nullable UUID newRoleId,
            boolean async
    ) {
        super(island, async);
        this.memberId = memberId;
        this.previousRoleId = previousRoleId;
        this.newRoleId = newRoleId;
    }

    public UUID memberId() {
        return memberId;
    }

    public @Nullable UUID previousRoleId() {
        return previousRoleId;
    }

    public @Nullable UUID newRoleId() {
        return newRoleId;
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
