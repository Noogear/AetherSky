package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;

public abstract class IslandEvent extends AetherSkyEvent {

    private final Island island;

    protected IslandEvent(Island island) {
        super(false);
        this.island = island;
    }

    protected IslandEvent(Island island, boolean async) {
        super(async);
        this.island = island;
    }

    public Island island() {
        return island;
    }
}
