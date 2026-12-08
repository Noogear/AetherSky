package com.aether.sky.addon.warps;

import com.aether.database.IsolationLevel;
import com.aether.database.SchemaMigration;
import com.aether.database.TableRepo;
import com.aether.database.WriteBehindBatcher;
import com.aether.sky.addon.warps.WarpTables.WarpFavoriteRow;
import com.aether.sky.addon.warps.WarpTables.WarpRow;
import com.aether.sky.addon.warps.WarpTables.WarpWhitelistRow;
import com.aether.sky.api.database.DatabaseService;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class WarpRepository {
    private final DatabaseService db;
    private final TableRepo<WarpRow, UUID> warpsRepo;
    private final Map<UUID, WarpRecord> byId = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, UUID>> byIsland = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> publicNames = new ConcurrentHashMap<>();
    private final Set<UUID> sponsored = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<UUID>> favoritesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> playersByFavorite = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> whitelistByWarp = new ConcurrentHashMap<>();
    private final Map<UUID, Long> pendingVisits = new HashMap<>();
    private final WriteBehindBatcher<UUID, Long> visits = new WriteBehindBatcher<>();
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
    private boolean closing;

    WarpRepository(DatabaseService db) {
        this.db = db;
        this.warpsRepo = db.repo(WarpRowTable.INSTANCE);
    }

    void initialize() throws SQLException {
        db.migrate("as_warps", List.of(SchemaMigration.of(2, tx -> {
            tx.exec("DROP TABLE IF EXISTS {{island_warp_favorites}}").execute();
            tx.exec("DROP TABLE IF EXISTS {{island_warp_whitelist}}").execute();
            tx.exec("DROP TABLE IF EXISTS {{island_warps}}").execute();
            tx.ensureTables(WarpRowTable.INSTANCE, WarpFavoriteRowTable.INSTANCE, WarpWhitelistRowTable.INSTANCE);
        })));
        db.read(s -> {
            s.repo(WarpRowTable.INSTANCE).findAll(row -> index(row.toDomain()));
            s.select(WarpFavoriteRowTable.PLAYER_ID, WarpFavoriteRowTable.WARP_ID)
                    .from(WarpFavoriteRowTable.INSTANCE)
                    .forEach((playerId, warpId) -> relation(true, playerId, warpId, true));
            s.select(WarpWhitelistRowTable.PLAYER_ID, WarpWhitelistRowTable.WARP_ID)
                    .from(WarpWhitelistRowTable.INSTANCE)
                    .forEach((playerId, warpId) -> relation(false, playerId, warpId, true));
            return null;
        });
    }

    WarpRecord get(UUID id) { return id == null ? null : byId.get(id); }
    Collection<WarpRecord> all() { return byId.values(); }
    Stream<WarpRecord> publicWarps() {
        return publicNames.values().stream().flatMap(Set::stream).map(byId::get).filter(Objects::nonNull);
    }
    Set<UUID> namedPublic(String name) { return publicNames.getOrDefault(name, Set.of()); }
    Stream<WarpRecord> sponsored() {
        return sponsored.stream().map(byId::get).filter(Objects::nonNull);
    }

    WarpRecord find(UUID island, String name) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? null : get(index.get(WarpRecord.norm(name)));
    }

    List<WarpRecord> island(UUID island) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? List.of() : index.values().stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    int count(UUID island) {
        Map<String, UUID> index = byIsland.get(island);
        return index == null ? 0 : index.size();
    }

    Set<UUID> favorites(UUID player) { return favoritesByPlayer.getOrDefault(player, Set.of()); }
    Set<UUID> whitelist(UUID warp) { return whitelistByWarp.getOrDefault(warp, Set.of()); }
    int favoriteCount(UUID warp) { return playersByFavorite.getOrDefault(warp, Set.of()).size(); }

    synchronized <T> CompletableFuture<T> enqueue(Supplier<CompletableFuture<T>> work) {
        if (closing) return CompletableFuture.failedFuture(new IllegalStateException("Warps closed"));
        return append(work);
    }

    private <T> CompletableFuture<T> append(Supplier<CompletableFuture<T>> work) {
        var predecessor = tail;
        var next = new CompletableFuture<T>();
        tail = next.handle((_, _) -> null);
        predecessor.thenCompose(_ -> work.get()).whenComplete((value, error) -> {
            if (error == null) next.complete(value);
            else next.completeExceptionally(error);
        });
        return next;
    }

    CompletableFuture<Boolean> insert(WarpRecord r, int quota) {
        WarpRow row = WarpRow.from(r);
        return enqueue(() -> db.transactionAsync(IsolationLevel.SERIALIZABLE, tx -> {
            if (quota > 0) {
                long existing = tx.select(WarpRowTable.INSTANCE)
                        .where(WarpRowTable.ISLAND_ID.eq(r.islandId()))
                        .count();
                if (existing >= quota) return false;
            }
            return tx.repo(WarpRowTable.INSTANCE).insert(row) == 1;
        }).thenApply(written -> {
            if (written) index(r);
            return written;
        }));
    }

    CompletableFuture<Boolean> update(WarpRecord before, WarpRecord after) {
        return enqueue(() -> warpsRepo.updateOptimisticAsync(WarpRow.from(before), WarpRow.from(after))
                .thenApply(written -> {
                    if (written) {
                        synchronized (this) {
                            WarpRecord current = get(after.id());
                            index(after.withVisits(current == null ? after.visits() : current.visits()));
                        }
                    }
                    return written;
                }));
    }

    CompletableFuture<Boolean> delete(UUID id, boolean entireIsland) {
        return enqueue(() -> db.transactionAsync(tx -> {
            if (entireIsland) {
                List<UUID> warpIds = tx.select(WarpRowTable.WARP_ID)
                        .from(WarpRowTable.INSTANCE)
                        .where(WarpRowTable.ISLAND_ID.eq(id))
                        .list();
                if (warpIds.isEmpty()) return false;
                tx.delete(WarpFavoriteRowTable.INSTANCE).executeBatchBy(WarpFavoriteRowTable.WARP_ID, warpIds);
                tx.delete(WarpWhitelistRowTable.INSTANCE).executeBatchBy(WarpWhitelistRowTable.WARP_ID, warpIds);
                return tx.delete(WarpRowTable.INSTANCE).where(WarpRowTable.ISLAND_ID.eq(id)).execute() > 0;
            }
            tx.delete(WarpFavoriteRowTable.INSTANCE).where(WarpFavoriteRowTable.WARP_ID.eq(id)).execute();
            tx.delete(WarpWhitelistRowTable.INSTANCE).where(WarpWhitelistRowTable.WARP_ID.eq(id)).execute();
            return tx.repo(WarpRowTable.INSTANCE).deleteById(id) > 0;
        }).thenApply(deleted -> {
            evict(id, entireIsland);
            return deleted;
        }));
    }

    CompletableFuture<Boolean> setRelation(boolean favorite, UUID player, UUID warp, Boolean requested) {
        return enqueue(() -> db.transactionAsync(tx -> {
            if (!tx.repo(WarpRowTable.INSTANCE).existsById(warp)) {
                throw new SQLException("Warp does not exist");
            }
            if (favorite) {
                var key = new WarpFavoriteRowTable.Key(player, warp);
                var repo = tx.repo(WarpFavoriteRowTable.INSTANCE);
                boolean exists = repo.existsById(key);
                boolean present = requested == null ? !exists : requested;
                if (present && !exists) repo.insert(new WarpFavoriteRow(player, warp, Instant.now()));
                else if (!present && exists) repo.deleteById(key);
                return present;
            }
            var key = new WarpWhitelistRowTable.Key(warp, player);
            var repo = tx.repo(WarpWhitelistRowTable.INSTANCE);
            boolean exists = repo.existsById(key);
            boolean present = requested == null ? !exists : requested;
            if (present && !exists) repo.insert(new WarpWhitelistRow(warp, player, Instant.now()));
            else if (!present && exists) repo.deleteById(key);
            return present;
        }).thenApply(present -> {
            relation(favorite, player, warp, present);
            return present;
        }));
    }

    CompletableFuture<Void> reload(UUID warp) {
        return enqueue(() -> warpsRepo.findByIdAsync(warp).thenAccept(opt -> {
            synchronized (this) {
                if (opt.isEmpty()) evict(warp, false);
                else {
                    WarpRecord record = opt.get().toDomain();
                    index(record.withVisits(record.visits() + pendingVisits.getOrDefault(warp, 0L)));
                }
            }
        }));
    }

    CompletableFuture<Void> reloadRelation(boolean favorite, UUID player, UUID warp) {
        return enqueue(() -> db.readAsync(s -> {
            boolean present = favorite
                    ? s.repo(WarpFavoriteRowTable.INSTANCE).existsById(new WarpFavoriteRowTable.Key(player, warp))
                    : s.repo(WarpWhitelistRowTable.INSTANCE).existsById(new WarpWhitelistRowTable.Key(warp, player));
            WarpRecord missing = present && get(warp) == null
                    ? s.repo(WarpRowTable.INSTANCE).findById(warp).map(WarpRow::toDomain).orElse(null)
                    : null;
            return new ReconciledRelation(present, missing);
        }).thenAccept(result -> {
            if (result.missing() != null) index(result.missing());
            relation(favorite, player, warp, result.present());
        }));
    }

    private record ReconciledRelation(boolean present, WarpRecord missing) {}

    CompletableFuture<Void> evictIsland(UUID island) {
        return enqueue(() -> {
            evict(island, true);
            return CompletableFuture.completedFuture(null);
        });
    }

    CompletableFuture<List<WarpRecord>> activeSponsors(Instant now) {
        return db.readAsync(s -> s.select(WarpRowTable.INSTANCE)
                .where(WarpRowTable.SPONSORED_UNTIL.gt(now))
                .orderBy(WarpRowTable.SPONSORED_UNTIL, false)
                .list().stream().map(WarpRow::toDomain).toList());
    }

    CompletableFuture<Boolean> updateSponsor(WarpRecord before, WarpRecord after, int slots, long deadline) {
        return enqueue(() -> db.transactionAsync(IsolationLevel.SERIALIZABLE, tx -> {
            if (System.nanoTime() >= deadline) return false;
            Instant now = Instant.now();
            if (!before.isSponsored(now)) {
                long active = tx.select(WarpRowTable.INSTANCE)
                        .where(WarpRowTable.SPONSORED_UNTIL.gt(now))
                        .count();
                if (active >= slots) return false;
            }
            boolean ok = tx.update(WarpRowTable.INSTANCE)
                    .set(WarpRowTable.SPONSORED_UNTIL, after.sponsoredUntil())
                    .set(WarpRowTable.UPDATED_AT, after.updatedAt())
                    .where(WarpRowTable.WARP_ID.eq(before.id())
                            .and(WarpRowTable.UPDATED_AT.eq(before.updatedAt()))
                            .and(WarpRowTable.IS_PUBLIC.isTrue())
                            .and(WarpRowTable.IS_LOCKED.isFalse()))
                    .execute() == 1;
            if (System.nanoTime() >= deadline) throw new SQLException("Sponsorship lease expired");
            return ok;
        }).thenApply(written -> {
            if (written) {
                synchronized (this) {
                    WarpRecord current = get(after.id());
                    index(after.withVisits(current == null ? after.visits() : current.visits()));
                }
            }
            return written;
        }));
    }

    synchronized boolean visit(UUID id) {
        WarpRecord current = get(id);
        if (closing || current == null || current.visits() == Long.MAX_VALUE) return false;
        long pending = pendingVisits.merge(id, 1L, Long::sum);
        visits.markDirty(id, pending);
        byId.put(id, current.withVisits(current.visits() + 1));
        return true;
    }

    CompletableFuture<Set<UUID>> flush() { return enqueue(this::flushQueued); }

    synchronized void expireSponsors(Instant now) {
        sponsored.removeIf(id -> {
            WarpRecord warp = get(id);
            return warp == null || !warp.isSponsored(now);
        });
    }

    private CompletableFuture<Set<UUID>> flushQueued() {
        var batch = new HashMap<UUID, Long>();
        synchronized (this) {
            visits.flushAll(batch::putAll);
            batch.keySet().retainAll(pendingVisits.keySet());
        }
        if (batch.isEmpty()) return CompletableFuture.completedFuture(Set.of());
        return db.transactionAsync(tx -> {
            tx.update(WarpRowTable.INSTANCE)
                    .batch(batch.entrySet())
                    .add(WarpRowTable.VISITS, Map.Entry::getValue)
                    .whereEq(WarpRowTable.WARP_ID, Map.Entry::getKey)
                    .execute();
            return null;
        }).whenComplete((_, error) -> {
            synchronized (this) {
                batch.forEach((id, delta) -> {
                    Long pending = pendingVisits.get(id);
                    if (pending == null) return;
                    long remainder = error == null ? pending - delta : pending;
                    if (remainder == 0) pendingVisits.remove(id);
                    else {
                        pendingVisits.put(id, remainder);
                        visits.markDirty(id, remainder);
                    }
                });
            }
        }).thenApply(_ -> batch.keySet());
    }

    CompletableFuture<Set<UUID>> close() {
        synchronized (this) {
            closing = true;
            return append(this::flushQueued);
        }
    }

    private synchronized void index(WarpRecord record) {
        WarpRecord old = byId.put(record.id(), record);
        var names = byIsland.computeIfAbsent(record.islandId(), _ -> new ConcurrentHashMap<>());
        if (old != null && !old.normName().equals(record.normName())) {
            names.remove(old.normName(), record.id());
            set(publicNames, old.normName(), record.id(), false);
        }
        names.put(record.normName(), record.id());
        if (old == null || old.isPublic() != record.isPublic() || !old.normName().equals(record.normName())) {
            set(publicNames, record.normName(), record.id(), record.isPublic());
        }
        if (!record.isSponsored(Instant.now())) sponsored.remove(record.id());
        else sponsored.add(record.id());
    }

    private synchronized void evict(UUID id, boolean entireIsland) {
        if (entireIsland) {
            for (WarpRecord warp : island(id)) evict(warp.id(), false);
            return;
        }
        WarpRecord removed = byId.remove(id);
        if (removed != null) {
            set(publicNames, removed.normName(), id, false);
            sponsored.remove(id);
            var names = byIsland.get(removed.islandId());
            if (names != null) {
                names.remove(removed.normName(), id);
                if (names.isEmpty()) byIsland.remove(removed.islandId());
            }
        }
        Set<UUID> players = playersByFavorite.remove(id);
        if (players != null) for (UUID player : players) set(favoritesByPlayer, player, id, false);
        whitelistByWarp.remove(id);
        pendingVisits.remove(id);
    }

    private void relation(boolean favorite, UUID player, UUID warp, boolean present) {
        if (present && get(warp) == null) return;
        if (favorite) {
            set(favoritesByPlayer, player, warp, present);
            set(playersByFavorite, warp, player, present);
        } else {
            set(whitelistByWarp, warp, player, present);
        }
    }

    private static <K> void set(Map<K, Set<UUID>> index, K key, UUID value, boolean present) {
        if (present) index.computeIfAbsent(key, _ -> ConcurrentHashMap.newKeySet()).add(value);
        else index.computeIfPresent(key, (_, entries) -> {
            entries.remove(value);
            return entries.isEmpty() ? null : entries;
        });
    }
}
