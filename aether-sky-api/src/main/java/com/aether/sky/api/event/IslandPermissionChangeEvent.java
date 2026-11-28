package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.TriState;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public final class IslandPermissionChangeEvent extends IslandEvent {

    public enum TargetKind {
        ROLE,
        MEMBER,
        GUEST
    }

    private static final HandlerList HANDLERS = new HandlerList();
    private final TargetKind targetKind;
    private final @Nullable UUID targetId;
    private final IslandPermission permission;
    private final TriState state;

    public IslandPermissionChangeEvent(
            Island island,
            TargetKind targetKind,
            @Nullable UUID targetId,
            IslandPermission permission,
            TriState state,
            boolean async
    ) {
        super(island, async);
        this.targetKind = targetKind;
        this.targetId = targetId;
        this.permission = permission;
        this.state = state;
    }

    public TargetKind targetKind() {
        return targetKind;
    }

    public @Nullable UUID targetId() {
        return targetId;
    }

    public IslandPermission permission() {
        return permission;
    }

    public TriState state() {
        return state;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
