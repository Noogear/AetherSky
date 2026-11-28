package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandSetting;
import org.bukkit.event.HandlerList;

public final class IslandSettingChangeEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final IslandSetting setting;
    private final boolean oldValue;
    private final boolean newValue;

    public IslandSettingChangeEvent(Island island, IslandSetting setting, boolean oldValue, boolean newValue, boolean async) {
        super(island, async);
        this.setting = setting;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    public IslandSetting setting() {
        return setting;
    }

    public boolean oldValue() {
        return oldValue;
    }

    public boolean newValue() {
        return newValue;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
