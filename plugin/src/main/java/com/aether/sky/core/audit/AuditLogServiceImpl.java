package com.aether.sky.core.audit;

import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SQL-backed persistent island audit log service.
 */
public final class AuditLogServiceImpl implements AuditLogService {

    private final HikariStorageEngine storage;
    private final AtomicLong idSequence = new AtomicLong(0L);

    public AuditLogServiceImpl(HikariStorageEngine storage) {
        this.storage = storage;
    }

    public void initializeSequenceSync() {
        String p = storage.tablePrefix();
        try {
            long max = storage.queryAsync(conn -> {
                try (PreparedStatement ps = conn.prepareStatement("SELECT COALESCE(MAX(id), 0) FROM " + p + "island_audit_log");
                     ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }).join();
            idSequence.set(max);
        } catch (Throwable ignored) {
        }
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
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        String safeDetail = detail != null ? detail : "";
        return storage.executeAsync(conn -> {
            for (int attempt = 0; attempt < 4; attempt++) {
                long nextId = idSequence.incrementAndGet();
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO " + p + "island_audit_log "
                                + "(id, island_id, action, actor_uuid, target_uuid, detail, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setLong(1, nextId);
                    ps.setString(2, islandId.toString());
                    ps.setString(3, actionStr);
                    if (actorId == null) {
                        ps.setNull(4, Types.VARCHAR);
                    } else {
                        ps.setString(4, actorId.toString());
                    }
                    if (targetId == null) {
                        ps.setNull(5, Types.VARCHAR);
                    } else {
                        ps.setString(5, targetId.toString());
                    }
                    ps.setString(6, safeDetail);
                    ps.setLong(7, now);
                    ps.executeUpdate();
                    return;
                } catch (Exception collision) {
                    if (attempt == 3) {
                        throw collision;
                    }
                    // Resync sequence on multi-node PK collision
                    try (PreparedStatement maxPs = conn.prepareStatement(
                            "SELECT COALESCE(MAX(id), 0) FROM " + p + "island_audit_log");
                         ResultSet rs = maxPs.executeQuery()) {
                        if (rs.next()) {
                            long dbMax = rs.getLong(1);
                            idSequence.accumulateAndGet(dbMax, Math::max);
                        }
                    }
                }
            }
        });
    }

    @Override
    public CompletableFuture<List<AuditEntry>> listRecent(UUID islandId, int limit) {
        int clamped = Math.max(1, Math.min(limit, 200));
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            List<AuditEntry> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, island_id, action, actor_uuid, target_uuid, detail, created_at FROM "
                            + p + "island_audit_log WHERE island_id = ? ORDER BY created_at DESC, id DESC LIMIT ?")) {
                ps.setString(1, islandId.toString());
                ps.setInt(2, clamped);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String rawAction = rs.getString(3);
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
                        String actorStr = rs.getString(4);
                        String targetStr = rs.getString(5);
                        out.add(new AuditEntry(
                                rs.getLong(1),
                                UUID.fromString(rs.getString(2)),
                                act,
                                actionKey,
                                actorStr != null ? UUID.fromString(actorStr) : null,
                                targetStr != null ? UUID.fromString(targetStr) : null,
                                rs.getString(6),
                                rs.getLong(7)
                        ));
                    }
                }
            }
            return out;
        });
    }

    @Override
    public CompletableFuture<Integer> purgeOlderThan(long cutoffMillis) {
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "island_audit_log WHERE created_at < ?")) {
                ps.setLong(1, cutoffMillis);
                return ps.executeUpdate();
            }
        });
    }
}
