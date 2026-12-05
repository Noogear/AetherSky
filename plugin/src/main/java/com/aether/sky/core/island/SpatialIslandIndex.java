package com.aether.sky.core.island;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.core.grid.GridMath;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.bukkit.Location;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.StampedLock;

/**
 * Lock-free optimistic-read O(1) spatial index mapping packed grid coordinates to {@link IslandImpl}.
 */
public final class SpatialIslandIndex implements SpatialIndex {

    private static final class WorldGrid {
        final StampedLock lock = new StampedLock();
        final Long2ObjectOpenHashMap<IslandImpl> cells = new Long2ObjectOpenHashMap<>();
        volatile int spacing;

        WorldGrid(int spacing) {
            this.spacing = spacing;
        }

        IslandImpl getAt(int blockX, int blockZ) {
            long stamp = lock.tryOptimisticRead();
            int sp = this.spacing;
            long key = GridMath.pack(GridMath.blockToGridCoord(blockX, sp), GridMath.blockToGridCoord(blockZ, sp));
            IslandImpl candidate = cells.get(key);
            if (!lock.validate(stamp)) {
                stamp = lock.readLock();
                try {
                    sp = this.spacing;
                    key = GridMath.pack(GridMath.blockToGridCoord(blockX, sp), GridMath.blockToGridCoord(blockZ, sp));
                    candidate = cells.get(key);
                } finally {
                    lock.unlockRead(stamp);
                }
            }
            if (candidate != null
                    && candidate.identity().status() == IslandStatus.ACTIVE
                    && candidate.geometry().contains(blockX, blockZ)) {
                return candidate;
            }
            return null;
        }

        void put(IslandImpl island) {
            long stamp = lock.writeLock();
            try {
                this.spacing = island.geometry().spacing();
                long key = GridMath.pack(island.geometry().gridX(), island.geometry().gridZ());
                cells.put(key, island);
            } finally {
                lock.unlockWrite(stamp);
            }
        }

        void remove(IslandImpl island) {
            long stamp = lock.writeLock();
            try {
                long key = GridMath.pack(island.geometry().gridX(), island.geometry().gridZ());
                cells.remove(key, island);
            } finally {
                lock.unlockWrite(stamp);
            }
        }
    }

    private final Map<String, WorldGrid> worlds = new ConcurrentHashMap<>();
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
        WorldGrid grid = worlds.computeIfAbsent(primaryWorld, w -> new WorldGrid(512));
        worlds.put(aliasWorld, grid);
    }

    public void index(IslandImpl island) {
        byId.put(island.id(), island);
        syncActiveStatus(island);
        worlds.computeIfAbsent(island.geometry().primaryWorld(), w -> new WorldGrid(island.geometry().spacing()))
                .put(island);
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
        WorldGrid grid = worlds.get(island.geometry().primaryWorld());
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
        return getIslandAt(location.getWorld().getName(), location.getBlockX(), location.getBlockZ());
    }

    @Override
    public Optional<Island> getIslandAt(String worldName, int blockX, int blockZ) {
        WorldGrid grid = worlds.get(worldName);
        if (grid == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(grid.getAt(blockX, blockZ));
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
