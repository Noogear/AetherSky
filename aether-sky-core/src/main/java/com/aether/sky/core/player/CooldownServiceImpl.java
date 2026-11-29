package com.aether.sky.core.player;

import com.aether.sky.api.player.CooldownService;
import com.aether.sky.core.storage.HikariStorageEngine;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory cached, SQL-persisted player cooldown service surviving restarts and cluster hops.
 */
public final class CooldownServiceImpl implements CooldownService {

    private final HikariStorageEngine storage;
    private final Map<UUID, Map<String, Long>> cache = new ConcurrentHashMap<>();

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
                        while (rs.next()) {
                            UUID pid = UUID.fromString(rs.getString(1));
                            String key = rs.getString(2).toLowerCase(Locale.ROOT);
                            long exp = rs.getLong(3);
                            cache.computeIfAbsent(pid, k -> new ConcurrentHashMap<>()).put(key, exp);
                        }
                    }
                }
            }).join();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public long remainingSeconds(UUID playerId, String key) {
        String norm = normalize(key);
        Map<String, Long> map = cache.get(playerId);
        if (map == null) {
            return 0L;
        }
        Long expiresAt = map.get(norm);
        if (expiresAt == null) {
            return 0L;
        }
        long remainingMs = expiresAt - System.currentTimeMillis();
        if (remainingMs <= 0L) {
            map.remove(norm, expiresAt);
            return 0L;
        }
        return (remainingMs + 999L) / 1000L;
    }

    @Override
    public CompletableFuture<Void> setCooldown(UUID playerId, String key, Duration duration) {
        String norm = normalize(key);
        if (duration == null || duration.isZero() || duration.isNegative()) {
            return clearCooldown(playerId, norm);
        }
        long expiresAt = System.currentTimeMillis() + duration.toMillis();
        cache.computeIfAbsent(playerId, k -> new ConcurrentHashMap<>()).put(norm, expiresAt);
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
        Map<String, Long> map = cache.get(playerId);
        if (map != null) {
            map.remove(norm);
        }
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
        cache.remove(playerId);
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
        cache.values().forEach(map -> map.entrySet().removeIf(e -> e.getValue() <= now));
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
