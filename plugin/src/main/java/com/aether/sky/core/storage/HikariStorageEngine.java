package com.aether.sky.core.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.NamespacedMetaStore;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.config.core.AetherDataLayout;

import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.PendingSlotClear;
import com.aether.sky.core.grid.RecycledSlotEntry;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Dual-track HikariCP persistence engine:
 * <ul>
 *   <li>Immediate async transactions for structural mutations (create/delete/transfer/roles/templates).</li>
 *   <li>Coalesced write-behind batching for high-churn state (dirty chunks, permission bitsets, meta keys).</li>
 * </ul>
 */
public final class HikariStorageEngine implements DatabaseService, AutoCloseable {

    public record HydratedData(
            List<PermissionRegistryImpl.RegistryEntry> registryEntries,
            Map<String, Long> gridNextIndices,
            Map<String, List<RecycledSlotEntry>> recycledSlots,
            List<LoadedTemplate> templates,
            List<IslandImpl> islands,
            Map<String, String> systemMeta,
            List<PlayerProfile> players,
            List<IslandImpl> softDeletedIslands
    ) {
    }

    public record PendingPlayerClear(
            UUID playerId,
            boolean clearInventory,
            boolean clearEnderChest,
            boolean clearExperience,
            boolean clearEffects,
            boolean resetHealth,
            boolean resetHunger,
            long createdAt
    ) {
        public boolean hasAnyClear() {
            return clearInventory || clearEnderChest || clearExperience || clearEffects || resetHealth || resetHunger;
        }
    }

    public record LoadedTemplate(
            UUID id,
            String key,
            String displayName,
            TemplateScope scope,
            TemplateSource source,
            @Nullable UUID ownerId,
            TriStateBitSet bitSet
    ) {
    }

    private record MetaKey(UUID islandId, String key) {
    }

    final SqlDialect dialect;
    final String prefix;
    final AetherDatabase database;
    final NamespacedMetaStore playerMetaStore;
    final Executor dbExecutor;
    private final @Nullable BackgroundIoExecutor ownedSqliteExecutor;

    // Coalesced write-behind buffers
    private final Map<UUID, IslandImpl> dirtyIslandFlags = new ConcurrentHashMap<>();
    private final Map<UUID, IslandImpl> dirtyIslandChunks = new ConcurrentHashMap<>();
    private final Map<UUID, IslandImpl> dirtyRoles = new ConcurrentHashMap<>();
    private final Map<MetaKey, String> dirtyMetaUpserts = new ConcurrentHashMap<>();
    private final Map<MetaKey, Boolean> dirtyMetaDeletes = new ConcurrentHashMap<>();
    private final HikariStorageAuxiliaryOps auxiliaryOps = new HikariStorageAuxiliaryOps(this);

    public HikariStorageEngine(
            DatabaseConfig cfg,
            Path pluginDataFolder,
            Executor sharedIoExecutor
    ) throws Exception {
        String sqliteRelative = AetherDataLayout.of(pluginDataFolder)
                .sqliteFile(cfg.database() + ".db")
                .toAbsolutePath()
                .normalize()
                .toString();
        DatabaseConfig dbConfig = new DatabaseConfig(
                cfg.type(),
                sqliteRelative,
                cfg.host(),
                cfg.port(),
                cfg.database(),
                cfg.username(),
                cfg.password(),
                cfg.tablePrefix(),
                cfg.useSsl(),
                cfg.allowPublicKeyRetrieval(),
                Math.max(2, cfg.maxPoolSize()),
                cfg.autoSaveIntervalTicks()
        ).withDefaultPrefix("aethersky_");
        this.dialect = SqlDialect.from(dbConfig.databaseType());
        this.prefix = dbConfig.sanitizedTablePrefix();
        this.database = new AetherDatabase(pluginDataFolder, dbConfig, "AetherSky-DB");
        this.database.initialize();
        try {
            SkySchemaMigrations.migrate(this.database);
            try (Connection conn = getConnection();
                 PreparedStatement query = conn.prepareStatement("SELECT spacing_chunks, size_chunks, max_size_chunks FROM "
                         + prefix + "islands WHERE 1 = 0");
                 ResultSet columns = query.executeQuery()) {
                columns.getMetaData();
            }
        } catch (SQLException e) {
            this.database.close();
            throw new SQLException("AetherSky requires a fresh chunk-aligned island database", e);
        }
        this.playerMetaStore = new NamespacedMetaStore(this.database, "player_meta");

        if (dialect == SqlDialect.SQLITE) {
            this.ownedSqliteExecutor = new BackgroundIoExecutor("AetherSky-SQLite-Writer", 1);
            this.dbExecutor = ownedSqliteExecutor;
        } else {
            this.ownedSqliteExecutor = null;
            this.dbExecutor = sharedIoExecutor;
        }
    }

    @Override
    public boolean isSqlite() {
        return dialect == SqlDialect.SQLITE;
    }

    @Override
    public SqlDialectKind dialectKind() {
        return switch (dialect) {
            case SQLITE -> SqlDialectKind.SQLITE;
            case MYSQL -> SqlDialectKind.MYSQL;
            case MARIADB -> SqlDialectKind.MARIADB;
            case POSTGRESQL -> SqlDialectKind.POSTGRESQL;
        };
    }

    public NamespacedMetaStore playerMetaStore() {
        return playerMetaStore;
    }

    @Override
    public int migrate(String namespace, List<SchemaMigrationStep> migrations) throws SQLException {
        List<SchemaMigration> adapted = new ArrayList<>(migrations.size());
        SqlDialectKind kind = dialectKind();
        for (SchemaMigrationStep step : migrations) {
            adapted.add(new SchemaMigration() {
                @Override
                public int version() {
                    return step.version();
                }

                @Override
                public void apply(Connection conn, SqlDialect sqlDialect, String tablePrefix) throws SQLException {
                    step.apply(conn, kind, tablePrefix);
                }
            });
        }
        return SchemaMigrator.migrate(this.database, namespace, adapted);
    }

    public Map<String, Integer> readSchemaVersionsSync() {
        Map<String, Integer> versions = new LinkedHashMap<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT namespace, version FROM " + prefix + "schema_versions ORDER BY namespace ASC");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                versions.put(rs.getString(1), rs.getInt(2));
            }
        } catch (SQLException ignored) {
        }
        return Collections.unmodifiableMap(versions);
    }

    @Override
    public String tablePrefix() {
        return prefix;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return database.borrowConnection();
    }

    @Override
    public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = getConnection()) {
                return action.apply(conn);
            } catch (SQLException ex) {
                throw new RuntimeException("Async SQL query failed", ex);
            }
        }, dbExecutor);
    }

    @Override
    public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
        return CompletableFuture.runAsync(() -> {
            try (Connection conn = getConnection()) {
                action.accept(conn);
            } catch (SQLException ex) {
                throw new RuntimeException("Async SQL execution failed", ex);
            }
        }, dbExecutor);
    }

    public HydratedData hydrateAll(PermissionRegistryImpl registry) throws SQLException {
        return auxiliaryOps.hydrateAll(registry);
    }

    public CompletableFuture<Void> persistRegistryEntries(Collection<PermissionRegistryImpl.RegistryEntry> entries) {
        if (entries.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<PermissionRegistryImpl.RegistryEntry> copy = List.copyOf(entries);
        return executeAsync(conn -> {
            conn.setAutoCommit(false);
            try {
                for (PermissionRegistryImpl.RegistryEntry e : copy) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE " + prefix + "permission_registry SET id = ? WHERE kind = ? AND key_str = ?")) {
                        ps.setInt(1, e.id());
                        ps.setString(2, e.kind().name());
                        ps.setString(3, e.key());
                        if (ps.executeUpdate() == 0) {
                            try (PreparedStatement ins = conn.prepareStatement(
                                    "INSERT INTO " + prefix + "permission_registry (id, kind, key_str) VALUES (?, ?, ?)")) {
                                ins.setInt(1, e.id());
                                ins.setString(2, e.kind().name());
                                ins.setString(3, e.key());
                                ins.executeUpdate();
                            }
                        }
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        });
    }

    public CompletableFuture<Void> saveGridNextIndex(String gameMode, long nextIndex) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "grid_state SET next_spiral_index = ? WHERE game_mode = ?")) {
                ps.setLong(1, nextIndex);
                ps.setString(2, gameMode);
                if (ps.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "grid_state (game_mode, next_spiral_index) VALUES (?, ?)")) {
                        ins.setString(1, gameMode);
                        ins.setLong(2, nextIndex);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public record SlotAllocationState(long nextIndex, List<RecycledSlotEntry> recycled, List<Long> occupied) {}

    public SlotAllocationState loadSlotAllocationStateSync(String gameMode) throws SQLException {
        return auxiliaryOps.loadSlotAllocationStateSync(gameMode);
    }

    public void cancelPendingDirtyWrite(UUID islandId) {
        dirtyIslandChunks.remove(islandId);
    }

    public CompletableFuture<Void> saveIslandWorldState(IslandImpl island, IslandStatus status) {
        byte[] dirty = island.dirtyChunks().serialize();
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET status = ?, dirty_chunks_blob = ? WHERE id = ?")) {
                ps.setString(1, status.name());
                ps.setBytes(2, dirty);
                ps.setString(3, island.id().toString());
                if (ps.executeUpdate() != 1) {
                    throw new SQLException("Missing island " + island.id());
                }
            }
        });
    }

    public CompletableFuture<Void> clearPendingSlotData(String gameMode, long spiralIndex) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE " + prefix
                    + "recycled_slots SET pending_clear_blob = ?, dirty_biomes_worlds = NULL"
                    + " WHERE game_mode = ? AND spiral_index = ?")) {
                ps.setBytes(1, new byte[0]);
                ps.setString(2, gameMode);
                ps.setLong(3, spiralIndex);
                if (ps.executeUpdate() != 1) {
                    throw new SQLException("Missing recycled slot " + gameMode + "/" + spiralIndex);
                }
            }
        });
    }

    public CompletableFuture<Void> insertIsland(IslandImpl island, long nextSpiralIndex, boolean wasRecycled) {
        return insertIsland(island, nextSpiralIndex, wasRecycled, Map.of());
    }

    public CompletableFuture<Void> insertIsland(IslandImpl island, long nextSpiralIndex, boolean wasRecycled,
                                                Map<String, String> creationMeta) {
        return executeAsync(conn -> {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO " + prefix + "islands ("
                                + "id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                                + "spacing_chunks, size_chunks, max_size_chunks, owner_uuid, status, created_at, homes_blob, "
                                + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, island.id().toString());
                    ps.setString(2, island.gameModeId());
                    ps.setString(3, island.geometry().primaryWorld());
                    ps.setLong(4, island.spiralIndex());
                    ps.setInt(5, island.geometry().gridX());
                    ps.setInt(6, island.geometry().gridZ());
                    ps.setInt(7, island.geometry().centerX());
                    ps.setInt(8, island.geometry().centerY());
                    ps.setInt(9, island.geometry().centerZ());
                    ps.setInt(10, island.geometry().spacingChunks());
                    ps.setInt(11, island.geometry().sizeChunks());
                    ps.setInt(12, island.geometry().maxSizeChunks());
                    ps.setString(13, island.owner().toString());
                    ps.setString(14, island.identity().status().name());
                    ps.setLong(15, island.identity().createdAt().toEpochMilli());
                    ps.setBytes(16, HomesCodec.encode(island.geometry().homes()));
                    setNullableUuid(ps, 17, island.guestLinkedTemplateId());
                    ps.setBytes(18, island.guestOverrideBits().toBytes());
                    setNullableUuid(ps, 19, island.settingLinkedTemplateId());
                    ps.setBytes(20, island.settingOverrideBits().toBytes());
                    ps.setBytes(21, island.dirtyChunks().serialize());
                    ps.executeUpdate();
                }

                for (IslandRole role : island.membership().roles()) {
                    upsertRoleInternal(conn, island.id(), role,
                            island.roleOverrideBitsMap().getOrDefault(role.id(), TriStateBitSet.EMPTY));
                }

                if (!creationMeta.isEmpty()) {
                    try (PreparedStatement meta = conn.prepareStatement("INSERT INTO " + prefix
                            + "island_meta (island_id, meta_key, payload) VALUES (?, ?, ?)")) {
                        var windows = creationMeta.entrySet().stream().gather(java.util.stream.Gatherers.windowFixed(256)).iterator();
                        while (windows.hasNext()) {
                            for (var entry : windows.next()) {
                                meta.setString(1, island.id().toString());
                                meta.setString(2, entry.getKey());
                                meta.setString(3, entry.getValue());
                                meta.addBatch();
                            }
                            meta.executeBatch();
                        }
                    }
                }
                if (wasRecycled) {
                    try (PreparedStatement del = conn.prepareStatement(
                            "DELETE FROM " + prefix + "recycled_slots WHERE game_mode = ? AND spiral_index = ?")) {
                        del.setString(1, island.gameModeId());
                        del.setLong(2, island.spiralIndex());
                        del.executeUpdate();
                    }
                }
                {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE " + prefix + "grid_state SET next_spiral_index = CASE WHEN next_spiral_index < ?"
                                    + " THEN ? ELSE next_spiral_index END WHERE game_mode = ?")) {
                        upd.setLong(1, nextSpiralIndex);
                        upd.setLong(2, nextSpiralIndex);
                        upd.setString(3, island.gameModeId());
                        if (upd.executeUpdate() == 0) {
                            try (PreparedStatement ins = conn.prepareStatement(
                                    "INSERT INTO " + prefix + "grid_state (game_mode, next_spiral_index) VALUES (?, ?)")) {
                                ins.setString(1, island.gameModeId());
                                ins.setLong(2, nextSpiralIndex);
                                ins.executeUpdate();
                            }
                        }
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        });
    }

    public CompletableFuture<Void> updateIslandStatus(UUID islandId, IslandStatus status) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET status = ? WHERE id = ?")) {
                ps.setString(1, status.name());
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> deleteIslandCompletely(IslandImpl island, PendingSlotClear pending) {
        return executeAsync(conn -> {
            conn.setAutoCommit(false);
            try {
                String idStr = island.id().toString();
                for (String tbl : List.of("island_roles", "island_members", "island_bans", "island_coops", "island_meta")) {
                    try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + tbl + " WHERE island_id = ?")) {
                        ps.setString(1, idStr);
                        ps.executeUpdate();
                    }
                }
                int deleted;
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + "islands WHERE id = ?")) {
                    ps.setString(1, idStr);
                    deleted = ps.executeUpdate();
                }
                if (deleted != 1) {
                    throw new SQLException("Island is no longer eligible for deletion: " + island.id());
                }
                if (island.spiralIndex() >= 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "recycled_slots"
                                    + " (game_mode, spiral_index, pending_clear_blob, dirty_biomes_worlds, recycled_at)"
                                    + " VALUES (?, ?, ?, ?, ?)")) {
                        ins.setString(1, island.gameModeId());
                        ins.setLong(2, island.spiralIndex());
                        ins.setBytes(3, pending.dirtyChunksBlob());
                        ins.setString(4, pending.dirtyBiomeWorlds().isEmpty() ? null
                                : String.join("\n", pending.dirtyBiomeWorlds()));
                        ins.setLong(5, System.currentTimeMillis());
                        ins.executeUpdate();
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        });
    }

    public CompletableFuture<Void> updateHomes(UUID islandId, Map<String, IslandPoint> homes) {
        byte[] blob = HomesCodec.encode(homes);
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET homes_blob = ? WHERE id = ?")) {
                ps.setBytes(1, blob);
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> updateSizeChunks(UUID islandId, int size) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET size_chunks = ? WHERE id = ?")) {
                ps.setInt(1, size);
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> updateSizes(UUID islandId, int size, int maxSizeChunks) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET size_chunks = ?, max_size_chunks = ? WHERE id = ?")) {
                ps.setInt(1, size);
                ps.setInt(2, maxSizeChunks);
                ps.setString(3, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> updateOwner(UUID islandId, UUID newOwner) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET owner_uuid = ? WHERE id = ?")) {
                ps.setString(1, newOwner.toString());
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveRole(UUID islandId, IslandRole role, TriStateBitSet overrideBits) {
        return executeAsync(conn -> upsertRoleInternal(conn, islandId, role, overrideBits));
    }

    public CompletableFuture<Void> deleteRole(UUID islandId, UUID roleId) {
        return executeAsync(conn -> {
            try (PreparedStatement updMembers = conn.prepareStatement(
                    "UPDATE " + prefix + "island_members SET role_id = NULL WHERE island_id = ? AND role_id = ?")) {
                updMembers.setString(1, islandId.toString());
                updMembers.setString(2, roleId.toString());
                updMembers.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "island_roles WHERE id = ? AND island_id = ?")) {
                ps.setString(1, roleId.toString());
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> upsertMember(UUID islandId, IslandMember member, TriStateBitSet overrideBits) {
        return executeAsync(conn -> upsertMemberInternal(conn, islandId, member, overrideBits));
    }

    public CompletableFuture<Void> deleteMember(UUID islandId, UUID playerId) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "island_members WHERE island_id = ? AND player_uuid = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, playerId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> addBan(UUID islandId, UUID playerId) {
        long now = System.currentTimeMillis();
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT 1 FROM " + prefix + "island_bans WHERE island_id = ? AND player_uuid = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, playerId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return;
                    }
                }
            }
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT INTO " + prefix + "island_bans (island_id, player_uuid, banned_at) VALUES (?, ?, ?)")) {
                ins.setString(1, islandId.toString());
                ins.setString(2, playerId.toString());
                ins.setLong(3, now);
                ins.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> removeBan(UUID islandId, UUID playerId) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "island_bans WHERE island_id = ? AND player_uuid = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, playerId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> upsertTemplate(PermissionTemplateImpl tpl) {
        byte[] bits = tpl.bitSet().toBytes();
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "permission_templates SET template_key = ?, display_name = ?, scope = ?, "
                            + "source = ?, owner_uuid = ?, entries_bits = ? WHERE id = ?")) {
                ps.setString(1, tpl.key());
                ps.setString(2, tpl.displayName());
                ps.setString(3, tpl.scope().name());
                ps.setString(4, tpl.source().name());
                setNullableUuid(ps, 5, tpl.ownerId());
                ps.setBytes(6, bits);
                ps.setString(7, tpl.id().toString());
                if (ps.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "permission_templates "
                                    + "(id, template_key, display_name, scope, source, owner_uuid, entries_bits) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setString(1, tpl.id().toString());
                        ins.setString(2, tpl.key());
                        ins.setString(3, tpl.displayName());
                        ins.setString(4, tpl.scope().name());
                        ins.setString(5, tpl.source().name());
                        setNullableUuid(ins, 6, tpl.ownerId());
                        ins.setBytes(7, bits);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<Void> deleteTemplate(UUID templateId) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "permission_templates WHERE id = ?")) {
                ps.setString(1, templateId.toString());
                ps.executeUpdate();
            }
        });
    }

    public void queueFlagWrite(IslandImpl island) {
        dirtyIslandFlags.put(island.id(), island);
    }

    public void queueRolesWrite(IslandImpl island) {
        dirtyRoles.put(island.id(), island);
    }

    public void queueDirtyChunksWrite(IslandImpl island) {
        dirtyIslandChunks.put(island.id(), island);
    }

    public void queueMetaChange(IslandImpl.IslandMetaChange change) {
        MetaKey mk = new MetaKey(change.islandId(), change.key());
        if (change.value() == null) {
            dirtyMetaUpserts.remove(mk);
            dirtyMetaDeletes.put(mk, Boolean.TRUE);
        } else {
            dirtyMetaDeletes.remove(mk);
            dirtyMetaUpserts.put(mk, change.value());
        }
    }

    public CompletableFuture<Void> flushWriteBehindAsync() {
        return executeAsync(this::flushWriteBehindSync)
                .thenCompose(v -> playerMetaStore.hasPendingWrites()
                        ? playerMetaStore.flushAsync(dbExecutor).thenApply(c -> null)
                        : CompletableFuture.completedFuture(null));
    }

    public void flushAllSync() {
        CompletableFuture<Void> future = flushWriteBehindAsync();
        future.join();
    }

    private void flushWriteBehindSync(Connection conn) throws SQLException {
        if (dirtyIslandFlags.isEmpty() && dirtyIslandChunks.isEmpty()
                && dirtyRoles.isEmpty() && dirtyMetaUpserts.isEmpty() && dirtyMetaDeletes.isEmpty()) {
            return;
        }
        conn.setAutoCommit(false);
        try {
            if (!dirtyIslandFlags.isEmpty()) {
                List<IslandImpl> batch = drainValues(dirtyIslandFlags);
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE " + prefix + "islands SET guest_template_id = ?, guest_bits = ?, "
                                + "setting_template_id = ?, setting_bits = ? WHERE id = ?")) {
                    var windows = batch.stream().gather(java.util.stream.Gatherers.windowFixed(256)).iterator();
                    while (windows.hasNext()) {
                        for (IslandImpl isl : windows.next()) {
                            setNullableUuid(ps, 1, isl.guestLinkedTemplateId());
                            ps.setBytes(2, isl.guestOverrideBits().toBytes());
                            setNullableUuid(ps, 3, isl.settingLinkedTemplateId());
                            ps.setBytes(4, isl.settingOverrideBits().toBytes());
                            ps.setString(5, isl.id().toString());
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }
                for (IslandImpl isl : batch) {
                    for (IslandMember member : isl.membership().members()) {
                        upsertMemberInternal(conn, isl.id(), member,
                                isl.memberOverrideBitsMap().getOrDefault(member.playerId(), TriStateBitSet.EMPTY));
                    }
                }
            }

            if (!dirtyRoles.isEmpty()) {
                List<IslandImpl> batch = drainValues(dirtyRoles);
                for (IslandImpl isl : batch) {
                    for (IslandRole role : isl.membership().roles()) {
                        upsertRoleInternal(conn, isl.id(), role,
                                isl.roleOverrideBitsMap().getOrDefault(role.id(), TriStateBitSet.EMPTY));
                    }
                }
            }

            if (!dirtyIslandChunks.isEmpty()) {
                List<IslandImpl> batch = drainValues(dirtyIslandChunks);
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE " + prefix + "islands SET dirty_chunks_blob = ? WHERE id = ?")) {
                    var windows = batch.stream().gather(java.util.stream.Gatherers.windowFixed(256)).iterator();
                    while (windows.hasNext()) {
                        for (IslandImpl isl : windows.next()) {
                            ps.setBytes(1, isl.dirtyChunks().serialize());
                            ps.setString(2, isl.id().toString());
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }
            }

            if (!dirtyMetaDeletes.isEmpty()) {
                List<MetaKey> keys = new ArrayList<>();
                for (MetaKey mk : List.copyOf(dirtyMetaDeletes.keySet())) {
                    if (dirtyMetaDeletes.remove(mk) != null) {
                        keys.add(mk);
                    }
                }
                if (!keys.isEmpty()) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM " + prefix + "island_meta WHERE island_id = ? AND meta_key = ?")) {
                        var windows = keys.stream().gather(java.util.stream.Gatherers.windowFixed(256)).iterator();
                        while (windows.hasNext()) {
                            for (MetaKey mk : windows.next()) {
                                ps.setString(1, mk.islandId().toString());
                                ps.setString(2, mk.key());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                }
            }

            if (!dirtyMetaUpserts.isEmpty()) {
                Map<MetaKey, String> snapshot = new HashMap<>();
                for (MetaKey mk : List.copyOf(dirtyMetaUpserts.keySet())) {
                    String val = dirtyMetaUpserts.remove(mk);
                    if (val != null) {
                        snapshot.put(mk, val);
                    }
                }
                if (!snapshot.isEmpty()) {
                    String upsertSql = dialect.upsertSql(
                            prefix + "island_meta",
                            List.of("island_id", "meta_key", "payload"),
                            List.of("island_id", "meta_key"),
                            List.of("payload")
                    );
                    try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                        var windows = snapshot.entrySet().stream().gather(java.util.stream.Gatherers.windowFixed(256)).iterator();
                        while (windows.hasNext()) {
                            for (Map.Entry<MetaKey, String> e : windows.next()) {
                                ps.setString(1, e.getKey().islandId().toString());
                                ps.setString(2, e.getKey().key());
                                ps.setString(3, e.getValue());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                }
            }
            conn.commit();
        } catch (SQLException ex) {
            conn.rollback();
            throw ex;
        } finally {
            conn.setAutoCommit(true);
        }
    }

    private void upsertRoleInternal(Connection conn, UUID islandId, IslandRole role, TriStateBitSet overrideBits) throws SQLException {
        byte[] bits = overrideBits.toBytes();
        try (PreparedStatement upd = conn.prepareStatement(
                "UPDATE " + prefix + "island_roles SET name = ?, priority = ?, linked_template_id = ?, override_bits = ? "
                        + "WHERE id = ? AND island_id = ?")) {
            upd.setString(1, role.name());
            upd.setInt(2, role.priority());
            setNullableUuid(upd, 3, role.linkedTemplateId());
            upd.setBytes(4, bits);
            upd.setString(5, role.id().toString());
            upd.setString(6, islandId.toString());
            if (upd.executeUpdate() == 0) {
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO " + prefix + "island_roles (id, island_id, name, priority, linked_template_id, override_bits) "
                                + "VALUES (?, ?, ?, ?, ?, ?)")) {
                    ins.setString(1, role.id().toString());
                    ins.setString(2, islandId.toString());
                    ins.setString(3, role.name());
                    ins.setInt(4, role.priority());
                    setNullableUuid(ins, 5, role.linkedTemplateId());
                    ins.setBytes(6, bits);
                    ins.executeUpdate();
                }
            }
        }
    }

    private void upsertMemberInternal(Connection conn, UUID islandId, IslandMember member, TriStateBitSet overrideBits) throws SQLException {
        byte[] bits = overrideBits.toBytes();
        try (PreparedStatement upd = conn.prepareStatement(
                "UPDATE " + prefix + "island_members SET role_id = ?, override_bits = ? "
                        + "WHERE island_id = ? AND player_uuid = ?")) {
            setNullableUuid(upd, 1, member.roleId());
            upd.setBytes(2, bits);
            upd.setString(3, islandId.toString());
            upd.setString(4, member.playerId().toString());
            if (upd.executeUpdate() == 0) {
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO " + prefix + "island_members (island_id, player_uuid, role_id, override_bits, joined_at) "
                                + "VALUES (?, ?, ?, ?, ?)")) {
                    ins.setString(1, islandId.toString());
                    ins.setString(2, member.playerId().toString());
                    setNullableUuid(ins, 3, member.roleId());
                    ins.setBytes(4, bits);
                    ins.setLong(5, member.joinedAt().toEpochMilli());
                    ins.executeUpdate();
                }
            }
        }
    }

    public record PendingPlayerAction(UUID playerId, String action, @Nullable UUID islandId, long createdAt) {
    }

    public CompletableFuture<Void> recordPendingPlayerAction(UUID playerId, String action, @Nullable UUID islandId) {
        return auxiliaryOps.recordPendingPlayerAction(playerId, action, islandId);
    }

    public CompletableFuture<@Nullable PendingPlayerAction> consumePendingPlayerAction(UUID playerId) {
        return auxiliaryOps.consumePendingPlayerAction(playerId);
    }

    public CompletableFuture<Optional<String>> getSystemMeta(String key) {
        return auxiliaryOps.getSystemMeta(key);
    }

    public CompletableFuture<Void> setSystemMeta(String key, @Nullable String payload) {
        return auxiliaryOps.setSystemMeta(key, payload);
    }

    public CompletableFuture<Void> recordPendingPlayerClear(UUID playerId, CoreConfig.ClearPolicy policy) {
        return auxiliaryOps.recordPendingPlayerClear(playerId, policy);
    }

    public CompletableFuture<@Nullable PendingPlayerClear> consumePendingPlayerClear(UUID playerId) {
        return auxiliaryOps.consumePendingPlayerClear(playerId);
    }

    public CompletableFuture<Void> upsertPlayerProfile(PlayerProfile profile) {
        return auxiliaryOps.upsertPlayerProfile(profile);
    }

    public CompletableFuture<Void> updateIslandIdentityMeta(
            UUID islandId,
            @Nullable String name,
            @Nullable String description,
            @Nullable Instant lastActiveAt,
            @Nullable Instant deletedAt
    ) {
        return auxiliaryOps.updateIslandIdentityMeta(islandId, name, description, lastActiveAt, deletedAt);
    }

    public CompletableFuture<Void> upsertCoop(UUID islandId, IslandCoop coop) {
        return auxiliaryOps.upsertCoop(islandId, coop);
    }

    public CompletableFuture<Void> deleteCoop(UUID islandId, UUID playerId) {
        return auxiliaryOps.deleteCoop(islandId, playerId);
    }

    public CompletableFuture<Void> clearCoops(UUID islandId) {
        return auxiliaryOps.clearCoops(islandId);
    }

    public CompletableFuture<Void> saveCrossServerTeleport(UUID playerId, IslandPoint point) {
        return auxiliaryOps.saveCrossServerTeleport(playerId, point);
    }

    public CompletableFuture<@Nullable IslandPoint> consumeCrossServerTeleport(UUID playerId) {
        return auxiliaryOps.consumeCrossServerTeleport(playerId);
    }

    public @Nullable IslandImpl loadSingleIslandSync(UUID islandId, PermissionRegistryImpl registry) throws SQLException {
        return auxiliaryOps.loadSingleIslandSync(islandId, registry);
    }

    private static <V> List<V> drainValues(Map<UUID, V> map) {
        List<V> out = new ArrayList<>(map.size());
        for (UUID k : List.copyOf(map.keySet())) {
            V val = map.remove(k);
            if (val != null) {
                out.add(val);
            }
        }
        return out;
    }

    static void setNullableUuid(PreparedStatement ps, int index, @Nullable UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value.toString());
        }
    }

    public record PoolStats(
            String dialect,
            String tablePrefix,
            int activeConnections,
            int idleConnections,
            int totalConnections,
            int threadsAwaitingConnection,
            int pendingFlagWrites,
            int pendingChunkWrites,
            int pendingRoleWrites,
            int pendingMetaWrites
    ) {
    }

    public PoolStats poolStats() {
        int active = -1;
        int idle = -1;
        int total = -1;
        int awaiting = -1;
        try {
            if (database.dataSource() instanceof com.zaxxer.hikari.HikariDataSource ds) {
                var mx = ds.getHikariPoolMXBean();
                if (mx != null) {
                    active = mx.getActiveConnections();
                    idle = mx.getIdleConnections();
                    total = mx.getTotalConnections();
                    awaiting = mx.getThreadsAwaitingConnection();
                }
            }
        } catch (Throwable ignored) {
        }
        return new PoolStats(
                dialect.name(),
                prefix,
                active,
                idle,
                total,
                awaiting,
                dirtyIslandFlags.size(),
                dirtyIslandChunks.size(),
                dirtyRoles.size(),
                dirtyMetaUpserts.size() + dirtyMetaDeletes.size()
        );
    }

    @Override
    public void close() {
        try {
            flushAllSync();
        } catch (Throwable ignored) {
        }
        if (ownedSqliteExecutor != null) {
            ownedSqliteExecutor.shutdownAndAwait(10_000L);
        }
        database.close();
    }
}
