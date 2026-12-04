package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class IslandPreBiomeChangeEvent extends IslandEvent implements CancellableOperationEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private Biome biome;
    private final World.Environment environment;
    private final @Nullable UUID actorId;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private boolean cancelled;
    private @Nullable String deniedBySource;
    private @Nullable ErrorCode errorCode;
    private Map<String, String> errorParams = Map.of();
    private @Nullable Component cancelReason;

    public IslandPreBiomeChangeEvent(
            UUID operationId,
            Island island,
            Biome biome,
            World.Environment environment,
            @Nullable UUID actorId,
            boolean async
    ) {
        super(island, async);
        this.operationId = Objects.requireNonNull(operationId, "operationId");
        this.biome = Objects.requireNonNull(biome, "biome");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.actorId = actorId;
    }

    @Override public UUID operationId() { return operationId; }
    public Biome biome() { return biome; }
    public void setBiome(Biome biome) { this.biome = Objects.requireNonNull(biome, "biome"); }
    public World.Environment environment() { return environment; }
    public @Nullable UUID actorId() { return actorId; }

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
