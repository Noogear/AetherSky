package com.aether.sky.api.sync;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Cluster-wide invalidation, synchronization, and distributed lease-locking SPI for multi-server deployments
 * (e.g., Velocity + multiple Paper/Folia shards synced by SQL or a Redis/NATS addon).
 * Single-server installations use the built-in no-op implementation.
 */
public interface ClusterSyncBus {

    enum SyncAction {
        ISLAND_UPDATED,
        ISLAND_DELETED,
        PERMISSION_CHANGED,
        TEMPLATE_UPDATED,
        PLAYER_EVACUATED,
        COOLDOWN_UPDATED,
        INVITE_SENT,
        PLAYER_PRESENCE
    }

    record SyncMessage(
            SyncAction action,
            @Nullable UUID islandId,
            @Nullable UUID templateId,
            @Nullable UUID targetPlayerId,
            String sourceNode,
            @Nullable String payload
    ) {
    }

    record CustomSyncMessage(
            NamespacedKey channel,
            @Nullable UUID islandId,
            @Nullable UUID targetPlayerId,
            String sourceNode,
            @Nullable String payload
    ) {
        public CustomSyncMessage {
            Objects.requireNonNull(channel, "channel");
            sourceNode = sourceNode != null ? sourceNode : "unknown";
        }
    }

    String nodeId();

    boolean isDistributed();

    CompletableFuture<Void> publish(SyncMessage message);

    AutoCloseable subscribe(Consumer<SyncMessage> listener);

    /**
     * Publishes an open addon-defined cluster message under {@code channel} (e.g. {@code as_chat:team}
     * or {@code as_level:updated}).
     */
    default CompletableFuture<Void> publishCustom(
            NamespacedKey channel,
            @Nullable UUID islandId,
            @Nullable UUID targetPlayerId,
            @Nullable String payload
    ) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Subscribes to custom cluster messages matching {@code channel}, returning an {@link AutoCloseable}
     * handle for clean addon teardown.
     */
    default AutoCloseable subscribeCustom(NamespacedKey channel, Consumer<CustomSyncMessage> listener) {
        return () -> {
        };
    }

    /**
     * Attempts to acquire a short-lived distributed lease lock across cluster nodes.
     * Single-node implementations succeed immediately.
     */
    default CompletableFuture<Boolean> tryAcquireLock(String lockKey, Duration lease) {
        return CompletableFuture.completedFuture(true);
    }

    /**
     * Releases a previously acquired distributed lease lock owned by this node.
     */
    default CompletableFuture<Void> releaseLock(String lockKey) {
        return CompletableFuture.completedFuture(null);
    }

    default CompletableFuture<Void> publishIslandUpdate(UUID islandId) {
        return publish(new SyncMessage(SyncAction.ISLAND_UPDATED, islandId, null, null, nodeId(), null));
    }

    default CompletableFuture<Void> publishIslandDelete(UUID islandId) {
        return publish(new SyncMessage(SyncAction.ISLAND_DELETED, islandId, null, null, nodeId(), null));
    }

    default CompletableFuture<Void> publishPermissionChange(UUID islandId) {
        return publish(new SyncMessage(SyncAction.PERMISSION_CHANGED, islandId, null, null, nodeId(), null));
    }

    default CompletableFuture<Void> publishTemplateUpdate(UUID templateId) {
        return publish(new SyncMessage(SyncAction.TEMPLATE_UPDATED, null, templateId, null, nodeId(), null));
    }

    default CompletableFuture<Void> publishPlayerEvacuate(UUID islandId, UUID playerId) {
        return publish(new SyncMessage(SyncAction.PLAYER_EVACUATED, islandId, null, playerId, nodeId(), null));
    }

    default CompletableFuture<Void> publishInvite(UUID islandId, UUID targetPlayerId, String inviterName) {
        return publish(new SyncMessage(SyncAction.INVITE_SENT, islandId, null, targetPlayerId, nodeId(), inviterName));
    }

    default CompletableFuture<Void> publishPlayerPresence(UUID playerId, boolean online) {
        return publish(new SyncMessage(SyncAction.PLAYER_PRESENCE, null, null, playerId, nodeId(), online ? "JOIN" : "QUIT"));
    }
}
