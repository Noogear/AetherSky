package com.aether.sky.core.sync;

import com.aether.database.TableRepo;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.core.storage.ClusterLockRowTable;
import com.aether.sky.core.storage.ClusterSyncRowTable;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.storage.SkyTables.ClusterLockRow;
import com.aether.sky.core.storage.SkyTables.ClusterSyncRow;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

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
 * Distributed SQL-backed {@link ClusterSyncBus} using native monotonic auto-increment sequences
 * and zero-exception atomic lease acquisition over {@code cluster_locks}.
 */
public final class SqlClusterSyncBus implements ClusterSyncBus {

    static final String CUSTOM_PREFIX = "custom:";

    private final HikariStorageEngine storage;
    private final TableRepo<ClusterSyncRow, Long> syncRepo;
    private final String nodeId;
    private final long retentionMillis;
    private final CopyOnWriteArrayList<Consumer<SyncMessage>> listeners = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<NamespacedKey, CopyOnWriteArrayList<Consumer<CustomSyncMessage>>> customListeners = new ConcurrentHashMap<>();
    private final AtomicLong lastSeenSeqId = new AtomicLong(0L);
    private volatile boolean initializedCursor = false;

    public SqlClusterSyncBus(HikariStorageEngine storage, String nodeId, int retentionMinutes) {
        this.storage = storage;
        this.syncRepo = storage.repo(ClusterSyncRowTable.INSTANCE);
        this.nodeId = nodeId != null && !nodeId.isBlank() ? nodeId : "node-1";
        this.retentionMillis = Math.max(1L, retentionMinutes) * 60_000L;
    }

    /**
     * Initializes the cursor to the current max seq_id so startup does not replay historical changes.
     */
    public void initializeCursorSync() {
        try {
            long max = storage.read(s -> s.sql("SELECT COALESCE(MAX(seq_id), 0) FROM {{cluster_sync_log}}").scalarLong(0L));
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

    /**
     * Zero-exception atomic lease acquisition: 1 RTT {@code insertIgnore} fast path when uncontested,
     * falling back to conditional expired-lease takeover in the same transaction.
     */
    @Override
    public CompletableFuture<Boolean> tryAcquireLock(String lockKey, Duration lease) {
        long now = System.currentTimeMillis();
        long leaseMs = Math.max(1000L, lease != null ? lease.toMillis() : 10_000L);
        long expiresAt = now + leaseMs;
        return storage.transactionAsync(tx -> {
            if (tx.repo(ClusterLockRowTable.INSTANCE).insertIgnore(new ClusterLockRow(lockKey, nodeId, expiresAt)) == 1) {
                return true;
            }
            return tx.update(ClusterLockRowTable.INSTANCE)
                    .set(ClusterLockRowTable.OWNER_NODE, nodeId)
                    .set(ClusterLockRowTable.EXPIRES_AT, expiresAt)
                    .where(ClusterLockRowTable.LOCK_KEY.eq(lockKey)
                            .and(ClusterLockRowTable.EXPIRES_AT.lte(now)))
                    .execute() == 1;
        });
    }

    @Override
    public CompletableFuture<Void> releaseLock(String lockKey) {
        return storage.writeVoidAsync(tx -> tx.delete(ClusterLockRowTable.INSTANCE)
                .where(ClusterLockRowTable.LOCK_KEY.eq(lockKey)
                        .and(ClusterLockRowTable.OWNER_NODE.eq(nodeId)))
                .execute());
    }

    @Override
    public CompletableFuture<Void> publish(SyncMessage message) {
        String origin = message.sourceNode() != null && !message.sourceNode().isBlank() ? message.sourceNode() : nodeId;
        ClusterSyncRow row = new ClusterSyncRow(
                0L, message.action().name(), message.islandId(), message.templateId(),
                message.targetPlayerId(), origin, System.currentTimeMillis(), message.payload()
        );
        return syncRepo.insertReturningIdAsync(row).thenApply(ignored -> null);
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
        ClusterSyncRow row = new ClusterSyncRow(
                0L, CUSTOM_PREFIX + channel.asString(), islandId, null,
                targetPlayerId, nodeId, System.currentTimeMillis(), payload
        );
        return syncRepo.insertReturningIdAsync(row).thenApply(ignored -> null);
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
     * Polls new rows beyond {@link #lastSeenSeqId} on the read pool, delivers peer messages to listeners,
     * and asynchronously prunes expired rows on the write lane.
     */
    public CompletableFuture<Integer> pollOnce() {
        if (!initializedCursor) {
            initializeCursorSync();
        }
        long cursor = lastSeenSeqId.get();
        long cutoff = System.currentTimeMillis() - retentionMillis;

        return storage.readAsync(session -> session.select(ClusterSyncRowTable.INSTANCE)
                .where(ClusterSyncRowTable.SEQ_ID.gt(cursor))
                .orderBy(ClusterSyncRowTable.SEQ_ID, false)
                .list()
        ).thenApply(rows -> {
            List<SyncMessage> delivered = new ArrayList<>();
            List<CustomSyncMessage> deliveredCustom = new ArrayList<>();
            long newMax = cursor;
            for (ClusterSyncRow row : rows) {
                if (row.seqId() > newMax) {
                    newMax = row.seqId();
                }
                if (nodeId.equals(row.sourceNode())) {
                    continue;
                }
                String rawAction = row.channel();
                if (rawAction != null && rawAction.startsWith(CUSTOM_PREFIX)) {
                    NamespacedKey ch = NamespacedKey.fromString(rawAction.substring(CUSTOM_PREFIX.length()));
                    if (ch != null) {
                        deliveredCustom.add(new CustomSyncMessage(
                                ch, row.islandId(), row.targetPlayerId(), row.sourceNode(), row.payload()));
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
                        action, row.islandId(), row.templateId(), row.targetPlayerId(), row.sourceNode(), row.payload()));
            }
            if (newMax > cursor) {
                lastSeenSeqId.accumulateAndGet(newMax, Math::max);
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
            // Background pruning on write lane (never on read connection)
            storage.writeVoidAsync(tx -> tx.delete(ClusterSyncRowTable.INSTANCE)
                    .where(ClusterSyncRowTable.CREATED_AT.lt(cutoff)).execute());
            return delivered.size() + deliveredCustom.size();
        });
    }

    public CompletableFuture<Integer> pruneExpired() {
        return pruneBeforeEpochMs(System.currentTimeMillis() - retentionMillis);
    }

    public CompletableFuture<Integer> pruneBeforeEpochMs(long cutoffEpochMs) {
        long now = System.currentTimeMillis();
        return storage.writeAsync(tx -> {
            int deleted = tx.delete(ClusterSyncRowTable.INSTANCE)
                    .where(ClusterSyncRowTable.CREATED_AT.lt(cutoffEpochMs))
                    .execute();
            try {
                tx.delete(ClusterLockRowTable.INSTANCE)
                        .where(ClusterLockRowTable.EXPIRES_AT.lte(now))
                        .execute();
            } catch (Throwable ignored) {
            }
            return deleted;
        });
    }
}
