package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateBindingMode;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;

public final class IslandTemplateApplyEvent extends IslandEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final PermissionTemplate template;
    private final TemplateBindingMode bindingMode;
    private boolean cancelled;

    public IslandTemplateApplyEvent(
            Island island,
            PermissionTemplate template,
            TemplateBindingMode bindingMode,
            boolean async
    ) {
        super(island, async);
        this.template = template;
        this.bindingMode = bindingMode;
    }

    public PermissionTemplate template() {
        return template;
    }

    public TemplateBindingMode bindingMode() {
        return bindingMode;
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
