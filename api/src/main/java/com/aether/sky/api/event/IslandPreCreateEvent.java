package com.aether.sky.api.event;

import com.aether.extension.ErrorCode;
import com.aether.sky.api.addon.GameModeAddon;
import net.kyori.adventure.text.Component;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class IslandPreCreateEvent extends AetherSkyEvent implements CancellableOperationEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID operationId;
    private final UUID ownerId;
    private final GameModeAddon gameMode;
    private final boolean adminBypass;
    private @Nullable String schematicName;
    private @Nullable Path schematicPath;
    private @Nullable String bundleId;
    private @Nullable Integer centerYOverride;
    private @Nullable Integer initialSizeChunksOverride;
    private @Nullable Integer maxSizeChunksOverride;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    private boolean cancelled;
    private @Nullable String deniedBySource;
    private @Nullable ErrorCode errorCode;
    private Map<String, String> errorParams = Map.of();
    private @Nullable Component cancelReason;

    public IslandPreCreateEvent(
            UUID operationId,
            UUID ownerId,
            GameModeAddon gameMode,
            @Nullable String schematicName,
            @Nullable Path schematicPath,
            boolean adminBypass,
            Map<String, Object> initialAttributes,
            boolean async
    ) {
        super(async);
        this.operationId = Objects.requireNonNull(operationId, "operationId");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.gameMode = Objects.requireNonNull(gameMode, "gameMode");
        this.schematicName = schematicName;
        this.schematicPath = schematicPath;
        this.adminBypass = adminBypass;
        if (initialAttributes != null && !initialAttributes.isEmpty()) {
            this.attributes.putAll(initialAttributes);
        }
    }

    @Override public UUID operationId() { return operationId; }
    public UUID ownerId() { return ownerId; }
    public GameModeAddon gameMode() { return gameMode; }
    public boolean adminBypass() { return adminBypass; }

    public @Nullable String schematicName() { return schematicName; }
    public void setSchematicName(@Nullable String schematicName) { this.schematicName = schematicName; }

    public @Nullable Path schematicPath() { return schematicPath; }
    public void setSchematicPath(@Nullable Path schematicPath) { this.schematicPath = schematicPath; }

    public @Nullable String bundleId() { return bundleId; }
    public void setBundleId(@Nullable String bundleId) { this.bundleId = bundleId; }

    public @Nullable Integer centerYOverride() { return centerYOverride; }
    public void setCenterYOverride(@Nullable Integer centerYOverride) { this.centerYOverride = centerYOverride; }

    public @Nullable Integer initialSizeChunksOverride() { return initialSizeChunksOverride; }
    public void setInitialSizeChunksOverride(@Nullable Integer initialSizeChunksOverride) { this.initialSizeChunksOverride = initialSizeChunksOverride; }

    public @Nullable Integer maxSizeChunksOverride() { return maxSizeChunksOverride; }
    public void setMaxSizeChunksOverride(@Nullable Integer maxSizeChunksOverride) { this.maxSizeChunksOverride = maxSizeChunksOverride; }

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
