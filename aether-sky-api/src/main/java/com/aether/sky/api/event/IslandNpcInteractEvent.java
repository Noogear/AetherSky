package com.aether.sky.api.event;

import com.aether.sky.api.visual.NpcHandle;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

public final class IslandNpcInteractEvent extends AetherSkyEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    public enum InteractionType {
        INTERACT,
        ATTACK,
        INTERACT_AT
    }

    private final Player player;
    private final NpcHandle npc;
    private final InteractionType interactionType;

    public IslandNpcInteractEvent(Player player, NpcHandle npc, InteractionType interactionType) {
        super(false);
        this.player = player;
        this.npc = npc;
        this.interactionType = interactionType;
    }

    public Player player() {
        return player;
    }

    public NpcHandle npc() {
        return npc;
    }

    public InteractionType interactionType() {
        return interactionType;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
