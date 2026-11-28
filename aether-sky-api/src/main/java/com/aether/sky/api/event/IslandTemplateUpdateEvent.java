package com.aether.sky.api.event;

import com.aether.sky.api.permission.PermissionTemplate;
import org.bukkit.event.HandlerList;

public final class IslandTemplateUpdateEvent extends AetherSkyEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final PermissionTemplate template;
    private final int affectedIslandsCount;

    public IslandTemplateUpdateEvent(PermissionTemplate template, int affectedIslandsCount, boolean async) {
        super(async);
        this.template = template;
        this.affectedIslandsCount = affectedIslandsCount;
    }

    public PermissionTemplate template() {
        return template;
    }

    public int affectedIslandsCount() {
        return affectedIslandsCount;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
