package com.aether.sky.core.player;

import com.aether.common.cooldown.CooldownManager;
import com.aether.database.TableRepo;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.storage.PlayerCooldownRowTable;
import com.aether.sky.core.storage.SkyTables.PlayerCooldownRow;

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * In-memory cached (via {@link CooldownManager}), SQL-persisted player cooldown service surviving
 * restarts and cluster hops.
 */
public final class CooldownServiceImpl implements CooldownService {

    private final HikariStorageEngine storage;
    private final TableRepo<PlayerCooldownRow, PlayerCooldownRowTable.Key> repo;
    private final CooldownManager cooldowns = new CooldownManager();

    public CooldownServiceImpl(HikariStorageEngine storage) {
        this.storage = storage;
        this.repo = storage.repo(PlayerCooldownRowTable.INSTANCE);
    }

    public void loadAllSync() {
        long now = System.currentTimeMillis();
        try {
            storage.writeVoid(tx -> {
                tx.delete(PlayerCooldownRowTable.INSTANCE)
                        .where(PlayerCooldownRowTable.EXPIRES_AT.lte(now))
                        .execute();
                long loadNow = System.currentTimeMillis();
                tx.select(PlayerCooldownRowTable.INSTANCE)
                        .where(PlayerCooldownRowTable.EXPIRES_AT.gt(now))
                        .forEach(row -> {
                            long rem = row.expiresAt() - loadNow;
                            if (rem > 0L) {
                                cooldowns.setMillis(row.playerUuid(), row.cooldownKey().toLowerCase(Locale.ROOT), rem);
                            }
                        });
            });
        } catch (Throwable ignored) {
        }
    }

    @Override
    public long remainingSeconds(UUID playerId, String key) {
        long remainingMs = cooldowns.remainingMillis(playerId, normalize(key));
        return remainingMs <= 0L ? 0L : (remainingMs + 999L) / 1000L;
    }

    @Override
    public CompletableFuture<Void> setCooldown(UUID playerId, String key, Duration duration) {
        String norm = normalize(key);
        if (duration == null || duration.isZero() || duration.isNegative()) {
            return clearCooldown(playerId, norm);
        }
        long expiresAt = System.currentTimeMillis() + duration.toMillis();
        cooldowns.set(playerId, norm, duration);
        return repo.upsertGroupedAsync(new PlayerCooldownRow(playerId, norm, expiresAt)).thenApply(ignored -> null);
    }

    @Override
    public CompletableFuture<Void> clearCooldown(UUID playerId, String key) {
        String norm = normalize(key);
        cooldowns.clear(playerId, norm);
        return repo.deleteByIdGroupedAsync(new PlayerCooldownRowTable.Key(playerId, norm)).thenApply(ignored -> null);
    }

    @Override
    public CompletableFuture<Void> clearAll(UUID playerId) {
        cooldowns.clearSubject(playerId);
        return storage.writeVoidAsync(tx -> tx.delete(PlayerCooldownRowTable.INSTANCE)
                .where(PlayerCooldownRowTable.PLAYER_UUID.eq(playerId))
                .execute());
    }

    public CompletableFuture<Integer> purgeExpired() {
        long now = System.currentTimeMillis();
        cooldowns.purgeExpired();
        return storage.writeAsync(tx -> tx.delete(PlayerCooldownRowTable.INSTANCE)
                .where(PlayerCooldownRowTable.EXPIRES_AT.lte(now))
                .execute());
    }

    private static String normalize(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
    }
}
