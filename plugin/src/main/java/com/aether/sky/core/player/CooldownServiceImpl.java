package com.aether.sky.core.player;

import com.aether.common.cooldown.CooldownManager;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.core.storage.HikariStorageEngine;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
    private final CooldownManager cooldowns = new CooldownManager();

    public CooldownServiceImpl(HikariStorageEngine storage) {
        this.storage = storage;
    }

    public void loadAllSync() {
        String p = storage.tablePrefix();
        long now = System.currentTimeMillis();
        try {
            storage.executeAsync(conn -> {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM " + p + "player_cooldowns WHERE expires_at <= ?")) {
                    del.setLong(1, now);
                    del.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT player_uuid, cooldown_key, expires_at FROM " + p + "player_cooldowns WHERE expires_at > ?")) {
                    ps.setLong(1, now);
                    try (ResultSet rs = ps.executeQuery()) {
                        long loadNow = System.currentTimeMillis();
                        while (rs.next()) {
                            UUID pid = UUID.fromString(rs.getString(1));
                            String key = rs.getString(2).toLowerCase(Locale.ROOT);
                            long rem = rs.getLong(3) - loadNow;
                            if (rem > 0L) {
                                cooldowns.setMillis(pid, key, rem);
                            }
                        }
                    }
                }
            }).join();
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
        String p = storage.tablePrefix();
        return storage.executeAsync(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE " + p + "player_cooldowns SET expires_at = ? WHERE player_uuid = ? AND cooldown_key = ?")) {
                upd.setLong(1, expiresAt);
                upd.setString(2, playerId.toString());
                upd.setString(3, norm);
                if (upd.executeUpdate() == 0) {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO " + p + "player_cooldowns (player_uuid, cooldown_key, expires_at) VALUES (?, ?, ?)")) {
                        ins.setString(1, playerId.toString());
                        ins.setString(2, norm);
                        ins.setLong(3, expiresAt);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    @Override
    public CompletableFuture<Void> clearCooldown(UUID playerId, String key) {
        String norm = normalize(key);
        cooldowns.clear(playerId, norm);
        String p = storage.tablePrefix();
        return storage.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "player_cooldowns WHERE player_uuid = ? AND cooldown_key = ?")) {
                ps.setString(1, playerId.toString());
                ps.setString(2, norm);
                ps.executeUpdate();
            }
        });
    }

    @Override
    public CompletableFuture<Void> clearAll(UUID playerId) {
        cooldowns.clearSubject(playerId);
        String p = storage.tablePrefix();
        return storage.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "player_cooldowns WHERE player_uuid = ?")) {
                ps.setString(1, playerId.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> purgeExpired() {
        long now = System.currentTimeMillis();
        cooldowns.purgeExpired();
        String p = storage.tablePrefix();
        return storage.queryAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "player_cooldowns WHERE expires_at <= ?")) {
                ps.setLong(1, now);
                return ps.executeUpdate();
            }
        });
    }

    private static String normalize(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
    }
}
