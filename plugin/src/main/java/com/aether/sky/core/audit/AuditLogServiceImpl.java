package com.aether.sky.core.audit;

import com.aether.database.AppendBatcher;
import com.aether.database.TableRepo;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.core.storage.AuditLogRowTable;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.storage.SkyTables.AuditLogRow;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * High-throughput SQL-backed persistent island audit log service using DB-native monotonic auto-increment
 * and {@link AppendBatcher} coalescing transactions.
 */
public final class AuditLogServiceImpl implements AuditLogService, AutoCloseable {

    private final HikariStorageEngine storage;
    private final TableRepo<AuditLogRow, Long> repo;
    private final AppendBatcher<AuditLogRow> batcher;

    public AuditLogServiceImpl(HikariStorageEngine storage) {
        this.storage = storage;
        this.repo = storage.repo(AuditLogRowTable.INSTANCE);
        this.batcher = new AppendBatcher<>(128, Duration.ofMillis(100), rows -> repo.insertBatchAsync(rows, 128));
    }

    /** Native auto-increment IDs require no startup MAX(id) scan. */
    public void initializeSequenceSync() {
    }

    public CompletableFuture<Void> flushAll() {
        return batcher.flushAll();
    }

    @Override
    public CompletableFuture<Void> record(
            UUID islandId,
            AuditAction action,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail
    ) {
        return insertAction(islandId, action.name(), actorId, targetId, detail);
    }

    @Override
    public CompletableFuture<Void> recordCustom(
            UUID islandId,
            NamespacedKey actionKey,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail
    ) {
        String serialized = actionKey != null ? actionKey.asString() : AuditAction.CUSTOM.toNamespacedKey().asString();
        return insertAction(islandId, serialized, actorId, targetId, detail);
    }

    private CompletableFuture<Void> insertAction(
            UUID islandId,
            String actionStr,
            @Nullable UUID actorId,
            @Nullable UUID targetId,
            String detail
    ) {
        AuditLogRow row = new AuditLogRow(
                0L, islandId, actionStr, actorId, targetId, detail != null ? detail : "", System.currentTimeMillis()
        );
        return batcher.append(row);
    }

    @Override
    public CompletableFuture<List<AuditEntry>> listRecent(UUID islandId, int limit) {
        int clamped = Math.max(1, Math.min(limit, 200));
        return batcher.flushAll().thenCompose(ignored -> storage.readAsync(session -> {
            List<AuditLogRow> rows = session.select(AuditLogRowTable.INSTANCE)
                    .where(AuditLogRowTable.ISLAND_ID.eq(islandId))
                    .orderBy(AuditLogRowTable.CREATED_AT, true)
                    .orderBy(AuditLogRowTable.ID, true)
                    .limit(clamped)
                    .list();
            List<AuditEntry> out = new ArrayList<>(rows.size());
            for (AuditLogRow row : rows) {
                String rawAction = row.action();
                AuditAction act = AuditAction.tryParse(rawAction);
                NamespacedKey actionKey;
                if (act != null && !rawAction.contains(":")) {
                    actionKey = act.toNamespacedKey();
                } else {
                    NamespacedKey parsed = rawAction != null ? NamespacedKey.fromString(rawAction) : null;
                    if (parsed == null) {
                        continue;
                    }
                    actionKey = parsed;
                    if (act == null) {
                        act = AuditAction.CUSTOM;
                    }
                }
                out.add(new AuditEntry(
                        row.id(), row.islandId(), act, actionKey,
                        row.actorUuid(), row.targetUuid(), row.detail(), row.createdAt()
                ));
            }
            return out;
        }));
    }

    @Override
    public CompletableFuture<Integer> purgeOlderThan(long cutoffMillis) {
        return batcher.flushAll().thenCompose(ignored -> storage.writeAsync(tx -> tx.delete(AuditLogRowTable.INSTANCE)
                .where(AuditLogRowTable.CREATED_AT.lt(cutoffMillis))
                .execute()));
    }

    @Override
    public void close() {
        batcher.close();
    }
}
