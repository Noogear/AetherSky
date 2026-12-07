package com.aether.sky.core.island;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.core.grid.GridMath;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Sharded immutable spatial index mapping packed grid coordinates to {@link IslandImpl}.
 */
public final class SpatialIslandIndex implements SpatialIndex {

    private record Cell(long key, IslandImpl island) {}

    private static final class CellShard {
        private volatile Cell[] cells = new Cell[0];

        private static int find(Cell[] snapshot, long key) {
            int low = 0;
            int high = snapshot.length - 1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                long found = snapshot[mid].key();
                if (found < key) low = mid + 1;
                else if (found > key) high = mid - 1;
                else return mid;
            }
            return ~low;
        }

        IslandImpl get(long key) {
            Cell[] snapshot = cells;
            int at = find(snapshot, key);
            return at < 0 ? null : snapshot[at].island();
        }

        synchronized void put(long key, IslandImpl island) {
            Cell[] previous = cells;
            int at = find(previous, key);
            Cell[] updated;
            if (at >= 0) {
                updated = previous.clone();
            } else {
                at = ~at;
                updated = Arrays.copyOf(previous, previous.length + 1);
                System.arraycopy(previous, at, updated, at + 1, previous.length - at);
            }
            updated[at] = new Cell(key, island);
            cells = updated;
        }

        synchronized void remove(long key, IslandImpl island) {
            Cell[] previous = cells;
            int at = find(previous, key);
            if (at < 0 || previous[at].island() != island) return;
            Cell[] updated = Arrays.copyOf(previous, previous.length - 1);
            System.arraycopy(previous, at + 1, updated, at, updated.length - at);
            cells = updated;
        }
    }

    private static final class WorldGrid {
        private final CellShard[] shards = new CellShard[64];
        private record Spacing(int chunks, int shift) {}
        private record ChunkCacheEntry(long key, int epoch, @Nullable IslandImpl island) {}
        private final AtomicReferenceArray<ChunkCacheEntry> cache = new AtomicReferenceArray<>(2048);
        private final AtomicInteger epoch = new AtomicInteger(1);
        private volatile @Nullable Spacing spacing;

        WorldGrid() {
            Arrays.setAll(shards, index -> new CellShard());
        }

        synchronized void initializeSpacing(int chunks) {
            if (spacing == null) {
                spacing = new Spacing(chunks, GridMath.spacingShift(chunks));
            } else if (spacing.chunks() != chunks) {
                throw new IllegalArgumentException("Conflicting island spacing in one world: " + chunks);
            }
        }

        private static int hash(long key) {
            long mixed = (key ^ (key >>> 33)) * 0xff51afd7ed558ccdL;
            mixed = (mixed ^ (mixed >>> 33)) * 0xc4ceb9fe1a85ec53L;
            return (int) (mixed ^ (mixed >>> 33));
        }

        private CellShard shard(long key) {
            return shards[hash(key) & (shards.length - 1)];
        }

        IslandImpl getAtChunk(int chunkX, int chunkZ) {
            Spacing sp = spacing;
            if (sp == null) return null;
            int revision = epoch.get();
            long chunkKey = GridMath.pack(chunkX, chunkZ);
            int slot = hash(chunkKey) & (cache.length() - 1);
            ChunkCacheEntry cached = cache.get(slot);
            if (cached != null && cached.epoch() == revision && cached.key() == chunkKey) {
                return cached.island();
            }
            int shift = sp.shift();
            int gx = shift >= 0 ? chunkX >> shift : Math.floorDiv(chunkX, sp.chunks());
            int gz = shift >= 0 ? chunkZ >> shift : Math.floorDiv(chunkZ, sp.chunks());
            long key = GridMath.pack(gx, gz);
            IslandImpl candidate = shard(key).get(key);
            IslandImpl hit = candidate != null && candidate.identity().status() == IslandStatus.ACTIVE
                    && candidate.geometry().containsChunk(chunkX, chunkZ) ? candidate : null;
            if (epoch.get() == revision) {
                cache.lazySet(slot, new ChunkCacheEntry(chunkKey, revision, hit));
            }
            return hit;
        }

        void put(IslandImpl island) {
            var geometry = island.geometry();
            long key = GridMath.pack(geometry.gridX(), geometry.gridZ());
            shard(key).put(key, island);
        }

        void remove(IslandImpl island) {
            var geometry = island.geometry();
            long key = GridMath.pack(geometry.gridX(), geometry.gridZ());
            shard(key).remove(key, island);
            epoch.incrementAndGet();
        }
    }

    private static String worldKey(String name) { return name.toLowerCase(Locale.ROOT); }

    private final Map<String, WorldGrid> worldsByLowerName = new ConcurrentHashMap<>();
    private final Map<String, WorldGrid> worldsByExactName = new ConcurrentHashMap<>();
    private final Map<UUID, WorldGrid> worldsByUid = new ConcurrentHashMap<>();

    private WorldGrid worldGrid(String name) {
        WorldGrid exact = worldsByExactName.get(name);
        return exact != null ? exact : worldsByLowerName.get(worldKey(name));
    }

    private WorldGrid worldGrid(World world) {
        UUID uid = world.getUID();
        WorldGrid grid = uid == null ? null : worldsByUid.get(uid);
        if (grid != null) return grid;
        grid = worldGrid(world.getName());
        if (grid != null && uid != null) {
            worldsByUid.putIfAbsent(uid, grid);
        }
        return grid;
    }
    private final Map<UUID, IslandImpl> byId = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> byMember = new ConcurrentHashMap<>();
    private final Set<UUID> activeIslandIds = ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> playerCurrentIsland = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> playersByIsland = new ConcurrentHashMap<>();

    @Override
    public void registerWorldAlias(String primaryWorld, String aliasWorld) {
        if (primaryWorld == null || aliasWorld == null || primaryWorld.equals(aliasWorld)) {
            return;
        }
        WorldGrid grid = worldsByLowerName.computeIfAbsent(worldKey(primaryWorld), w -> new WorldGrid());
        WorldGrid existing = worldsByLowerName.putIfAbsent(worldKey(aliasWorld), grid);
        if (existing != null && existing != grid) {
            throw new IllegalArgumentException("Island world alias already registered: " + aliasWorld);
        }
        worldsByExactName.put(primaryWorld, grid);
        worldsByExactName.put(aliasWorld, grid);
    }

    void initializeWorldSpacing(String world, int spacingChunks) {
        WorldGrid grid = worldsByLowerName.computeIfAbsent(worldKey(world), ignored -> new WorldGrid());
        grid.initializeSpacing(spacingChunks);
        worldsByExactName.put(world, grid);
    }

    public void index(IslandImpl island) {
        String world = island.geometry().primaryWorld();
        initializeWorldSpacing(world, island.geometry().spacingChunks());
        byId.put(island.id(), island);
        worldsByExactName.get(world).put(island);
        syncActiveStatus(island);
        indexMember(island.owner(), island.id());
        island.membership().members().forEach(m -> indexMember(m.playerId(), island.id()));
    }

    public void syncActiveStatus(IslandImpl island) {
        if (island == null) {
            return;
        }
        if (island.identity().status() == IslandStatus.ACTIVE) {
            activeIslandIds.add(island.id());
        } else {
            activeIslandIds.remove(island.id());
        }
        notifyGeometryChanged(island);
    }

    public void notifyGeometryChanged(IslandImpl island) {
        WorldGrid grid = worldGrid(island.geometry().primaryWorld());
        if (grid != null) grid.epoch.incrementAndGet();
    }

    public void unindex(IslandImpl island) {
        byId.remove(island.id());
        activeIslandIds.remove(island.id());
        Set<UUID> occupants = playersByIsland.remove(island.id());
        if (occupants != null) {
            for (UUID pid : occupants) {
                playerCurrentIsland.remove(pid, island.id());
            }
        }
        WorldGrid grid = worldGrid(island.geometry().primaryWorld());
        if (grid != null) {
            grid.remove(island);
        }
        unindexMember(island.owner(), island.id());
        island.membership().members().forEach(m -> unindexMember(m.playerId(), island.id()));
    }

    public void indexMember(UUID playerId, UUID islandId) {
        byMember.computeIfAbsent(playerId, p -> ConcurrentHashMap.newKeySet()).add(islandId);
    }

    public void unindexMember(UUID playerId, UUID islandId) {
        Set<UUID> set = byMember.get(playerId);
        if (set != null) {
            set.remove(islandId);
            if (set.isEmpty()) {
                byMember.remove(playerId, set);
            }
        }
    }

    public Optional<IslandImpl> getInternalById(UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    public Collection<IslandImpl> allInternalIslands() {
        return Collections.unmodifiableCollection(byId.values());
    }

    @Override
    public Optional<Island> getIslandAt(Location location) {
        if (location == null || location.getWorld() == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(findIslandAtBlock(location.getWorld(), location.getBlockX(), location.getBlockZ()));
    }

    @Override
    public Optional<Island> getIslandAt(String worldName, int blockX, int blockZ) {
        return Optional.ofNullable(findIslandAtChunk(worldName, blockX >> 4, blockZ >> 4));
    }

    @Override
    public @Nullable Island findIslandAtChunk(String worldName, int chunkX, int chunkZ) {
        WorldGrid grid = worldGrid(worldName);
        return grid == null ? null : grid.getAtChunk(chunkX, chunkZ);
    }

    @Override
    public @Nullable Island findIslandAtChunk(World world, int chunkX, int chunkZ) {
        WorldGrid grid = worldGrid(world);
        return grid == null ? null : grid.getAtChunk(chunkX, chunkZ);
    }

    @Override
    public int worldGeometryEpoch(String worldName) {
        WorldGrid grid = worldGrid(worldName);
        return grid == null ? 0 : grid.epoch.get();
    }

    @Override
    public int worldGeometryEpoch(World world) {
        WorldGrid grid = worldGrid(world);
        return grid == null ? 0 : grid.epoch.get();
    }

    @Override
    public Optional<Island> getIslandById(UUID islandId) {
        return Optional.ofNullable(byId.get(islandId));
    }

    @Override
    public Collection<Island> getIslandsByMember(UUID playerId) {
        Set<UUID> ids = byMember.get(playerId);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Island> result = new java.util.ArrayList<>(ids.size());
        for (UUID id : ids) {
            IslandImpl island = byId.get(id);
            if (island != null && island.identity().status() != IslandStatus.DELETED) {
                result.add(island);
            }
        }
        return Collections.unmodifiableList(result);
    }

    @Override
    public Optional<Island> getIslandByMember(UUID playerId, String gameModeId) {
        Set<UUID> ids = byMember.get(playerId);
        if (ids == null) {
            return Optional.empty();
        }
        for (UUID id : ids) {
            IslandImpl island = byId.get(id);
            if (island != null
                    && island.identity().status() != IslandStatus.DELETED
                    && island.gameModeId().equals(gameModeId)) {
                return Optional.of(island);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<Island> getIslandByOwner(UUID ownerId, String gameModeId) {
        Set<UUID> ids = byMember.get(ownerId);
        if (ids == null) {
            return Optional.empty();
        }
        for (UUID id : ids) {
            IslandImpl island = byId.get(id);
            if (island != null
                    && island.identity().status() != IslandStatus.DELETED
                    && island.gameModeId().equals(gameModeId)
                    && island.owner().equals(ownerId)) {
                return Optional.of(island);
            }
        }
        return Optional.empty();
    }

    @Override
    public Collection<Island> allActiveIslands() {
        return byId.values().stream()
                .filter(i -> i.identity().status() == IslandStatus.ACTIVE)
                .<Island>map(i -> i)
                .toList();
    }

    @Override
    public int activeIslandCount() {
        return activeIslandIds.size();
    }

    @Override
    public boolean hasIslandContext(UUID playerId) {
        if (playerId == null) return false;
        Set<UUID> memberships = byMember.get(playerId);
        return playerCurrentIsland.containsKey(playerId) || memberships != null && !memberships.isEmpty();
    }

    @Override
    public Optional<Island> getCurrentIslandOf(UUID playerId) {
        if (playerId == null) {
            return Optional.empty();
        }
        UUID islandId = playerCurrentIsland.get(playerId);
        if (islandId == null) {
            return Optional.empty();
        }
        IslandImpl island = byId.get(islandId);
        return (island != null && island.identity().status() == IslandStatus.ACTIVE)
                ? Optional.of(island)
                : Optional.empty();
    }

    @Override
    public Set<UUID> getPlayersOnIsland(UUID islandId) {
        if (islandId == null) {
            return Set.of();
        }
        Set<UUID> set = playersByIsland.get(islandId);
        return set != null ? Collections.unmodifiableSet(set) : Set.of();
    }

    @Override
    public int countVisitorsOnIsland(Island island) {
        if (island == null) {
            return 0;
        }
        Set<UUID> occupants = playersByIsland.get(island.id());
        if (occupants == null || occupants.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (UUID pid : occupants) {
            if (!island.membership().isTrusted(pid)) {
                count++;
            }
        }
        return count;
    }

    @Override
    public void updatePlayerPresence(UUID playerId, @Nullable UUID islandId) {
        if (playerId == null) {
            return;
        }
        UUID prev = islandId != null
                ? playerCurrentIsland.put(playerId, islandId)
                : playerCurrentIsland.remove(playerId);
        if (Objects.equals(prev, islandId)) {
            return;
        }
        if (prev != null) {
            playersByIsland.computeIfPresent(prev, (id, set) -> {
                set.remove(playerId);
                return set.isEmpty() ? null : set;
            });
        }
        if (islandId != null) {
            playersByIsland.computeIfAbsent(islandId, id -> ConcurrentHashMap.newKeySet()).add(playerId);
        }
    }
}
