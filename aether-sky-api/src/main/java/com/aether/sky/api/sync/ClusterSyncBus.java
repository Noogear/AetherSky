package com.aether.sky.api.sync;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Cluster-wide invalidation and synchronization SPI for multi-server deployments
 * (e.g., Velocity + multiple Paper/Folia shards synced by a Redis/NATS addon).
 * Single-server installations use the built-in no-op implementation.
 */
public interface ClusterSyncBus {

    enum SyncAction {
        ISLAND_UPDATED,
        ISLAND_DELETED,
        PERMISSION_CHANGED,
        TEMPLATE_UPDATED,
        PLAYER_EVACUATED
    }

    record SyncMessage(
            SyncAction action,
            @Nullable UUID islandId,
            @Nullable UUID templateId,
            @Nullable UUID targetPlayerId,
            String sourceNode
    ) {
    }

    String nodeId();

    boolean isDistributed();

    CompletableFuture<Void> publish(SyncMessage message);

    AutoCloseable subscribe(Consumer<SyncMessage> listener);

    default CompletableFuture<Void> publishIslandUpdate(UUID islandId) {
        return publish(new SyncMessage(SyncAction.ISLAND_UPDATED, islandId, null, null, nodeId()));
    }

    default CompletableFuture<Void> publishIslandDelete(UUID islandId) {
        return publish(new SyncMessage(SyncAction.ISLAND_DELETED, islandId, null, null, nodeId()));
    }

    default CompletableFuture<Void> publishPermissionChange(UUID islandId) {
        return publish(new SyncMessage(SyncAction.PERMISSION_CHANGED, islandId, null, null, nodeId()));
    }

    default CompletableFuture<Void> publishTemplateUpdate(UUID templateId) {
        return publish(new SyncMessage(SyncAction.TEMPLATE_UPDATED, null, templateId, null, nodeId()));
    }

    default CompletableFuture<Void> publishPlayerEvacuate(UUID islandId, UUID playerId) {
        return publish(new SyncMessage(SyncAction.PLAYER_EVACUATED, islandId, null, playerId, nodeId()));
    }
}
