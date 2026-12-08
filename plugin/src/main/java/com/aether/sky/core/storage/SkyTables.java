package com.aether.sky.core.storage;

import com.aether.database.SqlCodec;
import com.aether.database.SqlDialect;
import com.aether.database.TableMeta;
import com.aether.database.UuidStorageMode;
import com.aether.database.annotation.Codec;
import com.aether.database.annotation.Column;
import com.aether.database.annotation.Embedded;
import com.aether.database.annotation.Id;
import com.aether.database.annotation.Index;
import com.aether.database.annotation.Table;
import com.aether.database.annotation.TextSize;
import com.aether.database.annotation.Unique;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import org.jetbrains.annotations.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.UUID;

/**
 * Declarative Java 25 record table definitions for AetherSky Core.
 * Compile-time APT generates zero-reflection {@code *Table} adapters for every table below.
 */
public final class SkyTables {
    private SkyTables() {}

    public static final class TriStateBitSetCodec implements SqlCodec<TriStateBitSet> {
        @Override
        public String sqlType(SqlDialect dialect, UuidStorageMode uuidMode) {
            return dialect.blobType();
        }

        @Override
        public void write(PreparedStatement ps, int index, TriStateBitSet value) throws SQLException {
            if (value == null) {
                ps.setNull(index, Types.BINARY);
            } else {
                ps.setBytes(index, value.toBytes());
            }
        }

        @Override
        public TriStateBitSet read(ResultSet rs, int index) throws SQLException {
            return TriStateBitSet.fromBytes(rs.getBytes(index));
        }
    }

    @Table(value = "permission_registry", withoutRowId = true)
    public record PermissionRegistryRow(
            int id,
            @Id PermissionRegistryImpl.Kind kind,
            @Id @Column(value = "key_str", length = 128) String keyStr
    ) {}

    @Table("permission_templates")
    public record PermissionTemplateRow(
            @Id UUID id,
            @Column(length = 128) String templateKey,
            @Column(length = 128) String displayName,
            TemplateScope scope,
            TemplateSource source,
            @Nullable UUID ownerUuid,
            @Codec(TriStateBitSetCodec.class) TriStateBitSet entriesBits
    ) {}

    @Table(value = "grid_state", withoutRowId = true)
    public record GridStateRow(
            @Id @Column(length = 64) String gameMode,
            long nextSpiralIndex
    ) {}

    @Table("recycled_slots")
    public record RecycledSlotRow(
            @Id @Column(length = 64) String gameMode,
            @Id long spiralIndex,
            byte[] pendingClearBlob,
            @Nullable @Column(text = TextSize.NORMAL) String dirtyBiomesWorlds,
            long recycledAt
    ) {}

    @Table("islands")
    @Unique({"game_mode", "grid_x", "grid_z"})
    @Index(name = "grid", columns = {"primary_world", "grid_x", "grid_z"})
    @Index(name = "owner", columns = {"owner_uuid"})
    public record IslandRow(
            @Id UUID id,
            @Column(length = 64) String gameMode,
            @Column(length = 128) String primaryWorld,
            long spiralIndex,
            int gridX,
            int gridZ,
            int centerX,
            int centerY,
            int centerZ,
            int spacingChunks,
            int sizeChunks,
            int maxSizeChunks,
            UUID ownerUuid,
            IslandStatus status,
            @Column(updatable = false) Instant createdAt,
            byte[] homesBlob,
            @Nullable UUID guestTemplateId,
            @Codec(TriStateBitSetCodec.class) TriStateBitSet guestBits,
            @Nullable UUID settingTemplateId,
            @Codec(TriStateBitSetCodec.class) TriStateBitSet settingBits,
            byte[] dirtyChunksBlob,
            @Nullable @Column(length = 64) String name,
            @Nullable @Column(length = 256) String description,
            @Nullable Instant lastActiveAt,
            @Nullable Instant deletedAt
    ) {}

    @Table("island_roles")
    public record IslandRoleRow(
            @Id UUID id,
            @Index UUID islandId,
            @Column(length = 64) String name,
            int priority,
            @Nullable UUID linkedTemplateId,
            @Codec(TriStateBitSetCodec.class) TriStateBitSet overrideBits
    ) {}

    @Table("island_members")
    public record IslandMemberRow(
            @Id UUID islandId,
            @Id @Index UUID playerUuid,
            @Nullable UUID roleId,
            @Codec(TriStateBitSetCodec.class) TriStateBitSet overrideBits,
            @Column(updatable = false) Instant joinedAt
    ) {}

    @Table(value = "island_bans", withoutRowId = true)
    public record IslandBanRow(
            @Id UUID islandId,
            @Id UUID playerUuid,
            @Column(updatable = false) long bannedAt
    ) {}

    @Table(value = "island_coops", withoutRowId = true)
    public record IslandCoopRow(
            @Id UUID islandId,
            @Id @Index UUID playerUuid,
            UUID grantedBy,
            @Nullable UUID templateId,
            Instant grantedAt,
            @Index @Nullable Instant expiresAt,
            boolean revokeOwnerOffline,
            boolean revokeTeamOffline,
            boolean revokeCoopOffline
    ) {}

    @Table(value = "island_meta", withoutRowId = true)
    public record IslandMetaRow(
            @Id UUID islandId,
            @Id @Column(length = 128) String metaKey,
            @Column(text = TextSize.NORMAL) String payload
    ) {}

    @Table("players")
    public record PlayerRow(
            @Id UUID playerUuid,
            @Index @Column(length = 32) String lastName,
            @Nullable @Column(length = 16) String locale,
            Instant lastSeen
    ) {}

    @Table("island_audit_log")
    @Index(name = "island_time", columns = {"island_id", "created_at DESC"})
    public record AuditLogRow(
            @Id(autoIncrement = true) long id,
            UUID islandId,
            @Column(length = 128) String action,
            @Nullable UUID actorUuid,
            @Nullable UUID targetUuid,
            @Column(text = TextSize.NORMAL) String detail,
            long createdAt
    ) {}

    @Table(value = "pending_player_actions", withoutRowId = true)
    public record PendingPlayerActionRow(
            @Id UUID playerUuid,
            @Column(length = 32) String action,
            @Nullable UUID islandId,
            long createdAt
    ) {}

    @Table(value = "pending_player_clears", withoutRowId = true)
    public record PendingPlayerClearRow(
            @Id UUID playerUuid,
            boolean clearInv,
            boolean clearEc,
            boolean clearExp,
            boolean clearEffects,
            boolean clearHealth,
            boolean clearHunger,
            long createdAt
    ) {}

    @Table(value = "cross_server_tp", withoutRowId = true)
    public record CrossServerTpRow(
            @Id UUID playerUuid,
            @Embedded IslandPoint point,
            long createdAt
    ) {}

    @Table(value = "system_meta", withoutRowId = true)
    public record SystemMetaRow(
            @Id @Column(length = 128) String metaKey,
            @Column(text = TextSize.NORMAL) String payload
    ) {}

    @Table(value = "player_cooldowns", withoutRowId = true)
    public record PlayerCooldownRow(
            @Id UUID playerUuid,
            @Id @Column(length = 64) String cooldownKey,
            @Index long expiresAt
    ) {}

    @Table("cluster_sync_log")
    public record ClusterSyncRow(
            @Id(autoIncrement = true) long seqId,
            @Column(length = 160) String channel,
            @Nullable UUID islandId,
            @Nullable UUID templateId,
            @Nullable UUID targetPlayerId,
            @Column(length = 64) String sourceNode,
            @Index long createdAt,
            @Nullable @Column(text = TextSize.NORMAL) String payload
    ) {}

    @Table(value = "cluster_locks", withoutRowId = true)
    public record ClusterLockRow(
            @Id @Column(length = 128) String lockKey,
            @Column(length = 64) String ownerNode,
            @Index long expiresAt
    ) {}

    public static final TableMeta<?, ?>[] ALL = {
            PermissionRegistryRowTable.INSTANCE,
            PermissionTemplateRowTable.INSTANCE,
            GridStateRowTable.INSTANCE,
            RecycledSlotRowTable.INSTANCE,
            IslandRowTable.INSTANCE,
            IslandRoleRowTable.INSTANCE,
            IslandMemberRowTable.INSTANCE,
            IslandBanRowTable.INSTANCE,
            IslandCoopRowTable.INSTANCE,
            IslandMetaRowTable.INSTANCE,
            PlayerRowTable.INSTANCE,
            AuditLogRowTable.INSTANCE,
            PendingPlayerActionRowTable.INSTANCE,
            PendingPlayerClearRowTable.INSTANCE,
            CrossServerTpRowTable.INSTANCE,
            SystemMetaRowTable.INSTANCE,
            PlayerCooldownRowTable.INSTANCE,
            ClusterSyncRowTable.INSTANCE,
            ClusterLockRowTable.INSTANCE
    };
}
