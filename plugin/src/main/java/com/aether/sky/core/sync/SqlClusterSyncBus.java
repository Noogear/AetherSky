package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Distributed SQL-backed {@link ClusterSyncBus} using incremental changelog polling over
 * {@code cluster_sync_log} and lease-based distributed locks over {@code cluster_locks}.
 */
public final class SqlClusterSyncBus implements ClusterSyncBus {

    static final String CUSTOM_PREFIX = "custom:";

    private final HikariStorageEngine storage;
    private final String nodeId;
    private final long retentionMillis;
    private final CopyOnWriteArrayList<Consumer<SyncMessage>> listeners = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<NamespacedKey, CopyOnWriteArrayList<Consumer<CustomSyncMessage>>> customListeners = new ConcurrentHashMap<>();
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
    public CompletableFuture<Boolean> tryAcquireLock(String lockKey, Duration lease) {
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        long leaseMs = Math.max(1000L, lease != null ? lease.toMillis() : 10_000L);
        long expiresAt = now + leaseMs;
        return storage.queryAsync(conn -> {
            try (PreparedStatement clean = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_locks WHERE lock_key = ? AND expires_at <= ?")) {
                clean.setString(1, lockKey);
                clean.setLong(2, now);
                clean.executeUpdate();
            }
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT INTO " + p + "cluster_locks (lock_key, owner_node, expires_at) VALUES (?, ?, ?)")) {
                ins.setString(1, lockKey);
                ins.setString(2, nodeId);
                ins.setLong(3, expiresAt);
                ins.executeUpdate();
                return true;
            } catch (SQLException alreadyHeld) {
                return false;
            }
        });
    }

    @Override
    public CompletableFuture<Void> releaseLock(String lockKey) {
        String p = storage.tablePrefix();
        return storage.executeAsync(conn -> {
            try (PreparedStatement del = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_locks WHERE lock_key = ? AND owner_node = ?")) {
                del.setString(1, lockKey);
                del.setString(2, nodeId);
                del.executeUpdate();
            }
        });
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
                                + "(seq_id, channel, island_id, template_id, target_player_id, source_node, created_at, payload) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ins.setLong(1, nextSeq);
                    ins.setString(2, message.action().name());
                    setUuid(ins, 3, message.islandId());
                    setUuid(ins, 4, message.templateId());
                    setUuid(ins, 5, message.targetPlayerId());
                    ins.setString(6, origin);
                    ins.setLong(7, now);
                    if (message.payload() == null) {
                        ins.setNull(8, Types.VARCHAR);
                    } else {
                        ins.setString(8, message.payload());
                    }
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

    @Override
    public CompletableFuture<Void> publishCustom(
            NamespacedKey channel,
            @Nullable UUID islandId,
            @Nullable UUID targetPlayerId,
            @Nullable String payload
    ) {
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        String actionCol = CUSTOM_PREFIX + channel.asString();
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
                                + "(seq_id, channel, island_id, template_id, target_player_id, source_node, created_at, payload) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ins.setLong(1, nextSeq);
                    ins.setString(2, actionCol);
                    setUuid(ins, 3, islandId);
                    ins.setNull(4, Types.VARCHAR);
                    setUuid(ins, 5, targetPlayerId);
                    ins.setString(6, nodeId);
                    ins.setLong(7, now);
                    if (payload == null) {
                        ins.setNull(8, Types.VARCHAR);
                    } else {
                        ins.setString(8, payload);
                    }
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
    public AutoCloseable subscribeCustom(NamespacedKey channel, Consumer<CustomSyncMessage> listener) {
        customListeners.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>()).add(listener);
        return () -> {
            CopyOnWriteArrayList<Consumer<CustomSyncMessage>> list = customListeners.get(channel);
            if (list != null) {
                list.remove(listener);
            }
        };
    }

    /**
     * Polls new rows beyond {@link #lastSeenSeqId}, delivers peer messages to listeners, and prunes expired rows.
     */
    public CompletableFuture<Integer> pollOnce() {
        if (!initializedCursor) {
            initializeCursorSync();
        }
        String p = storage.tablePrefix();
        long cursor = lastSeenSeqId.get();
        long cutoff = System.currentTimeMillis() - retentionMillis;

        return storage.queryAsync(conn -> {
            List<SyncMessage> delivered = new ArrayList<>();
            List<CustomSyncMessage> deliveredCustom = new ArrayList<>();
            long newMax = cursor;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT seq_id, channel, island_id, template_id, target_player_id, source_node, payload FROM "
                            + p + "cluster_sync_log WHERE seq_id > ? ORDER BY seq_id ASC")) {
                ps.setLong(1, cursor);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long seq = rs.getLong(1);
                        if (seq > newMax) {
                            newMax = seq;
                        }
                        String source = rs.getString(6);
                        if (nodeId.equals(source)) {
                            continue;
                        }
                        String rawAction = rs.getString(2);
                        if (rawAction != null && rawAction.startsWith(CUSTOM_PREFIX)) {
                            NamespacedKey ch = NamespacedKey.fromString(rawAction.substring(CUSTOM_PREFIX.length()));
                            if (ch != null) {
                                deliveredCustom.add(new CustomSyncMessage(
                                        ch,
                                        readUuid(rs.getString(3)),
                                        readUuid(rs.getString(5)),
                                        source,
                                        rs.getString(7)
                                ));
                            }
                            continue;
                        }
                        SyncAction action;
                        try {
                            action = SyncAction.valueOf(rawAction);
                        } catch (IllegalArgumentException ignored) {
                            continue;
                        }
                        delivered.add(new SyncMessage(
                                action,
                                readUuid(rs.getString(3)),
                                readUuid(rs.getString(4)),
                                readUuid(rs.getString(5)),
                                source,
                                rs.getString(7)
                        ));
                    }
                }
            }
            if (newMax > cursor) {
                lastSeenSeqId.accumulateAndGet(newMax, Math::max);
            }
            try (PreparedStatement prune = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_sync_log WHERE created_at < ?")) {
                prune.setLong(1, cutoff);
                prune.executeUpdate();
            } catch (SQLException ignored) {
            }
            for (SyncMessage msg : delivered) {
                for (Consumer<SyncMessage> listener : listeners) {
                    try {
                        listener.accept(msg);
                    } catch (Throwable ignored) {
                    }
                }
            }
            for (CustomSyncMessage customMsg : deliveredCustom) {
                CopyOnWriteArrayList<Consumer<CustomSyncMessage>> subs = customListeners.get(customMsg.channel());
                if (subs != null) {
                    for (Consumer<CustomSyncMessage> sub : subs) {
                        try {
                            sub.accept(customMsg);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            return delivered.size() + deliveredCustom.size();
        });
    }

    
    public CompletableFuture<Integer> pruneExpired() {
        return pruneBeforeEpochMs(System.currentTimeMillis() - retentionMillis);
    }

    public CompletableFuture<Integer> pruneBeforeEpochMs(long cutoffEpochMs) {
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        return storage.queryAsync(conn -> {
            int deleted = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_sync_log WHERE created_at < ?")) {
                ps.setLong(1, cutoffEpochMs);
                deleted = ps.executeUpdate();
            }
            try (PreparedStatement lockPs = conn.prepareStatement(
                    "DELETE FROM " + p + "cluster_locks WHERE expires_at <= ?")) {
                lockPs.setLong(1, now);
                lockPs.executeUpdate();
            } catch (SQLException ignored) {
            }
            return deleted;
        });
    }

    private static void setUuid(PreparedStatement ps, int index, @Nullable UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value.toString());
        }
    }

    private static @Nullable UUID readUuid(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
