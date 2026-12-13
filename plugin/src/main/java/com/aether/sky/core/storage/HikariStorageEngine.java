package com.aether.sky.core.storage;

import com.aether.config.core.AetherDataLayout;
import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.NamespacedMetaStore;
import com.aether.database.SqlDialect;
import com.aether.database.SqlWriteSession;
import com.aether.database.TableRepo;
import com.aether.database.WriteBehindBatcher;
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
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.PendingSlotClear;
import com.aether.sky.core.grid.RecycledSlotEntry;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import com.aether.sky.core.storage.SkyTables.*;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Dual-track AetherDatabase v2 persistence engine:
 * <ul>
 *   <li>Immediate async transactions via zero-reflection APT {@link TableRepo} for structural mutations.</li>
 *   <li>Coalesced failure-safe {@link WriteBehindBatcher} flushing for high-churn island state &amp; metadata.</li>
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
    ) {}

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
    ) {}

    public record SlotAllocationState(long nextIndex, List<RecycledSlotEntry> recycled, List<Long> occupied) {}

    public record PendingPlayerAction(UUID playerId, String action, @Nullable UUID islandId, long createdAt) {}

    private record MetaMutation(@Nullable String value) {
        static final MetaMutation DELETE = new MetaMutation(null);
    }

    final SqlDialect dialect;
    final String prefix;
    final AetherDatabase database;
    final NamespacedMetaStore playerMetaStore;

    private final TableRepo<PermissionRegistryRow, PermissionRegistryRowTable.Key> registryRepo;
    private final TableRepo<PermissionTemplateRow, UUID> templateRepo;
    private final TableRepo<GridStateRow, String> gridStateRepo;
    private final TableRepo<RecycledSlotRow, RecycledSlotRowTable.Key> recycledSlotRepo;
    private final TableRepo<IslandRow, UUID> islandRepo;
    private final TableRepo<IslandRoleRow, UUID> roleRepo;
    private final TableRepo<IslandMemberRow, IslandMemberRowTable.Key> memberRepo;
    private final TableRepo<IslandBanRow, IslandBanRowTable.Key> banRepo;
    private final TableRepo<IslandCoopRow, IslandCoopRowTable.Key> coopRepo;
    private final TableRepo<IslandMetaRow, IslandMetaRowTable.Key> metaRepo;
    private final TableRepo<PlayerRow, UUID> playerRepo;
    private final TableRepo<PendingPlayerActionRow, UUID> pendingActionRepo;
    private final TableRepo<PendingPlayerClearRow, UUID> pendingClearRepo;
    private final TableRepo<CrossServerTpRow, UUID> crossServerTpRepo;
    private final TableRepo<SystemMetaRow, String> systemMetaRepo;

    // Coalesced failure-safe write-behind batchers
    private final WriteBehindBatcher<UUID, IslandImpl> dirtyIslandFlags = new WriteBehindBatcher<>();
    private final WriteBehindBatcher<UUID, IslandImpl> dirtyIslandChunks = new WriteBehindBatcher<>();
    private final WriteBehindBatcher<UUID, IslandImpl> dirtyRoles = new WriteBehindBatcher<>();
    private final WriteBehindBatcher<IslandMetaRowTable.Key, MetaMutation> dirtyMeta = new WriteBehindBatcher<>();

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
        DatabaseConfig dbConfig = cfg.withFile(sqliteRelative)
                .withMinPoolSize(2)
                .withDefaultPrefix("aethersky_");
        this.dialect = dbConfig.dialect();
        this.prefix = dbConfig.sanitizedTablePrefix();
        this.database = AetherDatabase.builder(pluginDataFolder, dbConfig)
                .poolName("AetherSky-DB")
                .build();
        this.database.initialize();
        this.playerMetaStore = new NamespacedMetaStore(this.database, "player_meta");
        try {
            SkySchemaMigrations.migrate(this.database, this.playerMetaStore);
            database.read(session -> session.sql("SELECT spacing_chunks, size_chunks, max_size_chunks FROM {{islands}} WHERE 1 = 0")
                    .list(row -> row.getInt(1)));
        } catch (SQLException e) {
            this.database.close();
            throw new SQLException("AetherSky requires a fresh chunk-aligned island database", e);
        }

        this.registryRepo = database.repo(PermissionRegistryRowTable.INSTANCE);
        this.templateRepo = database.repo(PermissionTemplateRowTable.INSTANCE);
        this.gridStateRepo = database.repo(GridStateRowTable.INSTANCE);
        this.recycledSlotRepo = database.repo(RecycledSlotRowTable.INSTANCE);
        this.islandRepo = database.repo(IslandRowTable.INSTANCE);
        this.roleRepo = database.repo(IslandRoleRowTable.INSTANCE);
        this.memberRepo = database.repo(IslandMemberRowTable.INSTANCE);
        this.banRepo = database.repo(IslandBanRowTable.INSTANCE);
        this.coopRepo = database.repo(IslandCoopRowTable.INSTANCE);
        this.metaRepo = database.repo(IslandMetaRowTable.INSTANCE);
        this.playerRepo = database.repo(PlayerRowTable.INSTANCE);
        this.pendingActionRepo = database.repo(PendingPlayerActionRowTable.INSTANCE);
        this.pendingClearRepo = database.repo(PendingPlayerClearRowTable.INSTANCE);
        this.crossServerTpRepo = database.repo(CrossServerTpRowTable.INSTANCE);
        this.systemMetaRepo = database.repo(SystemMetaRowTable.INSTANCE);
    }

    @Override
    public AetherDatabase engine() {
        return database;
    }

    public NamespacedMetaStore playerMetaStore() {
        return playerMetaStore;
    }

    public Map<String, Integer> readSchemaVersionsSync() {
        Map<String, Integer> versions = new LinkedHashMap<>();
        try {
            database.read(session -> session.sql("SELECT namespace, version FROM {{schema_versions}} ORDER BY namespace ASC")
                    .list(row -> versions.put(row.getString(1), row.getInt(2))));
        } catch (SQLException ignored) {
        }
        return Collections.unmodifiableMap(versions);
    }

    public SlotAllocationState loadSlotAllocationStateSync(String gameMode) throws SQLException {
        return database.read(session -> {
            long next = session.repo(GridStateRowTable.INSTANCE).findById(gameMode)
                    .map(GridStateRow::nextSpiralIndex).orElse(0L);
            Set<Long> draining = new HashSet<>();
            String marker = "slot-drain:" + gameMode + ":";
            session.select(SystemMetaRowTable.META_KEY)
                    .from(SystemMetaRowTable.INSTANCE)
                    .where(SystemMetaRowTable.META_KEY.startsWith(marker))
                    .forEach(key -> {
                        if (key.startsWith(marker)) {
                            draining.add(Long.parseLong(key.substring(marker.length())));
                        }
                    });
            List<RecycledSlotEntry> recycled = new ArrayList<>();
            session.select(RecycledSlotRowTable.INSTANCE)
                    .where(RecycledSlotRowTable.GAME_MODE.eq(gameMode))
                    .forEach(row -> {
                        if (!draining.contains(row.spiralIndex())) {
                            recycled.add(toRecycledSlot(row));
                        }
                    });
            List<Long> occupied = new ArrayList<>();
            session.select(IslandRowTable.GRID_X, IslandRowTable.GRID_Z)
                    .from(IslandRowTable.INSTANCE)
                    .where(IslandRowTable.GAME_MODE.eq(gameMode))
                    .forEach((gx, gz) -> occupied.add(GridMath.pack(gx, gz)));
            return new SlotAllocationState(next, List.copyOf(recycled), List.copyOf(occupied));
        });
    }

    public HydratedData hydrateAll(PermissionRegistryImpl registry) throws SQLException {
        return database.read(session -> {
            List<PermissionRegistryImpl.RegistryEntry> regEntries = new ArrayList<>();
            session.repo(PermissionRegistryRowTable.INSTANCE).findAll(row ->
                    regEntries.add(new PermissionRegistryImpl.RegistryEntry(row.id(), row.kind(), row.keyStr())));
            registry.loadPersistedIds(regEntries);

            Map<String, Long> gridNext = new HashMap<>();
            session.repo(GridStateRowTable.INSTANCE).findAll(row -> gridNext.put(row.gameMode(), row.nextSpiralIndex()));

            Map<String, List<RecycledSlotEntry>> recycled = new HashMap<>();
            session.repo(RecycledSlotRowTable.INSTANCE).findAll(row ->
                    recycled.computeIfAbsent(row.gameMode(), k -> new ArrayList<>()).add(toRecycledSlot(row)));

            List<LoadedTemplate> templates = new ArrayList<>();
            session.repo(PermissionTemplateRowTable.INSTANCE).findAll(row -> templates.add(new LoadedTemplate(
                    row.id(), row.templateKey(), row.displayName(), row.scope(), row.source(),
                    row.ownerUuid(), row.entriesBits())));

            Map<UUID, IslandImpl> islandMap = new LinkedHashMap<>();
            Map<UUID, IslandImpl> softDeletedMap = new LinkedHashMap<>();
            session.select(IslandRowTable.INSTANCE)
                    .where(IslandRowTable.STATUS.ne(IslandStatus.DELETED))
                    .forEach(row -> {
                        IslandImpl island = hydrateIslandRow(row, registry);
                        if (row.status() == IslandStatus.SOFT_DELETED) {
                            softDeletedMap.put(row.id(), island);
                        } else {
                            islandMap.put(row.id(), island);
                        }
                    });

            session.repo(IslandRoleRowTable.INSTANCE).findAll(row -> {
                IslandImpl island = islandMap.getOrDefault(row.islandId(), softDeletedMap.get(row.islandId()));
                if (island != null) {
                    island.membership().putRole(new IslandRole(row.id(), row.name(), row.priority(), row.linkedTemplateId()));
                    island.roleOverrideBitsMap().put(row.id(), row.overrideBits());
                }
            });

            session.repo(IslandMemberRowTable.INSTANCE).findAll(row -> {
                IslandImpl island = islandMap.getOrDefault(row.islandId(), softDeletedMap.get(row.islandId()));
                if (island != null) {
                    island.membership().putMember(new IslandMember(row.playerUuid(), row.roleId(), row.joinedAt()));
                    island.memberOverrideBitsMap().put(row.playerUuid(), row.overrideBits());
                }
            });

            session.select(IslandBanRowTable.ISLAND_ID, IslandBanRowTable.PLAYER_UUID)
                    .from(IslandBanRowTable.INSTANCE)
                    .forEach((islId, playerId) -> {
                        IslandImpl island = islandMap.getOrDefault(islId, softDeletedMap.get(islId));
                        if (island != null) {
                            island.membership().addBan(playerId);
                        }
                    });

            session.repo(IslandMetaRowTable.INSTANCE).findAll(row -> {
                IslandImpl island = islandMap.getOrDefault(row.islandId(), softDeletedMap.get(row.islandId()));
                if (island != null) {
                    island.meta().loadRaw(row.metaKey(), row.payload());
                }
            });

            session.repo(IslandCoopRowTable.INSTANCE).findAll(row -> {
                IslandImpl island = islandMap.getOrDefault(row.islandId(), softDeletedMap.get(row.islandId()));
                if (island != null) {
                    island.membership().putCoop(toDomainCoop(row));
                }
            });

            Map<String, String> sysMeta = new LinkedHashMap<>();
            session.repo(SystemMetaRowTable.INSTANCE).findAll(row -> sysMeta.put(row.metaKey(), row.payload()));

            List<PlayerProfile> players = new ArrayList<>();
            session.repo(PlayerRowTable.INSTANCE).findAll(row -> players.add(
                    new PlayerProfile(row.playerUuid(), row.lastName(), row.locale(), row.lastSeen())));

            return new HydratedData(regEntries, gridNext, recycled, templates,
                    List.copyOf(islandMap.values()), Collections.unmodifiableMap(sysMeta),
                    List.copyOf(players), List.copyOf(softDeletedMap.values()));
        });
    }

    public @Nullable IslandImpl loadSingleIslandSync(UUID islandId, PermissionRegistryImpl registry) throws SQLException {
        return database.read(session -> {
            IslandRow row = session.repo(IslandRowTable.INSTANCE).findById(islandId).orElse(null);
            if (row == null) {
                return null;
            }
            IslandImpl island = hydrateIslandRow(row, registry);
            session.select(IslandRoleRowTable.INSTANCE)
                    .where(IslandRoleRowTable.ISLAND_ID.eq(islandId))
                    .forEach(r -> {
                        island.membership().putRole(new IslandRole(r.id(), r.name(), r.priority(), r.linkedTemplateId()));
                        island.roleOverrideBitsMap().put(r.id(), r.overrideBits());
                    });
            session.select(IslandMemberRowTable.INSTANCE)
                    .where(IslandMemberRowTable.ISLAND_ID.eq(islandId))
                    .forEach(m -> {
                        island.membership().putMember(new IslandMember(m.playerUuid(), m.roleId(), m.joinedAt()));
                        island.memberOverrideBitsMap().put(m.playerUuid(), m.overrideBits());
                    });
            session.select(IslandBanRowTable.PLAYER_UUID)
                    .from(IslandBanRowTable.INSTANCE)
                    .where(IslandBanRowTable.ISLAND_ID.eq(islandId))
                    .forEach(island.membership()::addBan);
            session.select(IslandMetaRowTable.INSTANCE)
                    .where(IslandMetaRowTable.ISLAND_ID.eq(islandId))
                    .forEach(m -> island.meta().loadRaw(m.metaKey(), m.payload()));
            session.select(IslandCoopRowTable.INSTANCE)
                    .where(IslandCoopRowTable.ISLAND_ID.eq(islandId))
                    .forEach(c -> island.membership().putCoop(toDomainCoop(c)));
            return island;
        });
    }

    public CompletableFuture<Void> persistRegistryEntries(Collection<PermissionRegistryImpl.RegistryEntry> entries) {
        if (entries.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<PermissionRegistryRow> rows = entries.stream()
                .map(e -> new PermissionRegistryRow(e.id(), e.kind(), e.key()))
                .toList();
        return registryRepo.upsertBatchAsync(rows);
    }

    public CompletableFuture<Void> saveGridNextIndex(String gameMode, long nextIndex) {
        return gridStateRepo.upsertAsync(new GridStateRow(gameMode, nextIndex)).thenApply(ignored -> null);
    }

    public void cancelPendingDirtyWrite(UUID islandId) {
        dirtyIslandChunks.remove(islandId);
    }

    public CompletableFuture<Void> saveIslandWorldState(IslandImpl island, IslandStatus status) {
        byte[] dirty = island.dirtyChunks().serialize();
        return database.writeVoidAsync(tx -> {
            int updated = tx.update(IslandRowTable.INSTANCE)
                    .set(IslandRowTable.STATUS, status)
                    .set(IslandRowTable.DIRTY_CHUNKS_BLOB, dirty)
                    .where(IslandRowTable.ID.eq(island.id()))
                    .execute();
            if (updated != 1) {
                throw new SQLException("Missing island " + island.id());
            }
        });
    }

    public CompletableFuture<Void> clearPendingSlotData(String gameMode, long spiralIndex) {
        return database.writeVoidAsync(tx -> {
            int updated = tx.update(RecycledSlotRowTable.INSTANCE)
                    .set(RecycledSlotRowTable.PENDING_CLEAR_BLOB, new byte[0])
                    .setNull(RecycledSlotRowTable.DIRTY_BIOMES_WORLDS)
                    .where(RecycledSlotRowTable.GAME_MODE.eq(gameMode)
                            .and(RecycledSlotRowTable.SPIRAL_INDEX.eq(spiralIndex)))
                    .execute();
            if (updated != 1) {
                throw new SQLException("Missing recycled slot " + gameMode + "/" + spiralIndex);
            }
        });
    }

    public CompletableFuture<Void> insertIsland(IslandImpl island, long nextSpiralIndex, boolean wasRecycled) {
        return insertIsland(island, nextSpiralIndex, wasRecycled, Map.of());
    }

    public CompletableFuture<Void> insertIsland(
            IslandImpl island, long nextSpiralIndex, boolean wasRecycled, Map<String, String> creationMeta
    ) {
        IslandRow row = snapshotIsland(island);
        List<IslandRoleRow> roleRows = island.membership().roles().stream()
                .map(r -> new IslandRoleRow(r.id(), island.id(), r.name(), r.priority(), r.linkedTemplateId(),
                        island.roleOverrideBitsMap().getOrDefault(r.id(), TriStateBitSet.EMPTY)))
                .toList();
        List<IslandMetaRow> metaRows = creationMeta.isEmpty() ? List.of() : creationMeta.entrySet().stream()
                .map(e -> new IslandMetaRow(island.id(), e.getKey(), e.getValue()))
                .toList();

        return database.transactionAsync(tx -> {
            tx.repo(IslandRowTable.INSTANCE).insert(row);
            if (!roleRows.isEmpty()) {
                tx.repo(IslandRoleRowTable.INSTANCE).upsertBatch(roleRows);
            }
            if (!metaRows.isEmpty()) {
                tx.repo(IslandMetaRowTable.INSTANCE).insertBatch(metaRows);
            }
            if (wasRecycled) {
                tx.repo(RecycledSlotRowTable.INSTANCE)
                        .deleteById(new RecycledSlotRowTable.Key(island.gameModeId(), island.spiralIndex()));
            }
            advanceGridNextIndex(tx, island.gameModeId(), nextSpiralIndex);
            return null;
        });
    }

    static void advanceGridNextIndex(SqlWriteSession tx, String gameMode, long nextSpiralIndex) throws SQLException {
        if (tx.repo(GridStateRowTable.INSTANCE).insertIgnore(new GridStateRow(gameMode, nextSpiralIndex)) == 0) {
            tx.update(GridStateRowTable.INSTANCE)
                    .set(GridStateRowTable.NEXT_SPIRAL_INDEX, nextSpiralIndex)
                    .where(GridStateRowTable.GAME_MODE.eq(gameMode)
                            .and(GridStateRowTable.NEXT_SPIRAL_INDEX.lt(nextSpiralIndex)))
                    .execute();
        }
    }

    public CompletableFuture<Void> updateIslandStatus(UUID islandId, IslandStatus status) {
        return database.writeVoidAsync(tx -> tx.update(IslandRowTable.INSTANCE)
                .set(IslandRowTable.STATUS, status)
                .where(IslandRowTable.ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> deleteIslandCompletely(IslandImpl island, PendingSlotClear pending) {
        UUID islandId = island.id();
        String biomeWorlds = pending.dirtyBiomeWorlds().isEmpty() ? null
                : String.join("\n", pending.dirtyBiomeWorlds());
        RecycledSlotRow slotRow = island.spiralIndex() >= 0
                ? new RecycledSlotRow(island.gameModeId(), island.spiralIndex(), pending.dirtyChunksBlob(),
                        biomeWorlds, System.currentTimeMillis())
                : null;
        return database.transactionAsync(tx -> {
            deleteIslandChildren(tx, islandId);
            if (tx.repo(IslandRowTable.INSTANCE).deleteById(islandId) != 1) {
                throw new SQLException("Island is no longer eligible for deletion: " + islandId);
            }
            if (slotRow != null) {
                tx.repo(RecycledSlotRowTable.INSTANCE).insert(slotRow);
            }
            return null;
        });
    }

    static void deleteIslandChildren(SqlWriteSession tx, UUID islandId) throws SQLException {
        tx.delete(IslandRoleRowTable.INSTANCE).where(IslandRoleRowTable.ISLAND_ID.eq(islandId)).execute();
        tx.delete(IslandMemberRowTable.INSTANCE).where(IslandMemberRowTable.ISLAND_ID.eq(islandId)).execute();
        tx.delete(IslandBanRowTable.INSTANCE).where(IslandBanRowTable.ISLAND_ID.eq(islandId)).execute();
        tx.delete(IslandCoopRowTable.INSTANCE).where(IslandCoopRowTable.ISLAND_ID.eq(islandId)).execute();
        tx.delete(IslandMetaRowTable.INSTANCE).where(IslandMetaRowTable.ISLAND_ID.eq(islandId)).execute();
    }

    public CompletableFuture<Void> updateHomes(UUID islandId, Map<String, IslandPoint> homes) {
        byte[] blob = HomesCodec.encode(homes);
        return database.writeGroupedVoidAsync(tx -> tx.update(IslandRowTable.INSTANCE)
                .set(IslandRowTable.HOMES_BLOB, blob)
                .where(IslandRowTable.ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> updateSizeChunks(UUID islandId, int size) {
        return database.writeGroupedVoidAsync(tx -> tx.update(IslandRowTable.INSTANCE)
                .set(IslandRowTable.SIZE_CHUNKS, size)
                .where(IslandRowTable.ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> updateSizes(UUID islandId, int size, int maxSizeChunks) {
        return database.writeGroupedVoidAsync(tx -> tx.update(IslandRowTable.INSTANCE)
                .set(IslandRowTable.SIZE_CHUNKS, size)
                .set(IslandRowTable.MAX_SIZE_CHUNKS, maxSizeChunks)
                .where(IslandRowTable.ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> transferOwner(UUID islandId, UUID newOwner, String joinedAtKey, String joinedAt,
                                                 IslandMember previousOwner, TriStateBitSet overrideBits) {
        return database.writeGroupedVoidAsync(tx -> {
            tx.update(IslandRowTable.INSTANCE).set(IslandRowTable.OWNER_UUID, newOwner)
                    .where(IslandRowTable.ID.eq(islandId)).execute();
            tx.repo(IslandMetaRowTable.INSTANCE).upsert(new IslandMetaRow(islandId, joinedAtKey, joinedAt));
            tx.repo(IslandMemberRowTable.INSTANCE).deleteById(new IslandMemberRowTable.Key(islandId, newOwner));
            tx.repo(IslandMemberRowTable.INSTANCE).upsert(new IslandMemberRow(islandId, previousOwner.playerId(),
                    previousOwner.roleId(), overrideBits, previousOwner.joinedAt()));
        });
    }

    public CompletableFuture<Void> saveRole(UUID islandId, IslandRole role, TriStateBitSet overrideBits) {
        return roleRepo.upsertGroupedAsync(new IslandRoleRow(
                role.id(), islandId, role.name(), role.priority(), role.linkedTemplateId(), overrideBits
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> deleteRole(UUID islandId, UUID roleId) {
        return database.transactionAsync(tx -> {
            tx.update(IslandMemberRowTable.INSTANCE)
                    .setNull(IslandMemberRowTable.ROLE_ID)
                    .where(IslandMemberRowTable.ISLAND_ID.eq(islandId)
                            .and(IslandMemberRowTable.ROLE_ID.eq(roleId)))
                    .execute();
            tx.delete(IslandRoleRowTable.INSTANCE)
                    .where(IslandRoleRowTable.ID.eq(roleId)
                            .and(IslandRoleRowTable.ISLAND_ID.eq(islandId)))
                    .execute();
            return null;
        });
    }

    public CompletableFuture<Void> upsertMember(UUID islandId, IslandMember member, TriStateBitSet overrideBits) {
        return memberRepo.upsertGroupedAsync(new IslandMemberRow(
                islandId, member.playerId(), member.roleId(), overrideBits, member.joinedAt()
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> deleteMember(UUID islandId, UUID playerId) {
        return memberRepo.deleteByIdGroupedAsync(new IslandMemberRowTable.Key(islandId, playerId)).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> addBan(UUID islandId, UUID playerId) {
        return banRepo.insertIgnoreGroupedAsync(new IslandBanRow(islandId, playerId, System.currentTimeMillis()))
                .thenApply(ignored -> null);
    }

    public CompletableFuture<Void> removeBan(UUID islandId, UUID playerId) {
        return banRepo.deleteByIdGroupedAsync(new IslandBanRowTable.Key(islandId, playerId)).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> upsertTemplate(PermissionTemplateImpl tpl) {
        return templateRepo.upsertGroupedAsync(new PermissionTemplateRow(
                tpl.id(), tpl.key(), tpl.displayName(), tpl.scope(), tpl.source(), tpl.ownerId(), tpl.bitSet()
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> deleteTemplate(UUID templateId) {
        return templateRepo.deleteByIdGroupedAsync(templateId).thenApply(ignored -> null);
    }

    public void queueFlagWrite(IslandImpl island) {
        dirtyIslandFlags.markDirty(island.id(), island);
    }

    public void queueRolesWrite(IslandImpl island) {
        dirtyRoles.markDirty(island.id(), island);
    }

    public void queueDirtyChunksWrite(IslandImpl island) {
        dirtyIslandChunks.markDirty(island.id(), island);
    }

    public void queueMetaChange(IslandImpl.IslandMetaChange change) {
        IslandMetaRowTable.Key key = new IslandMetaRowTable.Key(change.islandId(), change.key());
        dirtyMeta.markDirty(key, change.value() == null ? MetaMutation.DELETE : new MetaMutation(change.value()));
    }

    public CompletableFuture<Void> flushWriteBehindAsync() {
        CompletableFuture<Void> coreFlush = (dirtyIslandFlags.isDirty() || dirtyIslandChunks.isDirty()
                || dirtyRoles.isDirty() || dirtyMeta.isDirty())
                ? database.transactionAsync(this::flushWriteBehindTx)
                : CompletableFuture.completedFuture(null);
        return coreFlush.thenCompose(ignored -> playerMetaStore.hasPendingWrites()
                ? playerMetaStore.flushAsync().thenApply(c -> null)
                : CompletableFuture.completedFuture(null));
    }

    public void flushAllSync() {
        flushWriteBehindAsync().join();
    }

    private Void flushWriteBehindTx(SqlWriteSession tx) throws SQLException {
        Map<UUID, IslandImpl> flags = dirtyIslandFlags.drainAll();
        Map<UUID, IslandImpl> roles = dirtyRoles.drainAll();
        Map<UUID, IslandImpl> chunks = dirtyIslandChunks.drainAll();
        Map<IslandMetaRowTable.Key, MetaMutation> meta = dirtyMeta.drainAll();
        if (flags.isEmpty() && roles.isEmpty() && chunks.isEmpty() && meta.isEmpty()) {
            return null;
        }
        try {
            if (!flags.isEmpty()) {
                tx.update(IslandRowTable.INSTANCE)
                        .batch(flags.values())
                        .set(IslandRowTable.GUEST_TEMPLATE_ID, IslandImpl::guestLinkedTemplateId)
                        .set(IslandRowTable.GUEST_BITS, IslandImpl::guestOverrideBits)
                        .set(IslandRowTable.SETTING_TEMPLATE_ID, IslandImpl::settingLinkedTemplateId)
                        .set(IslandRowTable.SETTING_BITS, IslandImpl::settingOverrideBits)
                        .whereEq(IslandRowTable.ID, IslandImpl::id)
                        .execute();
                List<IslandMemberRow> members = new ArrayList<>();
                for (IslandImpl isl : flags.values()) {
                    for (IslandMember m : isl.membership().members()) {
                        members.add(new IslandMemberRow(isl.id(), m.playerId(), m.roleId(),
                                isl.memberOverrideBitsMap().getOrDefault(m.playerId(), TriStateBitSet.EMPTY), m.joinedAt()));
                    }
                }
                if (!members.isEmpty()) {
                    tx.repo(IslandMemberRowTable.INSTANCE).upsertBatch(members);
                }
            }
            if (!roles.isEmpty()) {
                List<IslandRoleRow> roleRows = new ArrayList<>();
                for (IslandImpl isl : roles.values()) {
                    for (IslandRole role : isl.membership().roles()) {
                        roleRows.add(new IslandRoleRow(role.id(), isl.id(), role.name(), role.priority(),
                                role.linkedTemplateId(), isl.roleOverrideBitsMap().getOrDefault(role.id(), TriStateBitSet.EMPTY)));
                    }
                }
                if (!roleRows.isEmpty()) {
                    tx.repo(IslandRoleRowTable.INSTANCE).upsertBatch(roleRows);
                }
            }
            if (!chunks.isEmpty()) {
                tx.update(IslandRowTable.INSTANCE)
                        .batch(chunks.values())
                        .set(IslandRowTable.DIRTY_CHUNKS_BLOB, isl -> isl.dirtyChunks().serialize())
                        .whereEq(IslandRowTable.ID, IslandImpl::id)
                        .execute();
            }
            if (!meta.isEmpty()) {
                List<IslandMetaRow> upserts = new ArrayList<>();
                List<IslandMetaRowTable.Key> deletes = new ArrayList<>();
                for (var entry : meta.entrySet()) {
                    String val = entry.getValue().value();
                    if (val == null) {
                        deletes.add(entry.getKey());
                    } else {
                        upserts.add(new IslandMetaRow(entry.getKey().island_id(), entry.getKey().meta_key(), val));
                    }
                }
                if (!deletes.isEmpty()) {
                    tx.repo(IslandMetaRowTable.INSTANCE).deleteBatchByIds(deletes);
                }
                if (!upserts.isEmpty()) {
                    tx.repo(IslandMetaRowTable.INSTANCE).upsertBatch(upserts);
                }
            }
            return null;
        } catch (SQLException | RuntimeException | Error failure) {
            dirtyIslandFlags.restoreMissing(flags);
            dirtyRoles.restoreMissing(roles);
            dirtyIslandChunks.restoreMissing(chunks);
            dirtyMeta.restoreMissing(meta);
            throw failure;
        }
    }

    public CompletableFuture<Void> recordPendingPlayerAction(UUID playerId, String action, @Nullable UUID islandId) {
        return pendingActionRepo.upsertAsync(new PendingPlayerActionRow(
                playerId, action, islandId, System.currentTimeMillis()
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<@Nullable PendingPlayerAction> consumePendingPlayerAction(UUID playerId) {
        return database.transactionAsync(tx -> {
            PendingPlayerActionRow row = tx.repo(PendingPlayerActionRowTable.INSTANCE).findById(playerId).orElse(null);
            if (row == null) {
                return null;
            }
            tx.repo(PendingPlayerActionRowTable.INSTANCE).deleteById(playerId);
            return new PendingPlayerAction(row.playerUuid(), row.action(), row.islandId(), row.createdAt());
        });
    }

    public CompletableFuture<Optional<String>> getSystemMeta(String key) {
        return systemMetaRepo.findByIdAsync(key).thenApply(opt -> opt.map(SystemMetaRow::payload));
    }

    public CompletableFuture<Void> setSystemMeta(String key, @Nullable String payload) {
        if (payload == null) {
            return systemMetaRepo.deleteByIdAsync(key).thenApply(ignored -> null);
        }
        return systemMetaRepo.upsertAsync(new SystemMetaRow(key, payload)).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> recordPendingPlayerClear(UUID playerId, CoreConfig.ClearPolicy policy) {
        if (policy == null || !policy.hasAnyClear()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = System.currentTimeMillis();
        return database.transactionAsync(tx -> {
            PendingPlayerClearRow existing = tx.repo(PendingPlayerClearRowTable.INSTANCE).findById(playerId).orElse(null);
            PendingPlayerClearRow merged = new PendingPlayerClearRow(
                    playerId,
                    policy.clearInventory() || (existing != null && existing.clearInv()),
                    policy.clearEnderChest() || (existing != null && existing.clearEc()),
                    policy.clearExperience() || (existing != null && existing.clearExp()),
                    policy.clearEffects() || (existing != null && existing.clearEffects()),
                    policy.resetHealth() || (existing != null && existing.clearHealth()),
                    policy.resetHunger() || (existing != null && existing.clearHunger()),
                    now
            );
            tx.repo(PendingPlayerClearRowTable.INSTANCE).upsert(merged);
            return null;
        });
    }

    public CompletableFuture<@Nullable PendingPlayerClear> consumePendingPlayerClear(UUID playerId) {
        return database.transactionAsync(tx -> {
            PendingPlayerClearRow row = tx.repo(PendingPlayerClearRowTable.INSTANCE).findById(playerId).orElse(null);
            if (row == null) {
                return null;
            }
            tx.repo(PendingPlayerClearRowTable.INSTANCE).deleteById(playerId);
            return new PendingPlayerClear(row.playerUuid(), row.clearInv(), row.clearEc(), row.clearExp(),
                    row.clearEffects(), row.clearHealth(), row.clearHunger(), row.createdAt());
        });
    }

    public CompletableFuture<Void> upsertPlayerProfile(PlayerProfile profile) {
        return playerRepo.upsertAsync(new PlayerRow(
                profile.playerId(), profile.lastName(), profile.preferredLocale(), profile.lastSeen()
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> updateIslandIdentityMeta(
            UUID islandId,
            @Nullable String name,
            @Nullable String description,
            @Nullable Instant lastActiveAt,
            @Nullable Instant deletedAt
    ) {
        return database.writeVoidAsync(tx -> tx.update(IslandRowTable.INSTANCE)
                .set(IslandRowTable.NAME, name)
                .set(IslandRowTable.DESCRIPTION, description)
                .set(IslandRowTable.LAST_ACTIVE_AT, lastActiveAt)
                .set(IslandRowTable.DELETED_AT, deletedAt)
                .where(IslandRowTable.ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> upsertCoop(UUID islandId, IslandCoop coop) {
        return coopRepo.upsertAsync(new IslandCoopRow(
                islandId, coop.playerId(), coop.grantedBy(), coop.templateId(), coop.grantedAt(),
                coop.expiresAt(), coop.revokeOnOwnerOffline(), coop.revokeOnAllMembersOffline(), coop.revokeOnCoopOffline()
        )).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> deleteCoop(UUID islandId, UUID playerId) {
        return coopRepo.deleteByIdAsync(new IslandCoopRowTable.Key(islandId, playerId)).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> clearCoops(UUID islandId) {
        return database.writeVoidAsync(tx -> tx.delete(IslandCoopRowTable.INSTANCE)
                .where(IslandCoopRowTable.ISLAND_ID.eq(islandId))
                .execute());
    }

    public CompletableFuture<Void> saveCrossServerTeleport(UUID playerId, IslandPoint point) {
        return crossServerTpRepo.upsertAsync(new CrossServerTpRow(playerId, point, System.currentTimeMillis()))
                .thenApply(ignored -> null);
    }

    public CompletableFuture<@Nullable IslandPoint> consumeCrossServerTeleport(UUID playerId) {
        return database.transactionAsync(tx -> {
            CrossServerTpRow row = tx.repo(CrossServerTpRowTable.INSTANCE).findById(playerId).orElse(null);
            if (row == null) {
                return null;
            }
            tx.repo(CrossServerTpRowTable.INSTANCE).deleteById(playerId);
            return row.point();
        });
    }

    private static IslandRow snapshotIsland(IslandImpl island) {
        var g = island.geometry();
        var id = island.identity();
        return new IslandRow(
                island.id(), island.gameModeId(), g.primaryWorld(), island.spiralIndex(),
                g.gridX(), g.gridZ(), g.centerX(), g.centerY(), g.centerZ(),
                g.spacingChunks(), g.sizeChunks(), g.maxSizeChunks(),
                island.owner(), id.status(), id.createdAt(),
                HomesCodec.encode(g.homes()),
                island.guestLinkedTemplateId(), island.guestOverrideBits(),
                island.settingLinkedTemplateId(), island.settingOverrideBits(),
                island.dirtyChunks().serialize(),
                id.name(), id.description(), id.lastActiveAt(), id.deletedAt()
        );
    }

    private static IslandImpl hydrateIslandRow(IslandRow row, PermissionRegistryImpl registry) {
        IslandImpl island = new IslandImpl(
                row.id(), row.gameMode(), row.createdAt(), row.status(), row.spiralIndex(),
                row.primaryWorld(), row.gridX(), row.gridZ(), row.centerX(), row.centerY(), row.centerZ(),
                row.spacingChunks(), row.sizeChunks(), row.maxSizeChunks(), row.ownerUuid(), registry
        );
        HomesCodec.decode(row.homesBlob()).forEach((k, v) -> island.geometry().putHome(k, v));
        island.setGuestLinkedTemplateId(row.guestTemplateId());
        island.setGuestOverrideBits(row.guestBits());
        island.setSettingLinkedTemplateId(row.settingTemplateId());
        island.setSettingOverrideBits(row.settingBits());
        island.dirtyChunks().deserialize(row.dirtyChunksBlob());
        island.identity().setName(row.name());
        island.identity().setDescription(row.description());
        if (row.lastActiveAt() != null && row.lastActiveAt().toEpochMilli() > 0) {
            island.identity().setLastActiveAt(row.lastActiveAt());
        }
        if (row.deletedAt() != null && row.deletedAt().toEpochMilli() > 0) {
            island.identity().setDeletedAt(row.deletedAt());
        }
        return island;
    }

    private static RecycledSlotEntry toRecycledSlot(RecycledSlotRow row) {
        String worlds = row.dirtyBiomesWorlds();
        PendingSlotClear pending = new PendingSlotClear(row.pendingClearBlob(),
                worlds == null || worlds.isEmpty() ? Set.of() : Set.of(worlds.split("\n")));
        return new RecycledSlotEntry(row.spiralIndex(), pending, row.recycledAt());
    }

    private static IslandCoop toDomainCoop(IslandCoopRow row) {
        return new IslandCoop(row.playerUuid(), row.grantedBy(), row.templateId(), row.grantedAt(),
                row.expiresAt(), row.revokeOwnerOffline(), row.revokeTeamOffline(), row.revokeCoopOffline());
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
    ) {}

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
                dirtyIslandFlags.pendingCount(),
                dirtyIslandChunks.pendingCount(),
                dirtyRoles.pendingCount(),
                dirtyMeta.pendingCount()
        );
    }

    @Override
    public void close() {
        try {
            flushAllSync();
        } catch (Throwable ignored) {
        }
        database.close();
    }
}
