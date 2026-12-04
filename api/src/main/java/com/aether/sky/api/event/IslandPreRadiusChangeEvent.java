package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class IslandPreRadiusChangeEvent extends IslandEvent implements CancellableOperationEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private final int oldRadius;
    private int newRadius;
    private final @Nullable UUID actorId;
    private final boolean adminBypass;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private boolean cancelled;
    private @Nullable String deniedBySource;
    private @Nullable ErrorCode errorCode;
    private Map<String, String> errorParams = Map.of();
    private @Nullable Component cancelReason;

    public IslandPreRadiusChangeEvent(
            UUID operationId,
            Island island,
            int oldRadius,
            int newRadius,
            @Nullable UUID actorId,
            boolean async
    ) {
        this(operationId, island, oldRadius, newRadius, actorId, false, async);
    }

    public IslandPreRadiusChangeEvent(
            UUID operationId,
            Island island,
            int oldRadius,
            int newRadius,
            @Nullable UUID actorId,
            boolean adminBypass,
            boolean async
    ) {
        super(island, async);
        this.operationId = Objects.requireNonNull(operationId, "operationId");
        this.oldRadius = oldRadius;
        this.newRadius = newRadius;
        this.actorId = actorId;
        this.adminBypass = adminBypass;
    }

    @Override public UUID operationId() { return operationId; }
    public int oldRadius() { return oldRadius; }
    public int newRadius() { return newRadius; }
    public void setNewRadius(int newRadius) { this.newRadius = newRadius; }
    public @Nullable UUID actorId() { return actorId; }
    public boolean adminBypass() { return adminBypass; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }

    @Override
    public void cancel(@Nullable String sourceAddonId, ErrorCode errorCode, Map<String, String> params, @Nullable Component reason) {
        this.cancelled = true;
        this.deniedBySource = sourceAddonId;
        this.errorCode = errorCode;
        this.errorParams = params == null || params.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
        this.cancelReason = reason;
    }

    @Override public @Nullable String deniedBySource() { return deniedBySource; }
    @Override public @Nullable ErrorCode errorCode() { return errorCode; }
    @Override public Map<String, String> errorParams() { return errorParams; }
    @Override public @Nullable Component cancelReason() { return cancelReason; }
    @Override public Map<String, Object> attributes() { return Collections.unmodifiableMap(attributes); }
    @Override public void putAttribute(String key, Object value) { attributes.put(key, value); }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
