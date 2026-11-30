package com.aether.sky.core.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * AetherSky versioned DDL migrations (v1-v5) executed via {@link SchemaMigrator} in {@code aether-database}.
 */
final class SkySchemaMigrations {

    static final List<SchemaMigration> ALL = List.of(
            step(1, SkySchemaMigrations::applyV1),
            step(2, SkySchemaMigrations::applyV2),
            step(3, SkySchemaMigrations::applyV3),
            step(4, SkySchemaMigrations::applyV4),
            step(5, SkySchemaMigrations::applyV5)
    );

    @FunctionalInterface
    private interface StepApplier {
        void apply(Connection conn, SqlDialect dialect, String prefix) throws SQLException;
    }

    private static SchemaMigration step(int version, StepApplier applier) {
        return new SchemaMigration() {
            @Override public int version() { return version; }
            @Override public void apply(Connection conn, SqlDialect dialect, String tablePrefix) throws SQLException {
                applier.apply(conn, dialect, tablePrefix);
            }
        };
    }

    private SkySchemaMigrations() {
    }

    static int migrate(AetherDatabase database) throws SQLException {
        return SchemaMigrator.migrate(database, ALL);
    }

    private static void applyV1(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String blob = dialect.blobType();
        String text = dialect.textType();
        String bigint = dialect.bigIntType();

        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "permission_registry ("
                    + "id INT NOT NULL, "
                    + "kind VARCHAR(16) NOT NULL, "
                    + "key_str VARCHAR(128) NOT NULL, "
                    + "PRIMARY KEY (kind, key_str)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "grid_state ("
                    + "game_mode VARCHAR(64) PRIMARY KEY, "
                    + "next_spiral_index " + bigint + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "recycled_slots ("
                    + "game_mode VARCHAR(64) NOT NULL, "
                    + "spiral_index " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (game_mode, spiral_index)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "permission_templates ("
                    + "id " + uuid + " PRIMARY KEY, "
                    + "template_key VARCHAR(128) NOT NULL, "
                    + "display_name VARCHAR(128) NOT NULL, "
                    + "scope VARCHAR(16) NOT NULL, "
                    + "source VARCHAR(32) NOT NULL, "
                    + "owner_uuid " + uuid + " NULL, "
                    + "entries_bits " + blob + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "islands ("
                    + "id " + uuid + " PRIMARY KEY, "
                    + "game_mode VARCHAR(64) NOT NULL, "
                    + "primary_world VARCHAR(128) NOT NULL, "
                    + "spiral_index " + bigint + " NOT NULL, "
                    + "grid_x INT NOT NULL, "
                    + "grid_z INT NOT NULL, "
                    + "center_x INT NOT NULL, "
                    + "center_y INT NOT NULL, "
                    + "center_z INT NOT NULL, "
                    + "spacing INT NOT NULL, "
                    + "protection_radius INT NOT NULL, "
                    + "max_radius INT NOT NULL, "
                    + "owner_uuid " + uuid + " NOT NULL, "
                    + "status VARCHAR(16) NOT NULL, "
                    + "created_at " + bigint + " NOT NULL, "
                    + "homes_blob " + blob + " NOT NULL, "
                    + "guest_template_id " + uuid + " NULL, "
                    + "guest_bits " + blob + " NOT NULL, "
                    + "setting_template_id " + uuid + " NULL, "
                    + "setting_bits " + blob + " NOT NULL, "
                    + "dirty_chunks_blob " + blob + " NOT NULL"
                    + ")");

            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "islands_grid ON " + p + "islands (primary_world, grid_x, grid_z)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "islands_owner ON " + p + "islands (owner_uuid)");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_roles ("
                    + "id " + uuid + " PRIMARY KEY, "
                    + "island_id " + uuid + " NOT NULL, "
                    + "name VARCHAR(64) NOT NULL, "
                    + "priority INT NOT NULL, "
                    + "linked_template_id " + uuid + " NULL, "
                    + "override_bits " + blob + " NOT NULL"
                    + ")");
            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "roles_island ON " + p + "island_roles (island_id)");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_members ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "role_id " + uuid + " NULL, "
                    + "override_bits " + blob + " NOT NULL, "
                    + "joined_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (island_id, player_uuid)"
                    + ")");
            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "members_player ON " + p + "island_members (player_uuid)");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_bans ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "banned_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (island_id, player_uuid)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_meta ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "meta_key VARCHAR(128) NOT NULL, "
                    + "payload " + text + " NOT NULL, "
                    + "PRIMARY KEY (island_id, meta_key)"
                    + ")");
        }
    }

    private static void applyV2(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String bigint = dialect.bigIntType();
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "pending_player_actions ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "action VARCHAR(32) NOT NULL, "
                    + "island_id " + uuid + " NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");
        }
    }

    private static void applyV3(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String text = dialect.textType();
        String bigint = dialect.bigIntType();
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "system_meta ("
                    + "meta_key VARCHAR(128) PRIMARY KEY, "
                    + "payload " + text + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "pending_player_clears ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "clear_inv INT NOT NULL, "
                    + "clear_ec INT NOT NULL, "
                    + "clear_exp INT NOT NULL, "
                    + "clear_effects INT NOT NULL, "
                    + "clear_health INT NOT NULL, "
                    + "clear_hunger INT NOT NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");
        }
    }

    private static void applyV4(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String bigint = dialect.bigIntType();
        String dbl = dialect.doubleType();
        String flt = dialect.floatType();
        String islandsTbl = p + "islands";

        addColumnIfMissing(conn, islandsTbl, "name", "VARCHAR(64) NULL");
        addColumnIfMissing(conn, islandsTbl, "description", "VARCHAR(256) NULL");
        addColumnIfMissing(conn, islandsTbl, "last_active_at", bigint + " NULL");
        addColumnIfMissing(conn, islandsTbl, "deleted_at", bigint + " NULL");

        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "players ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "last_name VARCHAR(32) NOT NULL, "
                    + "border_color VARCHAR(16) NOT NULL, "
                    + "border_enabled INT NOT NULL, "
                    + "fly_enabled INT NOT NULL, "
                    + "ui_mode VARCHAR(16) NOT NULL, "
                    + "locale VARCHAR(16) NULL, "
                    + "reset_count INT NOT NULL, "
                    + "last_seen " + bigint + " NOT NULL"
                    + ")");
            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "players_name ON " + p + "players (last_name)");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_warps ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "warp_name VARCHAR(64) NOT NULL, "
                    + "world_name VARCHAR(128) NOT NULL, "
                    + "x " + dbl + " NOT NULL, "
                    + "y " + dbl + " NOT NULL, "
                    + "z " + dbl + " NOT NULL, "
                    + "yaw " + flt + " NOT NULL, "
                    + "pitch " + flt + " NOT NULL, "
                    + "is_public INT NOT NULL, "
                    + "created_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (island_id, warp_name)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "cluster_sync_log ("
                    + "seq_id " + bigint + " PRIMARY KEY, "
                    + "action VARCHAR(32) NOT NULL, "
                    + "island_id " + uuid + " NULL, "
                    + "template_id " + uuid + " NULL, "
                    + "target_player_id " + uuid + " NULL, "
                    + "source_node VARCHAR(64) NOT NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "cross_server_tp ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "world_name VARCHAR(128) NOT NULL, "
                    + "x " + dbl + " NOT NULL, "
                    + "y " + dbl + " NOT NULL, "
                    + "z " + dbl + " NOT NULL, "
                    + "yaw " + flt + " NOT NULL, "
                    + "pitch " + flt + " NOT NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");
        }
    }

    
    private static void applyV5(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String text = dialect.textType();
        String bigint = dialect.bigIntType();

        addColumnIfMissing(conn, p + "cluster_sync_log", "payload", text + " NULL");

        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_audit_log ("
                    + "id " + bigint + " PRIMARY KEY, "
                    + "island_id " + uuid + " NOT NULL, "
                    + "action VARCHAR(32) NOT NULL, "
                    + "actor_uuid " + uuid + " NULL, "
                    + "target_uuid " + uuid + " NULL, "
                    + "detail " + text + " NOT NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");
            st.execute("CREATE INDEX IF NOT EXISTS idx_" + p + "audit_island_time ON " + p + "island_audit_log (island_id, created_at)");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "player_cooldowns ("
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "cooldown_key VARCHAR(64) NOT NULL, "
                    + "expires_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (player_uuid, cooldown_key)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "cluster_locks ("
                    + "lock_key VARCHAR(128) PRIMARY KEY, "
                    + "owner_node VARCHAR(64) NOT NULL, "
                    + "expires_at " + bigint + " NOT NULL"
                    + ")");
        }
    }

    private static void addColumnIfMissing(Connection conn, String tableName, String colName, String colDef) throws SQLException {
        if (!SchemaMigrator.columnExists(conn, tableName, colName)) {
            try (Statement st = conn.createStatement()) {
                st.execute("ALTER TABLE " + tableName + " ADD COLUMN " + colName + " " + colDef);
            }
        }
    }
}
