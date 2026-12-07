package com.aether.sky.addon.warps;

import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
import com.aether.database.WriteBehindBatcher;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.island.IslandPoint;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

final class WarpRepository {
    private static final String META = "warp_name,norm_name,category,description,icon_spec,world_name,x,y,z,yaw,pitch,"
            + "is_public,is_locked,password_hash,whitelist_enabled,visit_cost_scaled,sponsored_until,updated_at";

    private final DatabaseService db;
    private final String warps;
    private final String favorites;
    private final String whitelist;
    private final Map<UUID, WarpRecord> byId = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, UUID>> byIsland = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> publicNames = new ConcurrentHashMap<>();
    private final Set<UUID> sponsored = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<UUID>> favoritesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> playersByFavorite = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> whitelistByWarp = new ConcurrentHashMap<>();
    private final Map<UUID, Long> pendingVisits = new HashMap<>();
    private final WriteBehindBatcher<UUID, Long> visits = new WriteBehindBatcher<>();
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
    private boolean closing;

    WarpRepository(DatabaseService db) {
        this.db = db;
        String prefix = db.tablePrefix();
        this.warps = prefix + "island_warps";
        this.favorites = prefix + "island_warp_favorites";
        this.whitelist = prefix + "island_warp_whitelist";
    }

    void initialize() throws SQLException {
        db.migrate("as_warps", List.of(new DatabaseService.SchemaMigrationStep() {
            @Override public int version() { return 2; }

            @Override
            public void apply(Connection c, DatabaseService.SqlDialectKind dialect, String prefix) throws SQLException {
                try (var sql = c.createStatement()) {
                    sql.executeUpdate("DROP TABLE IF EXISTS " + favorites);
                    sql.executeUpdate("DROP TABLE IF EXISTS " + whitelist);
                    sql.executeUpdate("DROP TABLE IF EXISTS " + warps);
                    sql.executeUpdate("CREATE TABLE " + warps + """
                             (warp_id VARCHAR(36) PRIMARY KEY NOT NULL, island_id VARCHAR(36) NOT NULL,
                              warp_name VARCHAR(64) NOT NULL, norm_name VARCHAR(64) NOT NULL,
                              category VARCHAR(32) NOT NULL DEFAULT 'general', description VARCHAR(256),
                              icon_spec VARCHAR(128), world_name VARCHAR(64) NOT NULL,
                              x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL, z DOUBLE PRECISION NOT NULL,
                              yaw REAL NOT NULL, pitch REAL NOT NULL, is_public INTEGER NOT NULL DEFAULT 0,
                              is_locked INTEGER NOT NULL DEFAULT 0, password_hash VARCHAR(160),
                              whitelist_enabled INTEGER NOT NULL DEFAULT 0, visit_cost_scaled BIGINT NOT NULL DEFAULT 0,
                              visits BIGINT NOT NULL DEFAULT 0, sponsored_until BIGINT, created_at BIGINT NOT NULL,
                              updated_at BIGINT NOT NULL, UNIQUE (island_id, norm_name))
                            """);
                    sql.executeUpdate("CREATE TABLE " + favorites + " (player_id VARCHAR(36) NOT NULL, "
                            + "warp_id VARCHAR(36) NOT NULL, created_at BIGINT NOT NULL, "
                            + "PRIMARY KEY (player_id, warp_id), "
                            + "FOREIGN KEY (warp_id) REFERENCES " + warps + "(warp_id) ON DELETE CASCADE)");
                    sql.executeUpdate("CREATE TABLE " + whitelist + " (warp_id VARCHAR(36) NOT NULL, "
                            + "player_id VARCHAR(36) NOT NULL, added_at BIGINT NOT NULL, "
                            + "PRIMARY KEY (warp_id, player_id), "
                            + "FOREIGN KEY (warp_id) REFERENCES " + warps + "(warp_id) ON DELETE CASCADE)");
                }
                SqlDialect kind = SqlDialect.valueOf(dialect.name());
                SchemaMigrator.ensureIndex(c, kind, warps, "idx_" + prefix + "warps_island", false, "island_id");
                SchemaMigrator.ensureIndex(c, kind, warps, "idx_" + prefix + "warps_public_cat", false, "is_public", "category");
                SchemaMigrator.ensureIndex(c, kind, warps, "idx_" + prefix + "warps_sponsored", false, "sponsored_until");
                SchemaMigrator.ensureIndex(c, kind, favorites, "idx_" + prefix + "warp_favs_warp", false, "warp_id");
            }
        }));
        try (Connection c = db.getConnection(); var s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("SELECT * FROM " + warps)) {
                while (rs.next()) index(read(rs));
            }
            try (ResultSet rs = s.executeQuery("SELECT player_id, warp_id FROM " + favorites)) {
                while (rs.next()) relation(true, uuid(rs, "player_id"), uuid(rs, "warp_id"), true);
            }
            try (ResultSet rs = s.executeQuery("SELECT player_id, warp_id FROM " + whitelist)) {
                while (rs.next()) relation(false, uuid(rs, "player_id"), uuid(rs, "warp_id"), true);
            }
        }
    }

    WarpRecord get(UUID id) { return id == null ? null : byId.get(id); }
    Collection<WarpRecord> all() { return byId.values(); }
    java.util.stream.Stream<WarpRecord> publicWarps() {
        return publicNames.values().stream().flatMap(Set::stream).map(byId::get).filter(java.util.Objects::nonNull);
    }
    Set<UUID> namedPublic(String name) { return publicNames.getOrDefault(name, Set.of()); }
    java.util.stream.Stream<WarpRecord> sponsored() {
        return sponsored.stream().map(byId::get).filter(java.util.Objects::nonNull);
    }

    WarpRecord find(UUID island, String name) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? null : get(index.get(WarpRecord.norm(name)));
    }

    List<WarpRecord> island(UUID island) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? List.of() : index.values().stream().map(byId::get)
                .filter(java.util.Objects::nonNull).toList();
    }

    int count(UUID island) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? 0 : index.size();
    }

    Set<UUID> favorites(UUID player) { return favoritesByPlayer.getOrDefault(player, Set.of()); }
    Set<UUID> whitelist(UUID warp) { return whitelistByWarp.getOrDefault(warp, Set.of()); }
    int favoriteCount(UUID warp) { return playersByFavorite.getOrDefault(warp, Set.of()).size(); }

    synchronized <T> CompletableFuture<T> enqueue(Supplier<CompletableFuture<T>> work) {
        if (closing) return CompletableFuture.failedFuture(new IllegalStateException("Warps closed"));
        return append(work);
    }

    private <T> CompletableFuture<T> append(Supplier<CompletableFuture<T>> work) {
        // Publish the new tail before work runs, including for already-completed database futures.
        var predecessor = tail;
        var next = new CompletableFuture<T>();
        tail = next.handle((_, _) -> null);
        predecessor.thenCompose(_ -> work.get()).whenComplete((value, error) -> {
            if (error == null) next.complete(value);
            else next.completeExceptionally(error);
        });
        return next;
    }

    CompletableFuture<Boolean> insert(WarpRecord r, int quota) {
        return enqueue(() -> db.queryAsync(c -> serializable(c, tx -> {
            if (quota > 0) {
                try (var count = tx.prepareStatement("SELECT COUNT(*) FROM " + warps + " WHERE island_id = ?")) {
                    count.setString(1, r.islandId().toString());
                    try (var rs = count.executeQuery()) {
                        if (rs.next() && rs.getInt(1) >= quota) return false;
                    }
                }
            }
            String sql = "INSERT INTO " + warps + " (" + META + ",warp_id,island_id,created_at)"
                    + " VALUES (" + String.join(",", java.util.Collections.nCopies(21, "?")) + ")";
            try (var s = tx.prepareStatement(sql)) {
                bindMeta(s, r);
                s.setString(19, r.id().toString());
                s.setString(20, r.islandId().toString());
                s.setLong(21, r.createdAt().toEpochMilli());
                return s.executeUpdate() == 1;
            }
        })).thenApply(written -> {
            if (written) index(r);
            return written;
        }));
    }

    CompletableFuture<Boolean> update(WarpRecord before, WarpRecord after) {
        return enqueue(() -> db.queryAsync(c -> {
            String assignments = String.join(" = ?,", META.split(",")) + " = ?";
            try (var s = c.prepareStatement("UPDATE " + warps + " SET " + assignments
                    + " WHERE warp_id = ? AND updated_at = ?")) {
                bindMeta(s, after);
                s.setString(19, before.id().toString());
                s.setLong(20, before.updatedAt().toEpochMilli());
                return s.executeUpdate() == 1;
            }
        }).thenApply(written -> {
            if (written) {
                synchronized (this) {
                    WarpRecord current = get(after.id());
                    index(after.withVisits(current == null ? after.visits() : current.visits()));
                }
            }
            return written;
        }));
    }

    CompletableFuture<Boolean> delete(UUID id, boolean entireIsland) {
        return enqueue(() -> db.queryAsync(c -> transaction(c, tx -> {
            String filter = entireIsland ? "island_id" : "warp_id";
            for (String table : List.of(favorites, whitelist)) {
                execute(tx, "DELETE FROM " + table + " WHERE warp_id IN (SELECT warp_id FROM "
                        + warps + " WHERE " + filter + " = ?)", id);
            }
            return execute(tx, "DELETE FROM " + warps + " WHERE " + filter + " = ?", id) > 0;
        })).thenApply(deleted -> {
            evict(id, entireIsland);
            return deleted;
        }));
    }

    CompletableFuture<Boolean> setRelation(boolean favorite, UUID player, UUID warp, Boolean requested) {
        String table = favorite ? favorites : whitelist;
        String time = favorite ? "created_at" : "added_at";
        return enqueue(() -> db.queryAsync(c -> transaction(c, tx -> {
            if (select(tx, warp) == null) throw new SQLException("Warp does not exist");
            String where = " WHERE player_id = ? AND warp_id = ?";
            boolean exists = hasRelation(tx, table, player, warp);
            boolean present = requested == null ? !exists : requested;
            if (present && !exists) {
                execute(tx, "INSERT INTO " + table + " (player_id,warp_id," + time + ") VALUES (?,?,?)",
                        player, warp, System.currentTimeMillis());
            } else if (!present && exists) {
                execute(tx, "DELETE FROM " + table + where, player, warp);
            }
            return present;
        })).thenApply(present -> {
            relation(favorite, player, warp, present);
            return present;
        }));
    }

    CompletableFuture<Void> reload(UUID warp) {
        return enqueue(() -> db.queryAsync(c -> select(c, warp)).thenAccept(record -> {
            synchronized (this) {
                if (record == null) evict(warp, false);
                else index(record.withVisits(record.visits() + pendingVisits.getOrDefault(warp, 0L)));
            }
        }));
    }

    CompletableFuture<Void> reloadRelation(boolean favorite, UUID player, UUID warp) {
        return enqueue(() -> db.queryAsync(c -> {
            boolean present = hasRelation(c, favorite ? favorites : whitelist, player, warp);
            WarpRecord missing = present && get(warp) == null ? select(c, warp) : null;
            return new ReconciledRelation(present, missing);
        }).thenAccept(result -> {
            if (result.missing() != null) index(result.missing());
            relation(favorite, player, warp, result.present());
        }));
    }

    private record ReconciledRelation(boolean present, WarpRecord missing) {}

    CompletableFuture<Void> evictIsland(UUID island) {
        return enqueue(() -> {
            evict(island, true);
            return CompletableFuture.completedFuture(null);
        });
    }

    CompletableFuture<List<WarpRecord>> activeSponsors(Instant now) {
        return db.queryAsync(c -> {
            try (var s = c.prepareStatement("SELECT * FROM " + warps
                    + " WHERE sponsored_until > ? ORDER BY sponsored_until")) {
                s.setLong(1, now.toEpochMilli());
                try (var rs = s.executeQuery()) {
                    var records = new java.util.ArrayList<WarpRecord>();
                    while (rs.next()) records.add(read(rs));
                    return records;
                }
            }
        });
    }

    CompletableFuture<Boolean> updateSponsor(WarpRecord before, WarpRecord after, int slots, long deadline) {
        return enqueue(() -> db.queryAsync(c -> {
            if (System.nanoTime() >= deadline) return false;
            return serializable(c, tx -> {
                long now = System.currentTimeMillis();
                if (!before.isSponsored(Instant.ofEpochMilli(now))) {
                    try (var count = tx.prepareStatement("SELECT COUNT(*) FROM " + warps + " WHERE sponsored_until > ?")) {
                        count.setLong(1, now);
                        try (var rs = count.executeQuery()) { if (rs.next() && rs.getInt(1) >= slots) return false; }
                    }
                }
                int updated = execute(tx, "UPDATE " + warps + " SET sponsored_until = ?, updated_at = ?"
                                + " WHERE warp_id = ? AND updated_at = ? AND is_public = 1 AND is_locked = 0",
                        after.sponsoredUntil().toEpochMilli(), after.updatedAt().toEpochMilli(),
                        before.id(), before.updatedAt().toEpochMilli());
                if (System.nanoTime() >= deadline) throw new SQLException("Sponsorship lease expired");
                return updated == 1;
            });
        }).thenApply(written -> {
            if (written) {
                synchronized (this) {
                    WarpRecord current = get(after.id());
                    index(after.withVisits(current == null ? after.visits() : current.visits()));
                }
            }
            return written;
        }));
    }

    synchronized boolean visit(UUID id) {
        WarpRecord current = get(id);
        if (closing || current == null || current.visits() == Long.MAX_VALUE) return false;
        long pending = pendingVisits.merge(id, 1L, Long::sum);
        visits.markDirty(id, pending);
        byId.put(id, current.withVisits(current.visits() + 1));
        return true;
    }

    CompletableFuture<Set<UUID>> flush() { return enqueue(this::flushQueued); }

    synchronized void expireSponsors(Instant now) {
        sponsored.removeIf(id -> {
            WarpRecord warp = get(id);
            return warp == null || !warp.isSponsored(now);
        });
    }

    private CompletableFuture<Set<UUID>> flushQueued() {
        var batch = new HashMap<UUID, Long>();
        synchronized (this) {
            visits.flushAll(batch::putAll);
            batch.keySet().retainAll(pendingVisits.keySet());
        }
        if (batch.isEmpty()) return CompletableFuture.completedFuture(Set.of());
        return db.executeAsync(c -> transaction(c, tx -> {
            try (var s = tx.prepareStatement("UPDATE " + warps + " SET visits = visits + ? WHERE warp_id = ?")) {
                for (var entry : batch.entrySet()) {
                    s.setLong(1, entry.getValue());
                    s.setString(2, entry.getKey().toString());
                    s.addBatch();
                }
                s.executeBatch();
            }
            return null;
        })).whenComplete((_, error) -> {
            synchronized (this) {
                batch.forEach((id, delta) -> {
                    Long pending = pendingVisits.get(id);
                    if (pending == null) return;
                    long remainder = error == null ? pending - delta : pending;
                    if (remainder == 0) pendingVisits.remove(id);
                    else {
                        pendingVisits.put(id, remainder);
                        visits.markDirty(id, remainder);
                    }
                });
            }
        }).thenApply(_ -> batch.keySet());
    }

    CompletableFuture<Set<UUID>> close() {
        synchronized (this) {
            closing = true;
            return append(this::flushQueued);
        }
    }

    private synchronized void index(WarpRecord record) {
        WarpRecord old = byId.put(record.id(), record);
        var names = byIsland.computeIfAbsent(record.islandId(), _ -> new ConcurrentHashMap<>());
        if (old != null && !old.normName().equals(record.normName())) {
            names.remove(old.normName(), record.id());
            set(publicNames, old.normName(), record.id(), false);
        }
        names.put(record.normName(), record.id());
        if (old == null || old.isPublic() != record.isPublic() || !old.normName().equals(record.normName())) {
            set(publicNames, record.normName(), record.id(), record.isPublic());
        }
        if (!record.isSponsored(Instant.now())) sponsored.remove(record.id());
        else sponsored.add(record.id());
    }

    private synchronized void evict(UUID id, boolean entireIsland) {
        if (entireIsland) {
            for (WarpRecord warp : island(id)) evict(warp.id(), false);
            return;
        }
        WarpRecord removed = byId.remove(id);
        if (removed != null) {
            set(publicNames, removed.normName(), id, false);
            sponsored.remove(id);
            var names = byIsland.get(removed.islandId());
            names.remove(removed.normName(), id);
            if (names.isEmpty()) byIsland.remove(removed.islandId());
        }
        Set<UUID> players = playersByFavorite.remove(id);
        if (players != null) for (UUID player : players) set(favoritesByPlayer, player, id, false);
        whitelistByWarp.remove(id);
        pendingVisits.remove(id);
    }

    private void relation(boolean favorite, UUID player, UUID warp, boolean present) {
        if (present && get(warp) == null) return;
        if (favorite) {
            set(favoritesByPlayer, player, warp, present);
            set(playersByFavorite, warp, player, present);
        } else {
            set(whitelistByWarp, warp, player, present);
        }
    }

    private static <K> void set(Map<K, Set<UUID>> index, K key, UUID value, boolean present) {
        if (present) index.computeIfAbsent(key, _ -> ConcurrentHashMap.newKeySet()).add(value);
        else index.computeIfPresent(key, (_, entries) -> {
            entries.remove(value);
            return entries.isEmpty() ? null : entries;
        });
    }

    private static int execute(Connection c, String sql, Object... args) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i] instanceof UUID ? args[i].toString() : args[i]);
            return s.executeUpdate();
        }
    }

    private static boolean hasRelation(Connection c, String table, UUID player, UUID warp) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM " + table + " WHERE player_id = ? AND warp_id = ?")) {
            s.setString(1, player.toString());
            s.setString(2, warp.toString());
            try (var rs = s.executeQuery()) { return rs.next(); }
        }
    }

    private WarpRecord select(Connection c, UUID id) throws SQLException {
        try (var s = c.prepareStatement("SELECT * FROM " + warps + " WHERE warp_id = ?")) {
            s.setString(1, id.toString());
            try (var rs = s.executeQuery()) { return rs.next() ? read(rs) : null; }
        }
    }

    private static UUID uuid(ResultSet rs, String field) throws SQLException {
        return UUID.fromString(rs.getString(field));
    }

    private static WarpRecord read(ResultSet rs) throws SQLException {
        long until = rs.getLong("sponsored_until");
        Instant sponsored = rs.wasNull() ? null : Instant.ofEpochMilli(until);
        return new WarpRecord(uuid(rs, "warp_id"), uuid(rs, "island_id"), rs.getString("warp_name"),
                rs.getString("norm_name"), rs.getString("category"), rs.getString("description"),
                rs.getString("icon_spec"), new IslandPoint(rs.getString("world_name"), rs.getDouble("x"),
                        rs.getDouble("y"), rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch")),
                rs.getInt("is_public") != 0, rs.getInt("is_locked") != 0, rs.getString("password_hash"),
                rs.getInt("whitelist_enabled") != 0, rs.getLong("visit_cost_scaled"), rs.getLong("visits"),
                sponsored, Instant.ofEpochMilli(rs.getLong("created_at")), Instant.ofEpochMilli(rs.getLong("updated_at")));
    }

    private static void bindMeta(PreparedStatement s, WarpRecord r) throws SQLException {
        s.setString(1, r.name());
        s.setString(2, r.normName());
        s.setString(3, r.category());
        s.setString(4, r.description());
        s.setString(5, r.iconSpec());
        IslandPoint p = r.point();
        s.setString(6, p.worldName());
        s.setDouble(7, p.x());
        s.setDouble(8, p.y());
        s.setDouble(9, p.z());
        s.setFloat(10, p.yaw());
        s.setFloat(11, p.pitch());
        s.setInt(12, r.isPublic() ? 1 : 0);
        s.setInt(13, r.locked() ? 1 : 0);
        s.setString(14, r.passwordHash());
        s.setInt(15, r.whitelistEnabled() ? 1 : 0);
        s.setLong(16, r.visitCostScaled());
        if (r.sponsoredUntil() == null) s.setNull(17, java.sql.Types.BIGINT);
        else s.setLong(17, r.sponsoredUntil().toEpochMilli());
        s.setLong(18, r.updatedAt().toEpochMilli());
    }

    private static <T> T transaction(Connection c, DatabaseService.SqlFunction<Connection, T> work) throws SQLException {
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            T result = work.apply(c);
            c.commit();
            return result;
        } catch (SQLException | RuntimeException error) {
            c.rollback();
            throw error;
        } finally {
            c.setAutoCommit(autoCommit);
        }
    }

    private static <T> T serializable(Connection c, DatabaseService.SqlFunction<Connection, T> work) throws SQLException {
        int isolation = c.getTransactionIsolation();
        if (isolation == Connection.TRANSACTION_SERIALIZABLE) return transaction(c, work);
        c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        try {
            return transaction(c, work);
        } finally {
            c.setTransactionIsolation(isolation);
        }
    }
}
