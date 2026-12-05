package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Fired whenever an island domain operation fails asynchronously AFTER its {@code Pre*} event succeeded,
 * allowing addons (such as economy or blueprint usage trackers) to roll back charges or reservations
 * using the {@link #operationId()} and {@link #attributes()} carried over from the {@code Pre*} event.
 */
public final class IslandOperationFailedEvent extends AetherSkyEvent {

    public enum OperationType {
        CREATE,
        RESET,
        DELETE,
        SET_RADIUS,
        SET_HOME,
        VOID_RESCUE
    }

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private final OperationType operationType;
    private final @Nullable Island island;
    private final @Nullable UUID actorId;
    private final ErrorCode errorCode;
    private final @Nullable Throwable cause;
    private final Map<String, Object> attributes;

    public IslandOperationFailedEvent(
            UUID operationId,
            OperationType operationType,
            @Nullable Island island,
            @Nullable UUID actorId,
            ErrorCode errorCode,
            @Nullable Throwable cause,
            Map<String, Object> attributes,
            boolean async
    ) {
        super(async);
        this.operationId = Objects.requireNonNull(operationId, "operationId");
        this.operationType = Objects.requireNonNull(operationType, "operationType");
        this.island = island;
        this.actorId = actorId;
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.cause = cause;
        this.attributes = attributes == null || attributes.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public UUID operationId() { return operationId; }
    public OperationType operationType() { return operationType; }
    public @Nullable Island island() { return island; }
    public @Nullable UUID actorId() { return actorId; }
    public ErrorCode errorCode() { return errorCode; }
    public @Nullable Throwable cause() { return cause; }
    public Map<String, Object> attributes() { return attributes; }

    public <T> Optional<T> attribute(String key, Class<T> type) {
        Object raw = attributes.get(key);
        return type.isInstance(raw) ? Optional.of(type.cast(raw)) : Optional.empty();
    }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
