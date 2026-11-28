package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.jetbrains.annotations.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Distributed SQL-backed {@link ClusterSyncBus} using incremental changelog polling over {@code cluster_sync_log}.
 */
public final class SqlClusterSyncBus implements ClusterSyncBus {

    private final HikariStorageEngine storage;
    private final String nodeId;
    private final long retentionMillis;
    private final CopyOnWriteArrayList<Consumer<SyncMessage>> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong lastSeenSeqId = new AtomicLong(0L);
    private volatile boolean initializedCursor = false;

    public SqlClusterSyncBus(HikariStorageEngine storage, String nodeId, int retentionMinutes) {
        this.storage = storage;
        this.nodeId = nodeId != null && !nodeId.isBlank() ? nodeId : "node-1";
        this.retentionMillis = Math.max(1L, retentionMinutes) * 60_000L;
    }

    /**
     * Initializes the cursor to the current max seq_id so startup does not replay historical changes.
     */
    public void initializeCursorSync() {
        String p = storage.tablePrefix();
        try {
            long max = storage.queryAsync(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("SELECT COALESCE(MAX(seq_id), 0) FROM " + p + "cluster_sync_log");
                     ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }).join();
            lastSeenSeqId.set(max);
            initializedCursor = true;
        } catch (Throwable ignored) {
            initializedCursor = true;
        }
    }

    @Override
    public String nodeId() {
        return nodeId;
    }

    @Override
    public boolean isDistributed() {
        return true;
    }

    public long lastSeenSeqId() {
        return lastSeenSeqId.get();
    }

    public int subscriberCount() {
        return listeners.size();
    }

    @Override
    public CompletableFuture<Void> publish(SyncMessage message) {
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        String origin = message.sourceNode() != null && !message.sourceNode().isBlank() ? message.sourceNode() : nodeId;
        return storage.executeAsync(conn -> {
            for (int attempt = 0; attempt < 4; attempt++) {
                long nextSeq = 1L;
                try (PreparedStatement maxPs = conn.prepareStatement("SELECT COALESCE(MAX(seq_id), 0) + 1 FROM " + p + "cluster_sync_log");
                     ResultSet rs = maxPs.executeQuery()) {
                    if (rs.next()) {
                        nextSeq = Math.max(1L, rs.getLong(1));
                    }
                }
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO " + p + "cluster_sync_log "
                                + "(seq_id, action, island_id, template_id, target_player_id, source_node, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    ins.setLong(1, nextSeq);
                    ins.setString(2, message.action().name());
                    setUuid(ins, 3, message.islandId());
                    setUuid(ins, 4, message.templateId());
                    setUuid(ins, 5, message.targetPlayerId());
                    ins.setString(6, origin);
                    ins.setLong(7, now);
                    ins.executeUpdate();
                    return;
                } catch (SQLException collision) {
                    if (attempt == 3) {
                        throw collision;
                    }
                }
            }
        });
    }

    @Override
    public AutoCloseable subscribe(Consumer<SyncMessage> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Polls newly appended sync log entries from peer nodes and dispatches them to subscribers.
     *
     * @return number of dispatched peer messages
     */
    public CompletableFuture<Integer> pollOnce() {
        if (!initializedCursor) {
            initializeCursorSync();
        }
        String p = storage.tablePrefix();
        long cursor = lastSeenSeqId.get();
        return storage.queryAsync(conn -> {
            long maxSeen = cursor;
            List<SyncMessage> batch = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT seq_id, action, island_id, template_id, target_player_id, source_node "
                            + "FROM " + p + "cluster_sync_log WHERE seq_id > ? ORDER BY seq_id ASC")) {
                ps.setLong(1, cursor);
                ps.setMaxRows(256);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long seq = rs.getLong(1);
                        if (seq > maxSeen) {
                            maxSeen = seq;
                        }
                        String source = rs.getString(6);
                        if (nodeId.equals(source)) {
                            continue;
                        }
                        SyncAction action = SyncAction.valueOf(rs.getString(2));
                        UUID islandId = parseUuid(rs.getString(3));
                        UUID templateId = parseUuid(rs.getString(4));
                        UUID targetPlayerId = parseUuid(rs.getString(5));
                        batch.add(new SyncMessage(action, islandId, templateId, targetPlayerId, source));
                    }
                }
            }
            lastSeenSeqId.set(maxSeen);
            return batch;
        }).thenApply(batch -> {
            for (SyncMessage msg : batch) {
                for (Consumer<SyncMessage> listener : listeners) {
                    try {
                        listener.accept(msg);
                    } catch (Throwable ignored) {
                    }
                }
            }
            return batch.size();
        });
    }

    public CompletableFuture<Integer> pruneExpired() {
        long cutoff = System.currentTimeMillis() - retentionMillis;
        return pruneBeforeEpochMs(cutoff);
    }

    public CompletableFuture<Integer> pruneBeforeEpochMs(long cutoffEpochMs) {
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_sync_log WHERE created_at < ?")) {
                ps.setLong(1, cutoffEpochMs);
                return ps.executeUpdate();
            }
        });
    }

    private static void setUuid(PreparedStatement ps, int idx, @Nullable UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(idx, Types.VARCHAR);
        } else {
            ps.setString(idx, value.toString());
        }
    }

    private static @Nullable UUID parseUuid(@Nullable String raw) {
        return raw != null && !raw.isBlank() ? UUID.fromString(raw) : null;
    }
}
