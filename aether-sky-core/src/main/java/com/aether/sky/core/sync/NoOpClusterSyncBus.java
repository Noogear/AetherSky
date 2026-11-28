package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Default single-node {@link ClusterSyncBus} implementation.
 */
public final class NoOpClusterSyncBus implements ClusterSyncBus {

    private final String nodeId;

    public NoOpClusterSyncBus(String nodeId) {
        this.nodeId = nodeId;
    }

    @Override
    public String nodeId() {
        return nodeId;
    }

    @Override
    public boolean isDistributed() {
        return false;
    }

    @Override
    public CompletableFuture<Void> publish(SyncMessage message) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public AutoCloseable subscribe(Consumer<SyncMessage> listener) {
        return () -> {
        };
    }
}
