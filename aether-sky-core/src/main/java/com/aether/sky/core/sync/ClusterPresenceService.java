package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;
import org.bukkit.Bukkit;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks cluster-wide player online presence across multi-server shards via {@link ClusterSyncBus}.
 */
public final class ClusterPresenceService {

    private final ClusterSyncBus syncBus;
    private final Map<UUID, String> remoteOnlineNodes = new ConcurrentHashMap<>();

    public ClusterPresenceService(ClusterSyncBus syncBus) {
        this.syncBus = syncBus;
    }

    public void onLocalJoin(UUID playerId) {
        remoteOnlineNodes.remove(playerId);
        if (syncBus.isDistributed()) {
            syncBus.publishPlayerPresence(playerId, true);
        }
    }

    public void onLocalQuit(UUID playerId) {
        if (syncBus.isDistributed()) {
            syncBus.publishPlayerPresence(playerId, false);
        }
    }

    public void handleRemotePresence(UUID playerId, String sourceNode, String payload) {
        if ("JOIN".equalsIgnoreCase(payload)) {
            remoteOnlineNodes.put(playerId, sourceNode);
        } else {
            remoteOnlineNodes.remove(playerId, sourceNode);
        }
    }

    public boolean isOnlineClusterWide(UUID playerId) {
        if (Bukkit.getServer() != null && Bukkit.getPlayer(playerId) != null) {
            return true;
        }
        return remoteOnlineNodes.containsKey(playerId);
    }

    public int remoteOnlineCount() {
        return remoteOnlineNodes.size();
    }
}
