package com.aether.sky.core.storage;

import com.aether.database.DatabaseType;
import com.aether.database.SqlDialect;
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
import java.util.Set;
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
final class HikariStorageAuxiliaryOps {
    private final HikariStorageEngine engine;

    HikariStorageAuxiliaryOps(HikariStorageEngine engine) {
        this.engine = engine;
    }

    HikariStorageEngine.SlotAllocationState loadSlotAllocationStateSync(String gameMode) throws SQLException {
        try (Connection conn = engine.getConnection()) {
            long next = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT next_spiral_index FROM " + engine.prefix + "grid_state WHERE game_mode = ?")) {
                ps.setString(1, gameMode);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        next = rs.getLong(1);
                    }
                }
            }
            Set<Long> draining = new java.util.HashSet<>();
            String marker = "slot-drain:" + gameMode + ":";
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT meta_key FROM " + engine.prefix + "system_meta WHERE meta_key LIKE ?")) {
                ps.setString(1, marker + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String key = rs.getString(1);
                        if (key.startsWith(marker)) {
                            draining.add(Long.parseLong(key.substring(marker.length())));
                        }
                    }
                }
            }
            List<RecycledSlotEntry> recycled = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT game_mode, spiral_index, pending_clear_blob, dirty_biomes_worlds, recycled_at FROM "
                            + engine.prefix + "recycled_slots WHERE game_mode = ?")) {
                ps.setString(1, gameMode);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (!draining.contains(rs.getLong(2))) {
                            recycled.add(readRecycledSlot(rs));
                        }
                    }
                }
            }
            List<Long> occupied = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT grid_x, grid_z FROM " + engine.prefix + "islands WHERE game_mode = ?")) {
                ps.setString(1, gameMode);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        occupied.add(GridMath.pack(rs.getInt(1), rs.getInt(2)));
                    }
                }
            }
            return new HikariStorageEngine.SlotAllocationState(next, List.copyOf(recycled), List.copyOf(occupied));
        }
    }

    private static RecycledSlotEntry readRecycledSlot(ResultSet rs) throws SQLException {
        String worlds = rs.getString(4);
        PendingSlotClear pending = new PendingSlotClear(rs.getBytes(3),
                worlds == null || worlds.isEmpty() ? Set.of() : Set.of(worlds.split("\n")));
        return new RecycledSlotEntry(rs.getLong(2), pending, rs.getLong(5));
    }

    public HikariStorageEngine.HydratedData hydrateAll(PermissionRegistryImpl registry) throws SQLException {
        try (Connection conn = engine.getConnection()) {
            List<PermissionRegistryImpl.RegistryEntry> regEntries = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT id, kind, key_str FROM " + engine.prefix + "permission_registry");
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
            try (PreparedStatement ps = conn.prepareStatement("SELECT game_mode, next_spiral_index FROM " + engine.prefix + "grid_state");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    gridNext.put(rs.getString(1), rs.getLong(2));
                }
            }

            Map<String, List<RecycledSlotEntry>> recycled = new HashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT game_mode, spiral_index, pending_clear_blob, dirty_biomes_worlds, recycled_at FROM " + engine.prefix + "recycled_slots");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    recycled.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(readRecycledSlot(rs));
                }
            }

            List<HikariStorageEngine.LoadedTemplate> templates = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, template_key, display_name, scope, source, owner_uuid, entries_bits FROM " + engine.prefix + "permission_templates");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String ownerStr = rs.getString(6);
                    templates.add(new HikariStorageEngine.LoadedTemplate(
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
                            + "spacing_chunks, size_chunks, max_size_chunks, owner_uuid, status, created_at, homes_blob, "
                            + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                            + "name, description, last_active_at, deleted_at "
                            + "FROM " + engine.prefix + "islands WHERE status <> 'DELETED'");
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
                    "SELECT id, island_id, name, priority, linked_template_id, override_bits FROM " + engine.prefix + "island_roles");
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
                    "SELECT island_id, player_uuid, role_id, override_bits, joined_at FROM " + engine.prefix + "island_members");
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

            try (PreparedStatement ps = conn.prepareStatement("SELECT island_id, player_uuid FROM " + engine.prefix + "island_bans");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island != null) {
                        island.membership().addBan(UUID.fromString(rs.getString(2)));
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT island_id, meta_key, payload FROM " + engine.prefix + "island_meta");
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
                    "SELECT island_id, player_uuid, granted_by, template_id, granted_at, expires_at, "
                            + "revoke_owner_offline, revoke_team_offline, revoke_coop_offline FROM "
                            + engine.prefix + "island_coops");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID islandId = UUID.fromString(rs.getString(1));
                    IslandImpl island = islandMap.getOrDefault(islandId, softDeletedMap.get(islandId));
                    if (island != null) {
                        long expMs = rs.getLong(6);
                        Instant expiresAt = rs.wasNull() ? null : Instant.ofEpochMilli(expMs);
                        String tplStr = rs.getString(4);
                        island.membership().putCoop(new IslandCoop(
                                UUID.fromString(rs.getString(2)),
                                UUID.fromString(rs.getString(3)),
                                tplStr != null ? UUID.fromString(tplStr) : null,
                                Instant.ofEpochMilli(rs.getLong(5)),
                                expiresAt,
                                rs.getInt(7) != 0,
                                rs.getInt(8) != 0,
                                rs.getInt(9) != 0
                        ));
                    }
                }
            }

            Map<String, String> sysMeta = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT meta_key, payload FROM " + engine.prefix + "system_meta");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sysMeta.put(rs.getString(1), rs.getString(2));
                }
            }

            List<PlayerProfile> players = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT player_uuid, last_name, locale, last_seen FROM " + engine.prefix + "players");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    players.add(new PlayerProfile(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getString(3),
                            Instant.ofEpochMilli(rs.getLong(4))
                    ));
                }
            }

            return new HikariStorageEngine.HydratedData(regEntries, gridNext, recycled, templates,
                    List.copyOf(islandMap.values()), Collections.unmodifiableMap(sysMeta),
                    List.copyOf(players), List.copyOf(softDeletedMap.values()));
        }
    }


    public CompletableFuture<Void> recordPendingPlayerAction(UUID playerId, String action, @Nullable UUID islandId) {
        long now = System.currentTimeMillis();
        return engine.executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "pending_player_actions SET action = ?, island_id = ?, created_at = ? "
                            + "WHERE player_uuid = ?")) {
                upd.setString(1, action);
                HikariStorageEngine.setNullableUuid(upd, 2, islandId);
                upd.setLong(3, now);
                upd.setString(4, playerId.toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + engine.prefix + "pending_player_actions (player_uuid, action, island_id, created_at) "
                                    + "VALUES (?, ?, ?, ?)")) {
                        ins.setString(1, playerId.toString());
                        ins.setString(2, action);
                        HikariStorageEngine.setNullableUuid(ins, 3, islandId);
                        ins.setLong(4, now);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<HikariStorageEngine.@Nullable PendingPlayerAction> consumePendingPlayerAction(UUID playerId) {
        return engine.queryAsync(conn -> {
            HikariStorageEngine.PendingPlayerAction found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT action, island_id, created_at FROM " + engine.prefix + "pending_player_actions WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        String rawIsland = rs.getString(2);
                        UUID islId = rawIsland != null && !rawIsland.isBlank() ? UUID.fromString(rawIsland) : null;
                        found = new HikariStorageEngine.PendingPlayerAction(playerId, rs.getString(1), islId, rs.getLong(3));
                    }
                }
            }
            if (found != null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + engine.prefix + "pending_player_actions WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public CompletableFuture<Optional<String>> getSystemMeta(String key) {
        return engine.queryAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT payload FROM " + engine.prefix + "system_meta WHERE meta_key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<Void> setSystemMeta(String key, @Nullable String payload) {
        return engine.executeAsync(conn -> {
            if (payload == null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + engine.prefix + "system_meta WHERE meta_key = ?")) {
                    del.setString(1, key);
                    del.executeUpdate();
                }
                return;
            }
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "system_meta SET payload = ? WHERE meta_key = ?")) {
                upd.setString(1, payload);
                upd.setString(2, key);
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + engine.prefix + "system_meta (meta_key, payload) VALUES (?, ?)")) {
                        ins.setString(1, key);
                        ins.setString(2, payload);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }


    public CompletableFuture<Void> recordPendingPlayerClear(UUID playerId, CoreConfig.ClearPolicy policy) {
        if (policy == null || !policy.hasAnyClear()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = System.currentTimeMillis();
        return engine.executeAsync(conn -> {
            boolean inv = policy.clearInventory();
            boolean ec = policy.clearEnderChest();
            boolean exp = policy.clearExperience();
            boolean eff = policy.clearEffects();
            boolean hp = policy.resetHealth();
            boolean food = policy.resetHunger();

            boolean exists = false;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT clear_inv, clear_ec, clear_exp, clear_effects, clear_health, clear_hunger "
                            + "FROM " + engine.prefix + "pending_player_clears WHERE player_uuid = ?")) {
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
                        "UPDATE " + engine.prefix + "pending_player_clears "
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
                        "INSERT INTO " + engine.prefix + "pending_player_clears "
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

    public CompletableFuture<HikariStorageEngine.@Nullable PendingPlayerClear> consumePendingPlayerClear(UUID playerId) {
        return engine.queryAsync(conn -> {
            HikariStorageEngine.PendingPlayerClear found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT clear_inv, clear_ec, clear_exp, clear_effects, clear_health, clear_hunger, created_at "
                            + "FROM " + engine.prefix + "pending_player_clears WHERE player_uuid = ?")) {
                sel.setString(1, playerId.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        found = new HikariStorageEngine.PendingPlayerClear(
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
                        "DELETE FROM " + engine.prefix + "pending_player_clears WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public CompletableFuture<Void> upsertPlayerProfile(PlayerProfile profile) {
        return engine.executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "players SET last_name = ?, locale = ?, last_seen = ? WHERE player_uuid = ?")) {
                upd.setString(1, profile.lastName());
                upd.setString(2, profile.preferredLocale());
                upd.setLong(3, profile.lastSeen().toEpochMilli());
                upd.setString(4, profile.playerId().toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + engine.prefix + "players (player_uuid, last_name, locale, last_seen) "
                                    + "VALUES (?, ?, ?, ?)")) {
                        ins.setString(1, profile.playerId().toString());
                        ins.setString(2, profile.lastName());
                        ins.setString(3, profile.preferredLocale());
                        ins.setLong(4, profile.lastSeen().toEpochMilli());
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
        return engine.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "islands SET name = ?, description = ?, last_active_at = ?, deleted_at = ? WHERE id = ?")) {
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

    public CompletableFuture<Void> upsertCoop(UUID islandId, IslandCoop coop) {
        return engine.executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "island_coops SET granted_by = ?, template_id = ?, granted_at = ?, "
                            + "expires_at = ?, revoke_owner_offline = ?, revoke_team_offline = ?, revoke_coop_offline = ? "
                            + "WHERE island_id = ? AND player_uuid = ?")) {
                upd.setString(1, coop.grantedBy().toString());
                if (coop.templateId() != null) {
                    upd.setString(2, coop.templateId().toString());
                } else {
                    upd.setNull(2, Types.VARCHAR);
                }
                upd.setLong(3, coop.grantedAt().toEpochMilli());
                if (coop.expiresAt() != null) {
                    upd.setLong(4, coop.expiresAt().toEpochMilli());
                } else {
                    upd.setNull(4, Types.BIGINT);
                }
                upd.setInt(5, coop.revokeOnOwnerOffline() ? 1 : 0);
                upd.setInt(6, coop.revokeOnAllMembersOffline() ? 1 : 0);
                upd.setInt(7, coop.revokeOnCoopOffline() ? 1 : 0);
                upd.setString(8, islandId.toString());
                upd.setString(9, coop.playerId().toString());
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + engine.prefix + "island_coops "
                                    + "(island_id, player_uuid, granted_by, template_id, granted_at, expires_at, "
                                    + "revoke_owner_offline, revoke_team_offline, revoke_coop_offline) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setString(1, islandId.toString());
                        ins.setString(2, coop.playerId().toString());
                        ins.setString(3, coop.grantedBy().toString());
                        if (coop.templateId() != null) {
                            ins.setString(4, coop.templateId().toString());
                        } else {
                            ins.setNull(4, Types.VARCHAR);
                        }
                        ins.setLong(5, coop.grantedAt().toEpochMilli());
                        if (coop.expiresAt() != null) {
                            ins.setLong(6, coop.expiresAt().toEpochMilli());
                        } else {
                            ins.setNull(6, Types.BIGINT);
                        }
                        ins.setInt(7, coop.revokeOnOwnerOffline() ? 1 : 0);
                        ins.setInt(8, coop.revokeOnAllMembersOffline() ? 1 : 0);
                        ins.setInt(9, coop.revokeOnCoopOffline() ? 1 : 0);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public CompletableFuture<Void> deleteCoop(UUID islandId, UUID playerId) {
        return engine.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + engine.prefix + "island_coops WHERE island_id = ? AND player_uuid = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, playerId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> clearCoops(UUID islandId) {
        return engine.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + engine.prefix + "island_coops WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveCrossServerTeleport(UUID playerId, IslandPoint point) {
        long now = System.currentTimeMillis();
        return engine.executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + engine.prefix + "cross_server_tp SET world_name = ?, x = ?, y = ?, z = ?, yaw = ?, pitch = ?, created_at = ? "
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
                            "INSERT INTO " + engine.prefix + "cross_server_tp "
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
        return engine.queryAsync(conn -> {
            IslandPoint found = null;
            try (PreparedStatement sel = conn.prepareStatement(
                    "SELECT world_name, x, y, z, yaw, pitch FROM " + engine.prefix + "cross_server_tp WHERE player_uuid = ?")) {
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
                        "DELETE FROM " + engine.prefix + "cross_server_tp WHERE player_uuid = ?")) {
                    del.setString(1, playerId.toString());
                    del.executeUpdate();
                }
            }
            return found;
        });
    }

    public @Nullable IslandImpl loadSingleIslandSync(UUID islandId, PermissionRegistryImpl registry) throws SQLException {
        try (Connection conn = engine.getConnection()) {
            IslandImpl island = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, game_mode, primary_world, spiral_index, grid_x, grid_z, center_x, center_y, center_z, "
                            + "spacing_chunks, size_chunks, max_size_chunks, owner_uuid, status, created_at, homes_blob, "
                            + "guest_template_id, guest_bits, setting_template_id, setting_bits, dirty_chunks_blob, "
                            + "name, description, last_active_at, deleted_at "
                            + "FROM " + engine.prefix + "islands WHERE id = ?")) {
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
                    "SELECT id, name, priority, linked_template_id, override_bits FROM " + engine.prefix + "island_roles WHERE island_id = ?")) {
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
                    "SELECT player_uuid, role_id, override_bits, joined_at FROM " + engine.prefix + "island_members WHERE island_id = ?")) {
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
            try (PreparedStatement ps = conn.prepareStatement("SELECT player_uuid FROM " + engine.prefix + "island_bans WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        island.membership().addBan(UUID.fromString(rs.getString(1)));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT meta_key, payload FROM " + engine.prefix + "island_meta WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        island.meta().loadRaw(rs.getString(1), rs.getString(2));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT player_uuid, granted_by, template_id, granted_at, expires_at, "
                            + "revoke_owner_offline, revoke_team_offline, revoke_coop_offline FROM "
                            + engine.prefix + "island_coops WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long expMs = rs.getLong(5);
                        Instant expiresAt = rs.wasNull() ? null : Instant.ofEpochMilli(expMs);
                        String tplStr = rs.getString(3);
                        island.membership().putCoop(new IslandCoop(
                                UUID.fromString(rs.getString(1)),
                                UUID.fromString(rs.getString(2)),
                                tplStr != null ? UUID.fromString(tplStr) : null,
                                Instant.ofEpochMilli(rs.getLong(4)),
                                expiresAt,
                                rs.getInt(6) != 0,
                                rs.getInt(7) != 0,
                                rs.getInt(8) != 0
                        ));
                    }
                }
            }
            return island;
        }
    }

}
