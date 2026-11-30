package com.aether.sky.core.storage;
import com.aether.config.core.AetherDataLayout;

import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
            Map<String, List<Long>> recycledSlots,
            List<LoadedTemplate> templates,
            List<IslandImpl> islands,
            Map<String, String> systemMeta,
            List<PlayerProfile> players,
            List<IslandImpl> softDeletedIslands
    ) {
        public HydratedData(
                List<PermissionRegistryImpl.RegistryEntry> registryEntries,
                Map<String, Long> gridNextIndices,
                Map<String, List<Long>> recycledSlots,
                List<LoadedTemplate> templates,
                List<IslandImpl> islands
        ) {
            this(registryEntries, gridNextIndices, recycledSlots, templates, islands, Map.of(), List.of(), List.of());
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

    private final SqlDialect dialect;
    private final String prefix;
    private final HikariDataSource dataSource;
    private final Executor dbExecutor;
    private final @Nullable ExecutorService ownedSqliteExecutor;

    // Coalesced write-behind buffers
    private final Map<UUID, IslandImpl> dirtyIslandFlags = new ConcurrentHashMap<>();
    private final Map<UUID, IslandImpl> dirtyIslandChunks = new ConcurrentHashMap<>();
    private final Map<UUID, IslandImpl> dirtyRoles = new ConcurrentHashMap<>();
    private final Map<MetaKey, String> dirtyMetaUpserts = new ConcurrentHashMap<>();
    private final Map<MetaKey, Boolean> dirtyMetaDeletes = new ConcurrentHashMap<>();

    public HikariStorageEngine(
            CoreConfig.DatabaseSection cfg,
            Path pluginDataFolder,
            Executor sharedIoExecutor
    ) throws Exception {
        this.dialect = SqlDialect.from(cfg.type());
        this.prefix = cfg.tablePrefix() != null ? cfg.tablePrefix() : "aethersky_";

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("AetherSky-DB");
        if (dialect == SqlDialect.SQLITE) {
            Files.createDirectories(pluginDataFolder);
            Path dbPath = AetherDataLayout.of(pluginDataFolder).sqliteFile(cfg.database() + ".db").toAbsolutePath().normalize();
            try { java.nio.file.Files.createDirectories(dbPath.getParent()); } catch (java.io.IOException ignored) {}
            hikari.setJdbcUrl("jdbc:sqlite:" + dbPath);
            hikari.setMaximumPoolSize(1);
            hikari.setMinimumIdle(1);
            hikari.setConnectionInitSql("PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA foreign_keys=ON;");
            this.ownedSqliteExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "AetherSky-SQLite-Writer");
                t.setDaemon(true);
                return t;
            });
            this.dbExecutor = ownedSqliteExecutor;
        } else {
            String scheme = switch (dialect) {
                case MYSQL -> "mysql";
                case MARIADB -> "mariadb";
                case POSTGRESQL -> "postgresql";
                default -> "mysql";
            };
            hikari.setJdbcUrl("jdbc:" + scheme + "://" + cfg.host() + ":" + cfg.port() + "/" + cfg.database());
            hikari.setUsername(cfg.username());
            hikari.setPassword(cfg.password());
            hikari.setMaximumPoolSize(Math.max(2, cfg.maxPoolSize()));
            this.ownedSqliteExecutor = null;
            this.dbExecutor = sharedIoExecutor;
        }
        hikari.setConnectionTimeout(15_000L);
        this.dataSource = new HikariDataSource(hikari);

        try (Connection conn = dataSource.getConnection()) {
            SchemaMigrator.migrate(conn, dialect, prefix);
        }
    }

    @Override
    public boolean isSqlite() {
        return dialect == SqlDialect.SQLITE;
    }

    @Override
    public String tablePrefix() {
        return prefix;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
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
        try (Connection conn = getConnection()) {
            List<PermissionRegistryImpl.RegistryEntry> regEntries = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT id, kind, key_str FROM " + prefix + "permission_registry");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    regEntries.add(new PermissionRegistryImpl.RegistryEntry(
                            rs.getInt(1),
                            PermissionRegistryImpl.Kind.valueOf(rs.getString(2)),
                            rs.getString(3)
                    ));
                }
            }
            registry.loadPersistedIds(regEntries);

            Map<String, Long> gridNext = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT game_mode, next_spiral_index FROM " + prefix + "grid_state");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    gridNext.put(rs.getString(1), rs.getLong(2));
                }
            }

            Map<String, List<Long>> recycled = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT game_mode, spiral_index FROM " + prefix + "recycled_slots");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    recycled.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getLong(2));
                }
            }

            List<LoadedTemplate> templates = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, template_key, display_name, scope, source, owner_uuid, entries_bits FROM " + prefix + "permission_templates");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String ownerStr = rs.getString(6);
                    templates.add(new LoadedTemplate(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getString(3),
                            TemplateScope.valueOf(rs.getString(4)),
                            TemplateSource.valueOf(rs.getString(5)),
                            ownerStr != null ? UUID.fromString(ownerStr) : null,
                            TriStateBitSet.fromBytes(rs.getBytes(7))
                    ));
                }
            }

            Map<UUID, IslandImpl> islandMap = new LinkedHashMap<>();
            Map<UUID, IslandImpl> softDeletedMap = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                            + "spacing, protection_radius, max_radius, owner_uuid, status, created_at, homes_blob, "
                            + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                            + "name, description, last_active_at, deleted_at "
                            + "FROM " + prefix + "islands WHERE status <> 'DELETED'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID id = UUID.fromString(rs.getString(1));
                    IslandStatus st = IslandStatus.valueOf(rs.getString(14));
                    IslandImpl island = new IslandImpl(
                            id,
                            rs.getString(2),
                            Instant.ofEpochMilli(rs.getLong(15)),
                            st,
                            rs.getLong(4),
                            rs.getString(3),
                            rs.getInt(5),
                            rs.getInt(6),
                            rs.getInt(7),
                            rs.getInt(8),
                            rs.getInt(9),
                            rs.getInt(10),
                            rs.getInt(11),
                            rs.getInt(12),
                            UUID.fromString(rs.getString(13)),
                            registry
                    );
                    Map<String, IslandPoint> homes = HomesCodec.decode(rs.getBytes(16));
                    homes.forEach((k, v) -> island.geometry().putHome(k, v));

                    String guestTpl = rs.getString(17);
                    island.setGuestLinkedTemplateId(guestTpl != null ? UUID.fromString(guestTpl) : null);
                    island.setGuestOverrideBits(TriStateBitSet.fromBytes(rs.getBytes(18)));

                    String settingTpl = rs.getString(19);
                    island.setSettingLinkedTemplateId(settingTpl != null ? UUID.fromString(settingTpl) : null);
                    island.setSettingOverrideBits(TriStateBitSet.fromBytes(rs.getBytes(20)));

                    island.dirtyChunks().deserialize(rs.getBytes(21));
                    island.identity().setName(rs.getString(22));
                    island.identity().setDescription(rs.getString(23));
                    long lastAct = rs.getLong(24);
                    if (!rs.wasNull() && lastAct > 0) {
                        island.identity().setLastActiveAt(Instant.ofEpochMilli(lastAct));
                    }
                    long delAt = rs.getLong(25);
                    if (!rs.wasNull() && delAt > 0) {
                        island.identity().setDeletedAt(Instant.ofEpochMilli(delAt));
                    }
                    if (st == IslandStatus.SOFT_DELETED) {
                        softDeletedMap.put(id, island);
                    } else {
                        islandMap.put(id, island);
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, island_id, name, priority, linked_template_id, override_bits FROM " + prefix + "island_roles");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(2));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island == null) {
                        continue;
                    }
                    UUID roleId = UUID.fromString(rs.getString(1));
                    String tplStr = rs.getString(5);
                    UUID linkedTpl = tplStr != null ? UUID.fromString(tplStr) : null;
                    island.membership().putRole(new IslandRole(roleId, rs.getString(3), rs.getInt(4), linkedTpl));
                    island.roleOverrideBitsMap().put(roleId, TriStateBitSet.fromBytes(rs.getBytes(6)));
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT island_id, player_uuid, role_id, override_bits, joined_at FROM " + prefix + "island_members");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island == null) {
                        continue;
                    }
                    UUID playerId = UUID.fromString(rs.getString(2));
                    String roleStr = rs.getString(3);
                    island.membership().putMember(new IslandMember(
                            playerId,
                            roleStr != null ? UUID.fromString(roleStr) : null,
                            Instant.ofEpochMilli(rs.getLong(5))
                    ));
                    island.memberOverrideBitsMap().put(playerId, TriStateBitSet.fromBytes(rs.getBytes(4)));
                }
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT island_id, player_uuid FROM " + prefix + "island_bans");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island != null) {
                        island.membership().addBan(UUID.fromString(rs.getString(2)));
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT island_id, meta_key, payload FROM " + prefix + "island_meta");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island != null) {
                        island.meta().loadRaw(rs.getString(2), rs.getString(3));
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT island_id, warp_name, world_name, x, y, z, yaw, pitch, is_public, created_at FROM " + prefix + "island_warps");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island != null) {
                        IslandPoint pt = new IslandPoint(
                                rs.getString(3), rs.getDouble(4), rs.getDouble(5), rs.getDouble(6),
                                rs.getFloat(7), rs.getFloat(8));
                        island.putWarp(new IslandWarp(islandId, rs.getString(2), pt,
                                rs.getInt(9) != 0, Instant.ofEpochMilli(rs.getLong(10))));
                    }
                }
            }

            Map<String, String> sysMeta = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT meta_key, payload FROM " + prefix + "system_meta");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sysMeta.put(rs.getString(1), rs.getString(2));
                }
            }

            List<PlayerProfile> players = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT player_uuid, last_name, border_color, border_enabled, fly_enabled, ui_mode, locale, reset_count, last_seen FROM "
                            + prefix + "players");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BorderColor bc = BorderColor.BLUE;
                    try {
                        bc = BorderColor.valueOf(rs.getString(3));
                    } catch (IllegalArgumentException ignored) {
                    }
                    UiPreference ui = UiPreference.AUTO;
                    try {
                        ui = UiPreference.valueOf(rs.getString(6));
                    } catch (IllegalArgumentException ignored) {
                    }
                    players.add(new PlayerProfile(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            bc,
                            rs.getInt(4) != 0,
                            rs.getInt(5) != 0,
                            ui,
                            rs.getString(7),
                            rs.getInt(8),
                            Instant.ofEpochMilli(rs.getLong(9))
                    ));
                }
            }

            return new HydratedData(regEntries, gridNext, recycled, templates,
                    List.copyOf(islandMap.values()), Collections.unmodifiableMap(sysMeta),
                    List.copyOf(players), List.copyOf(softDeletedMap.values()));
        }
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

    public CompletableFuture<Void> addRecycledSlot(String gameMode, long spiralIndex) {
        return executeAsync(conn -> {
            try (PreparedStatement check = conn.prepareStatement(
                    "SELECT 1 FROM " + prefix + "recycled_slots WHERE game_mode = ? AND spiral_index = ?")) {
                check.setString(1, gameMode);
                check.setLong(2, spiralIndex);
                try (ResultSet rs = check.executeQuery()) {
                    if (rs.next()) {
                        return;
                    }
                }
            }
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT INTO " + prefix + "recycled_slots (game_mode, spiral_index) VALUES (?, ?)")) {
                ins.setString(1, gameMode);
                ins.setLong(2, spiralIndex);
                ins.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> removeRecycledSlot(String gameMode, long spiralIndex) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "recycled_slots WHERE game_mode = ? AND spiral_index = ?")) {
                ps.setString(1, gameMode);
                ps.setLong(2, spiralIndex);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> insertIsland(IslandImpl island, long nextSpiralIndex, boolean wasRecycled) {
        return executeAsync(conn -> {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO " + prefix + "islands ("
                                + "id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                                + "spacing, protection_radius, max_radius, owner_uuid, status, created_at, homes_blob, "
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
                    ps.setInt(10, island.geometry().spacing());
                    ps.setInt(11, island.geometry().protectionRadius());
                    ps.setInt(12, island.geometry().maxRadius());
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

                if (wasRecycled) {
                    try (PreparedStatement del = conn.prepareStatement(
                            "DELETE FROM " + prefix + "recycled_slots WHERE game_mode = ? AND spiral_index = ?")) {
                        del.setString(1, island.gameModeId());
                        del.setLong(2, island.spiralIndex());
                        del.executeUpdate();
                    }
                } else {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE " + prefix + "grid_state SET next_spiral_index = ? WHERE game_mode = ?")) {
                        upd.setLong(1, nextSpiralIndex);
                        upd.setString(2, island.gameModeId());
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

    public CompletableFuture<Void> deleteIslandCompletely(IslandImpl island, boolean recycleSlot) {
        return executeAsync(conn -> {
            conn.setAutoCommit(false);
            try {
                String idStr = island.id().toString();
                for (String tbl : List.of("island_roles", "island_members", "island_bans", "island_meta", "island_warps")) {
                    try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + tbl + " WHERE island_id = ?")) {
                        ps.setString(1, idStr);
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + "islands WHERE id = ?")) {
                    ps.setString(1, idStr);
                    ps.executeUpdate();
                }
                if (recycleSlot && island.spiralIndex() >= 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "recycled_slots (game_mode, spiral_index) VALUES (?, ?)")) {
                        ins.setString(1, island.gameModeId());
                        ins.setLong(2, island.spiralIndex());
                        ins.executeUpdate();
                    } catch (SQLException ignored) {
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

    public CompletableFuture<Void> updateProtectionRadius(UUID islandId, int radius) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET protection_radius = ? WHERE id = ?")) {
                ps.setInt(1, radius);
                ps.setString(2, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> updateRadii(UUID islandId, int radius, int maxRadius) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET protection_radius = ?, max_radius = ? WHERE id = ?")) {
                ps.setInt(1, radius);
                ps.setInt(2, maxRadius);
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
        return executeAsync(this::flushWriteBehindSync);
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
                    for (IslandImpl isl : batch) {
                        setNullableUuid(ps, 1, isl.guestLinkedTemplateId());
                        ps.setBytes(2, isl.guestOverrideBits().toBytes());
                        setNullableUuid(ps, 3, isl.settingLinkedTemplateId());
                        ps.setBytes(4, isl.settingOverrideBits().toBytes());
                        ps.setString(5, isl.id().toString());
                        ps.addBatch();
                    }
                    ps.executeBatch();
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
                    for (IslandImpl isl : batch) {
                        ps.setBytes(1, isl.dirtyChunks().serialize());
                        ps.setString(2, isl.id().toString());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }

            if (!dirtyMetaDeletes.isEmpty()) {
                List<MetaKey> keys = new ArrayList<>(dirtyMetaDeletes.keySet());
                for (MetaKey mk : keys) {
                    dirtyMetaDeletes.remove(mk);
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM " + prefix + "island_meta WHERE island_id = ? AND meta_key = ?")) {
                        ps.setString(1, mk.islandId().toString());
                        ps.setString(2, mk.key());
                        ps.executeUpdate();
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
                for (Map.Entry<MetaKey, String> e : snapshot.entrySet()) {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE " + prefix + "island_meta SET payload = ? WHERE island_id = ? AND meta_key = ?")) {
                        upd.setString(1, e.getValue());
                        upd.setString(2, e.getKey().islandId().toString());
                        upd.setString(3, e.getKey().key());
                        if (upd.executeUpdate() == 0) {
                            try (PreparedStatement ins = conn.prepareStatement(
                                    "INSERT INTO " + prefix + "island_meta (island_id, meta_key, payload) VALUES (?, ?, ?)")) {
                                ins.setString(1, e.getKey().islandId().toString());
                                ins.setString(2, e.getKey().key());
                                ins.setString(3, e.getValue());
                                ins.executeUpdate();
                            }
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
        long now = System.currentTimeMillis();
        return executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + prefix + "pending_player_actions SET action = ?, island_id = ?, created_at = ? "
                            + "WHERE player_uuid = ?")) {
                upd.setString(1, action);
                setNullableUuid(upd, 2, islandId);
                upd.setLong(3, now);
                upd.setString(4, playerId.toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "pending_player_actions (player_uuid, action, island_id, created_at) "
                                    + "VALUES (?, ?, ?, ?)")) {
                        ins.setString(1, playerId.toString());
                        ins.setString(2, action);
                        setNullableUuid(ins, 3, islandId);
                        ins.setLong(4, now);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<@Nullable PendingPlayerAction> consumePendingPlayerAction(UUID playerId) {
        return queryAsync(conn -> {
            PendingPlayerAction found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT action, island_id, created_at FROM " + prefix + "pending_player_actions WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        String rawIsland = rs.getString(2);
                        UUID islId = rawIsland != null && !rawIsland.isBlank() ? UUID.fromString(rawIsland) : null;
                        found = new PendingPlayerAction(playerId, rs.getString(1), islId, rs.getLong(3));
                    }
                }
            }
            if (found != null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + prefix + "pending_player_actions WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public CompletableFuture<Optional<String>> getSystemMeta(String key) {
        return queryAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT payload FROM " + prefix + "system_meta WHERE meta_key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<Void> setSystemMeta(String key, @Nullable String payload) {
        return executeAsync(conn -> {
            if (payload == null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + prefix + "system_meta WHERE meta_key = ?")) {
                    del.setString(1, key);
                    del.executeUpdate();
                }
                return;
            }
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + prefix + "system_meta SET payload = ? WHERE meta_key = ?")) {
                upd.setString(1, payload);
                upd.setString(2, key);
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "system_meta (meta_key, payload) VALUES (?, ?)")) {
                        ins.setString(1, key);
                        ins.setString(2, payload);
                        ins.executeUpdate();
                    }
                }
            }
        });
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

    public CompletableFuture<Void> recordPendingPlayerClear(UUID playerId, CoreConfig.ClearPolicy policy) {
        if (policy == null || !policy.hasAnyClear()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = System.currentTimeMillis();
        return executeAsync(conn -> {
            boolean inv = policy.clearInventory();
            boolean ec = policy.clearEnderChest();
            boolean exp = policy.clearExperience();
            boolean eff = policy.clearEffects();
            boolean hp = policy.resetHealth();
            boolean food = policy.resetHunger();

            boolean exists = false;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT clear_inv, clear_ec, clear_exp, clear_effects, clear_health, clear_hunger "
                            + "FROM " + prefix + "pending_player_clears WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        exists = true;
                        inv |= rs.getInt(1) != 0;
                        ec |= rs.getInt(2) != 0;
                        exp |= rs.getInt(3) != 0;
                        eff |= rs.getInt(4) != 0;
                        hp |= rs.getInt(5) != 0;
                        food |= rs.getInt(6) != 0;
                    }
                }
            }

            if (exists) {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE " + prefix + "pending_player_clears "
                                + "SET clear_inv = ?, clear_ec = ?, clear_exp = ?, clear_effects = ?, "
                                + "clear_health = ?, clear_hunger = ?, created_at = ? WHERE player_uuid = ?")) {
                    upd.setInt(1, inv ? 1 : 0);
                    upd.setInt(2, ec ? 1 : 0);
                    upd.setInt(3, exp ? 1 : 0);
                    upd.setInt(4, eff ? 1 : 0);
                    upd.setInt(5, hp ? 1 : 0);
                    upd.setInt(6, food ? 1 : 0);
                    upd.setLong(7, now);
                    upd.setString(8, playerId.toString());
                    upd.executeUpdate();
                }
            } else {
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO " + prefix + "pending_player_clears "
                                + "(player_uuid, clear_inv, clear_ec, clear_exp, clear_effects, clear_health, clear_hunger, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ins.setString(1, playerId.toString());
                    ins.setInt(2, inv ? 1 : 0);
                    ins.setInt(3, ec ? 1 : 0);
                    ins.setInt(4, exp ? 1 : 0);
                    ins.setInt(5, eff ? 1 : 0);
                    ins.setInt(6, hp ? 1 : 0);
                    ins.setInt(7, food ? 1 : 0);
                    ins.setLong(8, now);
                    ins.executeUpdate();
                }
            }
        });
    }

    public CompletableFuture<@Nullable PendingPlayerClear> consumePendingPlayerClear(UUID playerId) {
        return queryAsync(conn -> {
            PendingPlayerClear found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT clear_inv, clear_ec, clear_exp, clear_effects, clear_health, clear_hunger, created_at "
                            + "FROM " + prefix + "pending_player_clears WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        found = new PendingPlayerClear(
                                playerId,
                                rs.getInt(1) != 0,
                                rs.getInt(2) != 0,
                                rs.getInt(3) != 0,
                                rs.getInt(4) != 0,
                                rs.getInt(5) != 0,
                                rs.getInt(6) != 0,
                                rs.getLong(7)
                        );
                    }
                }
            }
            if (found != null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + prefix + "pending_player_clears WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public CompletableFuture<Void> upsertPlayerProfile(PlayerProfile profile) {
        return executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + prefix + "players SET last_name = ?, border_color = ?, border_enabled = ?, "
                            + "fly_enabled = ?, ui_mode = ?, locale = ?, reset_count = ?, last_seen = ? "
                            + "WHERE player_uuid = ?")) {
                upd.setString(1, profile.lastName());
                upd.setString(2, profile.borderColor().name());
                upd.setInt(3, profile.borderEnabled() ? 1 : 0);
                upd.setInt(4, profile.flyEnabled() ? 1 : 0);
                upd.setString(5, profile.uiPreference().name());
                upd.setString(6, profile.preferredLocale());
                upd.setInt(7, profile.resetCount());
                upd.setLong(8, profile.lastSeen().toEpochMilli());
                upd.setString(9, profile.playerId().toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "players "
                                    + "(player_uuid, last_name, border_color, border_enabled, fly_enabled, ui_mode, locale, reset_count, last_seen) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setString(1, profile.playerId().toString());
                        ins.setString(2, profile.lastName());
                        ins.setString(3, profile.borderColor().name());
                        ins.setInt(4, profile.borderEnabled() ? 1 : 0);
                        ins.setInt(5, profile.flyEnabled() ? 1 : 0);
                        ins.setString(6, profile.uiPreference().name());
                        ins.setString(7, profile.preferredLocale());
                        ins.setInt(8, profile.resetCount());
                        ins.setLong(9, profile.lastSeen().toEpochMilli());
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<Void> updateIslandIdentityMeta(
            UUID islandId,
            @Nullable String name,
            @Nullable String description,
            @Nullable Instant lastActiveAt,
            @Nullable Instant deletedAt
    ) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + prefix + "islands SET name = ?, description = ?, last_active_at = ?, deleted_at = ? WHERE id = ?")) {
                ps.setString(1, name);
                ps.setString(2, description);
                if (lastActiveAt != null) {
                    ps.setLong(3, lastActiveAt.toEpochMilli());
                } else {
                    ps.setNull(3, Types.BIGINT);
                }
                if (deletedAt != null) {
                    ps.setLong(4, deletedAt.toEpochMilli());
                } else {
                    ps.setNull(4, Types.BIGINT);
                }
                ps.setString(5, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> upsertWarp(IslandWarp warp) {
        return executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + prefix + "island_warps SET world_name = ?, x = ?, y = ?, z = ?, yaw = ?, pitch = ?, is_public = ? "
                            + "WHERE island_id = ? AND warp_name = ?")) {
                upd.setString(1, warp.location().worldName());
                upd.setDouble(2, warp.location().x());
                upd.setDouble(3, warp.location().y());
                upd.setDouble(4, warp.location().z());
                upd.setFloat(5, warp.location().yaw());
                upd.setFloat(6, warp.location().pitch());
                upd.setInt(7, warp.isPublic() ? 1 : 0);
                upd.setString(8, warp.islandId().toString());
                upd.setString(9, warp.name());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "island_warps "
                                    + "(island_id, warp_name, world_name, x, y, z, yaw, pitch, is_public, created_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setString(1, warp.islandId().toString());
                        ins.setString(2, warp.name());
                        ins.setString(3, warp.location().worldName());
                        ins.setDouble(4, warp.location().x());
                        ins.setDouble(5, warp.location().y());
                        ins.setDouble(6, warp.location().z());
                        ins.setFloat(7, warp.location().yaw());
                        ins.setFloat(8, warp.location().pitch());
                        ins.setInt(9, warp.isPublic() ? 1 : 0);
                        ins.setLong(10, warp.createdAt().toEpochMilli());
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<Void> deleteWarp(UUID islandId, String warpName) {
        return executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + prefix + "island_warps WHERE island_id = ? AND warp_name = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, warpName);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveCrossServerTeleport(UUID playerId, IslandPoint point) {
        long now = System.currentTimeMillis();
        return executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + prefix + "cross_server_tp SET world_name = ?, x = ?, y = ?, z = ?, yaw = ?, pitch = ?, created_at = ? "
                            + "WHERE player_uuid = ?")) {
                upd.setString(1, point.worldName());
                upd.setDouble(2, point.x());
                upd.setDouble(3, point.y());
                upd.setDouble(4, point.z());
                upd.setFloat(5, point.yaw());
                upd.setFloat(6, point.pitch());
                upd.setLong(7, now);
                upd.setString(8, playerId.toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + prefix + "cross_server_tp "
                                    + "(player_uuid, world_name, x, y, z, yaw, pitch, created_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setString(1, playerId.toString());
                        ins.setString(2, point.worldName());
                        ins.setDouble(3, point.x());
                        ins.setDouble(4, point.y());
                        ins.setDouble(5, point.z());
                        ins.setFloat(6, point.yaw());
                        ins.setFloat(7, point.pitch());
                        ins.setLong(8, now);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<@Nullable IslandPoint> consumeCrossServerTeleport(UUID playerId) {
        return queryAsync(conn -> {
            IslandPoint found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT world_name, x, y, z, yaw, pitch FROM " + prefix + "cross_server_tp WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        found = new IslandPoint(
                                rs.getString(1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4),
                                rs.getFloat(5), rs.getFloat(6));
                    }
                }
            }
            if (found != null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + prefix + "cross_server_tp WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public @Nullable IslandImpl loadSingleIslandSync(UUID islandId, PermissionRegistryImpl registry) throws SQLException {
        try (Connection conn = getConnection()) {
            IslandImpl island = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                            + "spacing, protection_radius, max_radius, owner_uuid, status, created_at, homes_blob, "
                            + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                            + "name, description, last_active_at, deleted_at "
                            + "FROM " + prefix + "islands WHERE id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    island = new IslandImpl(
                            islandId, rs.getString(2), Instant.ofEpochMilli(rs.getLong(15)),
                            IslandStatus.valueOf(rs.getString(14)), rs.getLong(4), rs.getString(3),
                            rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9),
                            rs.getInt(10), rs.getInt(11), rs.getInt(12), UUID.fromString(rs.getString(13)), registry
                    );
                    for (var homeEntry : HomesCodec.decode(rs.getBytes(16)).entrySet()) {
                        island.geometry().putHome(homeEntry.getKey(), homeEntry.getValue());
                    }
                    String gt = rs.getString(17);
                    island.setGuestLinkedTemplateId(gt != null ? UUID.fromString(gt) : null);
                    island.setGuestOverrideBits(TriStateBitSet.fromBytes(rs.getBytes(18)));
                    String st = rs.getString(19);
                    island.setSettingLinkedTemplateId(st != null ? UUID.fromString(st) : null);
                    island.setSettingOverrideBits(TriStateBitSet.fromBytes(rs.getBytes(20)));
                    island.dirtyChunks().deserialize(rs.getBytes(21));
                    island.identity().setName(rs.getString(22));
                    island.identity().setDescription(rs.getString(23));
                    long lastAct = rs.getLong(24);
                    if (!rs.wasNull() && lastAct > 0) {
                        island.identity().setLastActiveAt(Instant.ofEpochMilli(lastAct));
                    }
                    long delAt = rs.getLong(25);
                    if (!rs.wasNull() && delAt > 0) {
                        island.identity().setDeletedAt(Instant.ofEpochMilli(delAt));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, priority, linked_template_id, override_bits FROM " + prefix + "island_roles WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID roleId = UUID.fromString(rs.getString(1));
                        String tplStr = rs.getString(4);
                        island.membership().putRole(new IslandRole(roleId, rs.getString(2), rs.getInt(3),
                                tplStr != null ? UUID.fromString(tplStr) : null));
                        island.roleOverrideBitsMap().put(roleId, TriStateBitSet.fromBytes(rs.getBytes(5)));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT player_uuid, role_id, override_bits, joined_at FROM " + prefix + "island_members WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID pid = UUID.fromString(rs.getString(1));
                        String roleStr = rs.getString(2);
                        island.membership().putMember(new IslandMember(pid,
                                roleStr != null ? UUID.fromString(roleStr) : null, Instant.ofEpochMilli(rs.getLong(4))));
                        island.memberOverrideBitsMap().put(pid, TriStateBitSet.fromBytes(rs.getBytes(3)));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT player_uuid FROM " + prefix + "island_bans WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        island.membership().addBan(UUID.fromString(rs.getString(1)));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT meta_key, payload FROM " + prefix + "island_meta WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        island.meta().loadRaw(rs.getString(1), rs.getString(2));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT warp_name, world_name, x, y, z, yaw, pitch, is_public, created_at FROM " + prefix + "island_warps WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        IslandPoint pt = new IslandPoint(rs.getString(2), rs.getDouble(3), rs.getDouble(4),
                                rs.getDouble(5), rs.getFloat(6), rs.getFloat(7));
                        island.putWarp(new IslandWarp(islandId, rs.getString(1), pt,
                                rs.getInt(8) != 0, Instant.ofEpochMilli(rs.getLong(9))));
                    }
                }
            }
            return island;
        }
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

    private static void setNullableUuid(PreparedStatement ps, int index, @Nullable UUID value) throws SQLException {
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
            var mx = dataSource.getHikariPoolMXBean();
            if (mx != null) {
                active = mx.getActiveConnections();
                idle = mx.getIdleConnections();
                total = mx.getTotalConnections();
                awaiting = mx.getThreadsAwaitingConnection();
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
            ownedSqliteExecutor.shutdown();
            try {
                if (!ownedSqliteExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    ownedSqliteExecutor.shutdownNow();
                }
            } catch (InterruptedException ex) {
                ownedSqliteExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        dataSource.close();
    }
}
