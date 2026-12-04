package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class IslandPostResetEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private final @Nullable UUID actorId;
    private final Map<String, Object> attributes;

    public IslandPostResetEvent(Island island, boolean async) {
        this(UUID.randomUUID(), island, null, Map.of(), async);
    }

    public IslandPostResetEvent(
            UUID operationId,
            Island island,
            @Nullable UUID actorId,
            @Nullable Map<String, Object> attributes,
            boolean async
    ) {
        super(island, async);
        this.operationId = operationId != null ? operationId : UUID.randomUUID();
        this.actorId = actorId;
        this.attributes = attributes == null || attributes.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public UUID operationId() { return operationId; }
    public @Nullable UUID actorId() { return actorId; }
    public Map<String, Object> attributes() { return attributes; }

    public <T> Optional<T> attribute(String key, Class<T> type) {
        Object raw = attributes.get(key);
        return type.isInstance(raw) ? Optional.of(type.cast(raw)) : Optional.empty();
    }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
