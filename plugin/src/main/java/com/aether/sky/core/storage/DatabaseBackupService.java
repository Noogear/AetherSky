package com.aether.sky.core.storage;
import com.aether.config.core.AetherDataLayout;
import com.aether.database.DatabaseBackupHelper;

import com.google.gson.Gson;
import com.aether.sky.core.grid.GridMath;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * JSON snapshot exporter &amp; importer across all persisted AetherSky SQL tables.
 */
public final class DatabaseBackupService {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    public record Snapshot(
            int schemaVersion,
            long exportedAt,
            List<Map<String, Object>> islands,
            List<Map<String, Object>> roles,
            List<Map<String, Object>> members,
            List<Map<String, Object>> bans,
            List<Map<String, Object>> coops,
            List<Map<String, Object>> meta,
            List<Map<String, Object>> players,
            List<Map<String, Object>> playerMeta,
            List<Map<String, Object>> systemMeta,
            List<Map<String, Object>> gridState,
            List<Map<String, Object>> recycledSlots
    ) {
    }

    private final HikariStorageEngine storage;
    private final Path backupsDir;

    public DatabaseBackupService(HikariStorageEngine storage, Path dataDir) {
        this.storage = storage;
        this.backupsDir = AetherDataLayout.of(dataDir).backupsDir();
    }

    public Path backupsDir() {
        return backupsDir;
    }

    public CompletableFuture<Path> exportAutoBackup(int retention) {
        String name = "auto-" + FILE_TS.format(Instant.now());
        return exportSnapshot(name).thenApply(path -> {
            if (retention > 0) {
                pruneAutoBackups(retention);
            }
            return path;
        });
    }

    public int pruneAutoBackups(int retention) {
        if (retention <= 0 || !Files.isDirectory(backupsDir)) {
            return 0;
        }
        try (var stream = Files.list(backupsDir)) {
            List<Path> autoFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.startsWith("auto-") && fn.endsWith(".json");
                    })
                    .sorted((a, b) -> {
                        try {
                            return Files.getLastModifiedTime(b).compareTo(Files.getLastModifiedTime(a));
                        } catch (IOException ex) {
                            return b.getFileName().toString().compareTo(a.getFileName().toString());
                        }
                    })
                    .toList();
            int deleted = 0;
            for (int i = retention; i < autoFiles.size(); i++) {
                try {
                    if (Files.deleteIfExists(autoFiles.get(i))) {
                        deleted++;
                    }
                } catch (IOException ignored) {
                }
            }
            return deleted;
        } catch (IOException ignored) {
            return 0;
        }
    }

    public CompletableFuture<Path> exportSnapshot(String optionalName) {
        String name = DatabaseBackupHelper.resolveBackupFileName("aethersky", optionalName, ".json");
        Path target = backupsDir.resolve(name);
        String p = storage.tablePrefix();

        return storage.queryAsync(conn -> {
            conn.setAutoCommit(false);
            Snapshot snap;
            try {
                List<Map<String, Object>> islands = queryRows(conn,
                        "SELECT id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                                + "spacing_chunks, size_chunks, max_size_chunks, owner_uuid, status, created_at, homes_blob, "
                                + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                                + "name, description, last_active_at, deleted_at FROM " + p + "islands");
                List<Map<String, Object>> roles = queryRows(conn,
                        "SELECT id, island_id, name, priority, linked_template_id, override_bits FROM " + p + "island_roles");
                List<Map<String, Object>> members = queryRows(conn,
                        "SELECT island_id, player_uuid, role_id, override_bits, joined_at FROM " + p + "island_members");
                List<Map<String, Object>> bans = queryRows(conn,
                        "SELECT island_id, player_uuid, banned_at FROM " + p + "island_bans");
                List<Map<String, Object>> coops = queryRows(conn,
                        "SELECT island_id, player_uuid, granted_by, template_id, granted_at, expires_at, "
                                + "revoke_owner_offline, revoke_team_offline, revoke_coop_offline FROM " + p + "island_coops");
                List<Map<String, Object>> meta = queryRows(conn,
                        "SELECT island_id, meta_key, payload FROM " + p + "island_meta");
                List<Map<String, Object>> players = queryRows(conn,
                        "SELECT player_uuid, last_name, locale, last_seen FROM " + p + "players");
                List<Map<String, Object>> playerMeta = queryRows(conn,
                        "SELECT owner_id, meta_key, payload FROM " + p + "player_meta");
                List<Map<String, Object>> sys = queryRows(conn,
                        "SELECT meta_key, payload FROM " + p + "system_meta");

                List<Map<String, Object>> gridState = queryRows(conn,
                        "SELECT game_mode, next_spiral_index FROM " + p + "grid_state");
                List<Map<String, Object>> recycled = queryRows(conn,
                        "SELECT game_mode, spiral_index, pending_clear_blob, dirty_biomes_worlds, recycled_at FROM "
                                + p + "recycled_slots");
                conn.commit();
                snap = new Snapshot(SkySchemaMigrations.CURRENT_VERSION, System.currentTimeMillis(),
                        islands, roles, members, bans, coops, meta, players, playerMeta, sys, gridState, recycled);
            } catch (Throwable ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
            try {
                Files.createDirectories(target.getParent());
                Files.writeString(target, GSON.toJson(snap), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to write backup snapshot " + target, ex);
            }
            return target;
        });
    }

    public CompletableFuture<Integer> importSnapshot(String fileName) {
        String clean = fileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!clean.endsWith(".json")) {
            clean = clean + ".json";
        }
        Path source = backupsDir.resolve(clean);
        if (!Files.exists(source)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("BACKUP_NOT_FOUND:" + clean));
        }
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            Snapshot snap;
            try {
                String raw = Files.readString(source, StandardCharsets.UTF_8);
                snap = GSON.fromJson(raw, Snapshot.class);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to read backup snapshot " + source, ex);
            }
            if (snap == null || snap.islands() == null || snap.gridState() == null || snap.recycledSlots() == null) {
                throw new IllegalStateException("Invalid backup snapshot JSON");
            }
            conn.setAutoCommit(false);
            try {
                int importedIslands = 0;
                for (Map<String, Object> row : snap.islands()) {
                    String id = asStr(row.get("id"));
                    if (id == null) {
                        continue;
                    }
                    int gridX = asInt(row.get("grid_x"), 0);
                    int gridZ = asInt(row.get("grid_z"), 0);
                    int centerX = asInt(row.get("center_x"), 0);
                    int centerZ = asInt(row.get("center_z"), 0);
                    int spacing = asInt(row.get("spacing_chunks"), 0);
                    int size = asInt(row.get("size_chunks"), 0);
                    int maxSize = asInt(row.get("max_size_chunks"), 0);
                    GridMath.validateIslandGeometry(gridX, gridZ, centerX, centerZ, spacing, size, maxSize);
                    deleteByIslandId(conn, p, id);
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO " + p + "islands "
                                    + "(id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                                    + "spacing_chunks, size_chunks, max_size_chunks, owner_uuid, status, created_at, homes_blob, "
                                    + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                                    + "name, description, last_active_at, deleted_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ps.setString(1, id);
                        ps.setString(2, asStr(row.get("game_mode")));
                        ps.setString(3, asStr(row.get("primary_world")));
                        ps.setLong(4, asLong(row.get("spiral_index"), 0L));
                        ps.setInt(5, gridX);
                        ps.setInt(6, gridZ);
                        ps.setInt(7, centerX);
                        ps.setInt(8, asInt(row.get("center_y"), 100));
                        ps.setInt(9, centerZ);
                        ps.setInt(10, spacing);
                        ps.setInt(11, size);
                        ps.setInt(12, maxSize);
                        ps.setString(13, asStr(row.get("owner_uuid")));
                        ps.setString(14, asStr(row.get("status")));
                        ps.setLong(15, asLong(row.get("created_at"), System.currentTimeMillis()));
                        ps.setBytes(16, decodeBytes(row.get("homes_blob")));
                        setNullableStr(ps, 17, asStr(row.get("guest_template_id")));
                        ps.setBytes(18, decodeBytes(row.get("guest_bits")));
                        setNullableStr(ps, 19, asStr(row.get("setting_template_id")));
                        ps.setBytes(20, decodeBytes(row.get("setting_bits")));
                        ps.setBytes(21, decodeBytes(row.get("dirty_chunks_blob")));
                        setNullableStr(ps, 22, asStr(row.get("name")));
                        setNullableStr(ps, 23, asStr(row.get("description")));
                        setNullableLong(ps, 24, row.get("last_active_at"));
                        setNullableLong(ps, 25, row.get("deleted_at"));
                        ps.executeUpdate();
                        importedIslands++;
                    }
                }
                if (snap.roles() != null) {
                    for (Map<String, Object> r : snap.roles()) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + p + "island_roles (id, island_id, name, priority, linked_template_id, override_bits) "
                                        + "VALUES (?, ?, ?, ?, ?, ?)")) {
                            ps.setString(1, asStr(r.get("id")));
                            ps.setString(2, asStr(r.get("island_id")));
                            ps.setString(3, asStr(r.get("name")));
                            ps.setInt(4, asInt(r.get("priority"), 0));
                            setNullableStr(ps, 5, asStr(r.get("linked_template_id")));
                            ps.setBytes(6, decodeBytes(r.get("override_bits")));
                            ps.executeUpdate();
                        }
                    }
                }
                if (snap.members() != null) {
                    for (Map<String, Object> m : snap.members()) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + p + "island_members (island_id, player_uuid, role_id, override_bits, joined_at) "
                                        + "VALUES (?, ?, ?, ?, ?)")) {
                            ps.setString(1, asStr(m.get("island_id")));
                            ps.setString(2, asStr(m.get("player_uuid")));
                            setNullableStr(ps, 3, asStr(m.get("role_id")));
                            ps.setBytes(4, decodeBytes(m.get("override_bits")));
                            ps.setLong(5, asLong(m.get("joined_at"), System.currentTimeMillis()));
                            ps.executeUpdate();
                        }
                    }
                }
                if (snap.bans() != null) {
                    for (Map<String, Object> b : snap.bans()) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + p + "island_bans (island_id, player_uuid, banned_at) VALUES (?, ?, ?)")) {
                            ps.setString(1, asStr(b.get("island_id")));
                            ps.setString(2, asStr(b.get("player_uuid")));
                            ps.setLong(3, asLong(b.get("banned_at"), System.currentTimeMillis()));
                            ps.executeUpdate();
                        }
                    }
                }
                if (snap.coops() != null) {
                    for (Map<String, Object> c : snap.coops()) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + p + "island_coops "
                                        + "(island_id, player_uuid, granted_by, template_id, granted_at, expires_at, "
                                        + "revoke_owner_offline, revoke_team_offline, revoke_coop_offline) "
                                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                            ps.setString(1, asStr(c.get("island_id")));
                            ps.setString(2, asStr(c.get("player_uuid")));
                            ps.setString(3, asStr(c.get("granted_by")));
                            ps.setString(4, asStr(c.get("template_id")));
                            ps.setLong(5, asLong(c.get("granted_at"), System.currentTimeMillis()));
                            setNullableLong(ps, 6, c.get("expires_at"));
                            ps.setInt(7, asInt(c.get("revoke_owner_offline"), 1));
                            ps.setInt(8, asInt(c.get("revoke_team_offline"), 0));
                            ps.setInt(9, asInt(c.get("revoke_coop_offline"), 0));
                            ps.executeUpdate();
                        }
                    }
                }
                if (snap.meta() != null) {
                    for (Map<String, Object> m : snap.meta()) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + p + "island_meta (island_id, meta_key, payload) VALUES (?, ?, ?)")) {
                            ps.setString(1, asStr(m.get("island_id")));
                            ps.setString(2, asStr(m.get("meta_key")));
                            ps.setString(3, asStr(m.get("payload")));
                            ps.executeUpdate();
                        }
                    }
                }
                if (snap.players() != null) {
                    for (Map<String, Object> pl : snap.players()) {
                        String pid = asStr(pl.get("player_uuid"));
                        if (pid == null) {
                            continue;
                        }
                        try (PreparedStatement del = conn.prepareStatement("DELETE FROM " + p + "players WHERE player_uuid = ?")) {
                            del.setString(1, pid);
                            del.executeUpdate();
                        }
                        try (PreparedStatement ins = conn.prepareStatement(
                                "INSERT INTO " + p + "players (player_uuid, last_name, locale, last_seen) "
                                        + "VALUES (?, ?, ?, ?)")) {
                            ins.setString(1, pid);
                            ins.setString(2, asStr(pl.get("last_name")));
                            setNullableStr(ins, 3, asStr(pl.get("locale")));
                            ins.setLong(4, asLong(pl.get("last_seen"), System.currentTimeMillis()));
                            ins.executeUpdate();
                        }
                    }
                }
                if (snap.playerMeta() != null) {
                    for (Map<String, Object> pm : snap.playerMeta()) {
                        String owner = asStr(pm.get("owner_id"));
                        String key = asStr(pm.get("meta_key"));
                        String val = asStr(pm.get("payload"));
                        if (owner == null || key == null || val == null) {
                            continue;
                        }
                        try (PreparedStatement del = conn.prepareStatement(
                                "DELETE FROM " + p + "player_meta WHERE owner_id = ? AND meta_key = ?")) {
                            del.setString(1, owner);
                            del.setString(2, key);
                            del.executeUpdate();
                        }
                        try (PreparedStatement ins = conn.prepareStatement(
                                "INSERT INTO " + p + "player_meta (owner_id, meta_key, payload) VALUES (?, ?, ?)")) {
                            ins.setString(1, owner);
                            ins.setString(2, key);
                            ins.setString(3, val);
                            ins.executeUpdate();
                        }
                    }
                }
                if (snap.systemMeta() != null) {
                    for (Map<String, Object> sm : snap.systemMeta()) {
                        String k = asStr(sm.get("meta_key"));
                        String v = asStr(sm.get("payload"));
                        if (k == null || v == null) {
                            continue;
                        }
                        try (PreparedStatement del = conn.prepareStatement("DELETE FROM " + p + "system_meta WHERE meta_key = ?")) {
                            del.setString(1, k);
                            del.executeUpdate();
                        }
                        try (PreparedStatement ins = conn.prepareStatement("INSERT INTO " + p + "system_meta (meta_key, payload) VALUES (?, ?)")) {
                            ins.setString(1, k);
                            ins.setString(2, v);
                            ins.executeUpdate();
                        }
                    }
                }
                for (Map<String, Object> row : snap.gridState()) {
                    String mode = asStr(row.get("game_mode"));
                    long index = asLong(row.get("next_spiral_index"), 0);
                    try (PreparedStatement update = conn.prepareStatement("UPDATE " + p
                            + "grid_state SET next_spiral_index = CASE WHEN next_spiral_index < ?"
                            + " THEN ? ELSE next_spiral_index END WHERE game_mode = ?")) {
                        update.setLong(1, index);
                        update.setLong(2, index);
                        update.setString(3, mode);
                        if (update.executeUpdate() == 0) {
                            try (PreparedStatement insert = conn.prepareStatement("INSERT INTO " + p
                                    + "grid_state (game_mode, next_spiral_index) VALUES (?, ?)")) {
                                insert.setString(1, mode);
                                insert.setLong(2, index);
                                insert.executeUpdate();
                            }
                        }
                    }
                }
                for (Map<String, Object> row : snap.recycledSlots()) {
                    String mode = asStr(row.get("game_mode"));
                    long index = asLong(row.get("spiral_index"), -1);
                    try (PreparedStatement check = conn.prepareStatement("SELECT 1 FROM " + p
                            + "islands WHERE game_mode = ? AND spiral_index = ?")) {
                        check.setString(1, mode);
                        check.setLong(2, index);
                        try (ResultSet rs = check.executeQuery()) {
                            if (rs.next()) {
                                throw new IllegalStateException("Backup recycled slot overlaps an island: " + mode + "/" + index);
                            }
                        }
                    }
                    try (PreparedStatement delete = conn.prepareStatement("DELETE FROM " + p
                            + "recycled_slots WHERE game_mode = ? AND spiral_index = ?")) {
                        delete.setString(1, mode);
                        delete.setLong(2, index);
                        delete.executeUpdate();
                    }
                    try (PreparedStatement insert = conn.prepareStatement("INSERT INTO " + p
                            + "recycled_slots (game_mode, spiral_index, pending_clear_blob, dirty_biomes_worlds,"
                            + " recycled_at) VALUES (?, ?, ?, ?, ?)")) {
                        insert.setString(1, mode);
                        insert.setLong(2, index);
                        insert.setBytes(3, decodeBytes(row.get("pending_clear_blob")));
                        insert.setString(4, asStr(row.get("dirty_biomes_worlds")));
                        insert.setLong(5, asLong(row.get("recycled_at"), 0));
                        insert.executeUpdate();
                    }
                }
                conn.commit();
                return importedIslands;
            } catch (Throwable ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        });
    }

    private static void deleteByIslandId(java.sql.Connection conn, String p, String id) throws java.sql.SQLException {
        for (String tbl : List.of("island_roles", "island_members", "island_bans", "island_coops", "island_meta")) {
            try (PreparedStatement del = conn.prepareStatement("DELETE FROM " + p + tbl + " WHERE island_id = ?")) {
                del.setString(1, id);
                del.executeUpdate();
            }
        }
        try (PreparedStatement del = conn.prepareStatement("DELETE FROM " + p + "islands WHERE id = ?")) {
            del.setString(1, id);
            del.executeUpdate();
        }
    }

    private static List<Map<String, Object>> queryRows(java.sql.Connection conn, String sql) throws java.sql.SQLException {
        return DatabaseBackupHelper.queryRowsAsMaps(conn, sql);
    }

    private static String asStr(Object o) {
        return o != null ? String.valueOf(o) : null;
    }

    private static int asInt(Object o, int fallback) {
        return o instanceof Number n ? n.intValue() : fallback;
    }

    private static long asLong(Object o, long fallback) {
        return o instanceof Number n ? n.longValue() : fallback;
    }

    private static double asDouble(Object o, double fallback) {
        return o instanceof Number n ? n.doubleValue() : fallback;
    }

    private static byte[] decodeBytes(Object o) {
        if (o instanceof String s && !s.isEmpty()) {
            return Base64.getDecoder().decode(s);
        }
        return new byte[0];
    }

    private static void setNullableStr(PreparedStatement ps, int idx, String val) throws java.sql.SQLException {
        if (val == null) {
            ps.setNull(idx, Types.VARCHAR);
        } else {
            ps.setString(idx, val);
        }
    }

    private static void setNullableLong(PreparedStatement ps, int idx, Object raw) throws java.sql.SQLException {
        if (raw instanceof Number n) {
            ps.setLong(idx, n.longValue());
        } else {
            ps.setNull(idx, Types.BIGINT);
        }
    }
}
