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
 * v2 baseline AetherSky Core DDL schema executed under namespace {@code "core"} via
 * {@link SchemaMigrator#migrate(AetherDatabase, String, List)} in {@code aether-database}.
 */
final class SkySchemaMigrations {

    static final String CORE_NAMESPACE = "core";
    static final int CURRENT_VERSION = 1;

    static final List<SchemaMigration> ALL = List.of(
            step(CURRENT_VERSION, SkySchemaMigrations::createSchema)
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
        return SchemaMigrator.migrate(database, CORE_NAMESPACE, ALL);
    }

    private static void createSchema(Connection conn, SqlDialect dialect, String p) throws SQLException {
        String uuid = dialect.uuidType();
        String blob = dialect.blobType();
        String text = dialect.textType();
        String bigint = dialect.bigIntType();
        String dbl = dialect.doubleType();
        String flt = dialect.floatType();

        try (Statement st = conn.createStatement()) {
            // 1. Permission / setting bitset registry
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "permission_registry ("
                    + "id INT NOT NULL, "
                    + "kind VARCHAR(16) NOT NULL, "
                    + "key_str VARCHAR(128) NOT NULL, "
                    + "PRIMARY KEY (kind, key_str)"
                    + ")");

            // 2. Permission templates
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "permission_templates ("
                    + "id " + uuid + " PRIMARY KEY, "
                    + "template_key VARCHAR(128) NOT NULL, "
                    + "display_name VARCHAR(128) NOT NULL, "
                    + "scope VARCHAR(16) NOT NULL, "
                    + "source VARCHAR(32) NOT NULL, "
                    + "owner_uuid " + uuid + " NULL, "
                    + "entries_bits " + blob + " NOT NULL"
                    + ")");

            // 3. Spiral grid allocation state & recycled slots
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "grid_state ("
                    + "game_mode VARCHAR(64) PRIMARY KEY, "
                    + "next_spiral_index " + bigint + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "recycled_slots ("
                    + "game_mode VARCHAR(64) NOT NULL, "
                    + "spiral_index " + bigint + " NOT NULL, "
                    + "pending_clear_blob " + blob + " NOT NULL, "
                    + "dirty_biomes_worlds TEXT NULL, "
                    + "recycled_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (game_mode, spiral_index)"
                    + ")");

            // 4. Core islands table (complete Clean-Slate definition, no legacy ALTER chains)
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
                    + "spacing_chunks INT NOT NULL, "
                    + "size_chunks INT NOT NULL, "
                    + "max_size_chunks INT NOT NULL, "
                    + "owner_uuid " + uuid + " NOT NULL, "
                    + "status VARCHAR(16) NOT NULL, "
                    + "created_at " + bigint + " NOT NULL, "
                    + "homes_blob " + blob + " NOT NULL, "
                    + "guest_template_id " + uuid + " NULL, "
                    + "guest_bits " + blob + " NOT NULL, "
                    + "setting_template_id " + uuid + " NULL, "
                    + "setting_bits " + blob + " NOT NULL, "
                    + "dirty_chunks_blob " + blob + " NOT NULL, "
                    + "name VARCHAR(64) NULL, "
                    + "description VARCHAR(256) NULL, "
                    + "last_active_at " + bigint + " NULL, "
                    + "deleted_at " + bigint + " NULL"
                    + ", UNIQUE (game_mode, grid_x, grid_z)"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "islands", "idx_" + p + "islands_grid", false, "primary_world", "grid_x", "grid_z");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "islands", "idx_" + p + "islands_owner", false, "owner_uuid");

            // 5. Island roles, members, bans, normalized coops, and namespaced island meta
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_roles ("
                    + "id " + uuid + " PRIMARY KEY, "
                    + "island_id " + uuid + " NOT NULL, "
                    + "name VARCHAR(64) NOT NULL, "
                    + "priority INT NOT NULL, "
                    + "linked_template_id " + uuid + " NULL, "
                    + "override_bits " + blob + " NOT NULL"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "island_roles", "idx_" + p + "roles_island", false, "island_id");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_members ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "role_id " + uuid + " NULL, "
                    + "override_bits " + blob + " NOT NULL, "
                    + "joined_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (island_id, player_uuid)"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "island_members", "idx_" + p + "members_player", false, "player_uuid");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_bans ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "banned_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (island_id, player_uuid)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_coops ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "granted_by " + uuid + " NOT NULL, "
                    + "template_id " + uuid + " NULL, "
                    + "granted_at " + bigint + " NOT NULL, "
                    + "expires_at " + bigint + " NULL, "
                    + "revoke_owner_offline INT NOT NULL, "
                    + "revoke_team_offline INT NOT NULL, "
                    + "revoke_coop_offline INT NOT NULL, "
                    + "PRIMARY KEY (island_id, player_uuid)"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "island_coops", "idx_" + p + "coops_player", false, "player_uuid");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "island_coops", "idx_" + p + "coops_expires", false, "expires_at");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_meta ("
                    + "island_id " + uuid + " NOT NULL, "
                    + "meta_key VARCHAR(128) NOT NULL, "
                    + "payload " + text + " NOT NULL, "
                    + "PRIMARY KEY (island_id, meta_key)"
                    + ")");

            // 6. Slim players identity/locale table + open player_meta KV store
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "players ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "last_name VARCHAR(32) NOT NULL, "
                    + "locale VARCHAR(16) NULL, "
                    + "last_seen " + bigint + " NOT NULL"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "players", "idx_" + p + "players_name", false, "last_name");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "player_meta ("
                    + "owner_id VARCHAR(64) NOT NULL, "
                    + "meta_key VARCHAR(128) NOT NULL, "
                    + "payload " + text + " NOT NULL, "
                    + "PRIMARY KEY (owner_id, meta_key)"
                    + ")");

            // 7. Open audit log (NamespacedKey action) & safety/lifecycle queues
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "island_audit_log ("
                    + "id " + bigint + " PRIMARY KEY, "
                    + "island_id " + uuid + " NOT NULL, "
                    + "action VARCHAR(128) NOT NULL, "
                    + "actor_uuid " + uuid + " NULL, "
                    + "target_uuid " + uuid + " NULL, "
                    + "detail " + text + " NOT NULL, "
                    + "created_at " + bigint + " NOT NULL"
                    + ")");
            SchemaMigrator.ensureIndex(st.getConnection(), dialect, p + "island_audit_log", "idx_" + p + "audit_island_time", false, "island_id", "created_at");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "pending_player_actions ("
                    + "player_uuid " + uuid + " PRIMARY KEY, "
                    + "action VARCHAR(32) NOT NULL, "
                    + "island_id " + uuid + " NULL, "
                    + "created_at " + bigint + " NOT NULL"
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

            // 8. System metadata, persistent cooldowns & open cluster sync / locks
            st.execute("CREATE TABLE IF NOT EXISTS " + p + "system_meta ("
                    + "meta_key VARCHAR(128) PRIMARY KEY, "
                    + "payload " + text + " NOT NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "player_cooldowns ("
                    + "player_uuid " + uuid + " NOT NULL, "
                    + "cooldown_key VARCHAR(64) NOT NULL, "
                    + "expires_at " + bigint + " NOT NULL, "
                    + "PRIMARY KEY (player_uuid, cooldown_key)"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "cluster_sync_log ("
                    + "seq_id " + bigint + " PRIMARY KEY, "
                    + "channel VARCHAR(160) NOT NULL, "
                    + "island_id " + uuid + " NULL, "
                    + "template_id " + uuid + " NULL, "
                    + "target_player_id " + uuid + " NULL, "
                    + "source_node VARCHAR(64) NOT NULL, "
                    + "created_at " + bigint + " NOT NULL, "
                    + "payload " + text + " NULL"
                    + ")");

            st.execute("CREATE TABLE IF NOT EXISTS " + p + "cluster_locks ("
                    + "lock_key VARCHAR(128) PRIMARY KEY, "
                    + "owner_node VARCHAR(64) NOT NULL, "
                    + "expires_at " + bigint + " NOT NULL"
                    + ")");
        }
    }
}
