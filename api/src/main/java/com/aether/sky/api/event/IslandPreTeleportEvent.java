package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cancellable pre-teleport event fired before a player is teleported into an island destination.
 */
public final class IslandPreTeleportEvent extends IslandEvent implements CancellableOperationEvent {

    public enum Reason {
        HOME,
        WARP,
        VISIT,
        SPAWN,
        VOID_RESCUE,
        CUSTOM
    }

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private final Player player;
    private Location destination;
    private final Reason reason;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private boolean cancelled;
    private @Nullable String deniedBySource;
    private @Nullable ErrorCode errorCode;
    private Map<String, String> errorParams = Map.of();
    private @Nullable Component cancelReason;

    public IslandPreTeleportEvent(
            UUID operationId,
            @Nullable Island island,
            Player player,
            Location destination,
            Reason reason,
            boolean async
    ) {
        super(island, async);
        this.operationId = Objects.requireNonNull(operationId, "operationId");
        this.player = Objects.requireNonNull(player, "player");
        this.destination = Objects.requireNonNull(destination, "destination");
        this.reason = reason != null ? reason : Reason.CUSTOM;
    }

    @Override
    public UUID operationId() {
        return operationId;
    }

    public Player player() {
        return player;
    }

    public Location destination() {
        return destination;
    }

    public void setDestination(Location destination) {
        this.destination = Objects.requireNonNull(destination, "destination");
    }

    public Reason reason() {
        return reason;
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
    public void cancel(@Nullable String sourceAddonId, ErrorCode errorCode, Map<String, String> params, @Nullable Component reason) {
        this.cancelled = true;
        this.deniedBySource = sourceAddonId;
        this.errorCode = errorCode;
        this.errorParams = params != null ? Collections.unmodifiableMap(new LinkedHashMap<>(params)) : Map.of();
        this.cancelReason = reason;
    }

    @Override
    public @Nullable String deniedBySource() {
        return deniedBySource;
    }

    @Override
    public @Nullable ErrorCode errorCode() {
        return errorCode;
    }

    @Override
    public Map<String, String> errorParams() {
        return errorParams;
    }

    @Override
    public @Nullable Component cancelReason() {
        return cancelReason;
    }

    @Override
    public Map<String, Object> attributes() {
        return Collections.unmodifiableMap(attributes);
    }

    @Override
    public void putAttribute(String key, Object value) {
        if (key != null && value != null) {
            attributes.put(key, value);
        }
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
