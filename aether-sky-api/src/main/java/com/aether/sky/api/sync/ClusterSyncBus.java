package com.aether.sky.api.sync;

import org.jetbrains.annotations.Nullable;

import java.time.Duration;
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
        TEAM_CHAT,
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

    String nodeId();

    boolean isDistributed();

    CompletableFuture<Void> publish(SyncMessage message);

    AutoCloseable subscribe(Consumer<SyncMessage> listener);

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

    default CompletableFuture<Void> publishTeamChat(UUID islandId, UUID senderId, String formattedPayload) {
        return publish(new SyncMessage(SyncAction.TEAM_CHAT, islandId, null, senderId, nodeId(), formattedPayload));
    }

    default CompletableFuture<Void> publishInvite(UUID islandId, UUID targetPlayerId, String inviterName) {
        return publish(new SyncMessage(SyncAction.INVITE_SENT, islandId, null, targetPlayerId, nodeId(), inviterName));
    }

    default CompletableFuture<Void> publishPlayerPresence(UUID playerId, boolean online) {
        return publish(new SyncMessage(SyncAction.PLAYER_PRESENCE, null, null, playerId, nodeId(), online ? "JOIN" : "QUIT"));
    }
}
