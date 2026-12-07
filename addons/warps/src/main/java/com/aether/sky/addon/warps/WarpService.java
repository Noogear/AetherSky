package com.aether.sky.addon.warps;

import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.island.Island;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Persisted and in-memory cached island warp registry backed by {@link DatabaseService#migrate}.
 */
public final class WarpService implements Listener {

    public static final String ADMIN_BYPASS = SkyPermissions.BYPASS_PROTECTION;

    public enum SetWarpStatus {
        SUCCESS,
        PUBLIC_DISABLED,
        OUT_OF_BOUNDS,
        MAX_WARPS_REACHED,
        INSUFFICIENT_FUNDS,
        ECONOMY_UNAVAILABLE,
        BANK_NO_PERMISSION,
        CANCELLED,
        ERROR
    }

    public record SetWarpOutcome(SetWarpStatus status, @Nullable WarpRecord warp, @Nullable String detail) {
        public boolean isSuccess() {
            return status == SetWarpStatus.SUCCESS;
        }
    }

    private final AetherSkyProvider api;
    private final Supplier<WarpsConfig> configSupplier;
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<String, WarpRecord>> byIsland = new ConcurrentHashMap<>();

    public WarpService(AetherSkyProvider api, Supplier<WarpsConfig> configSupplier) {
        this.api = api;
        this.configSupplier = configSupplier != null ? configSupplier : () -> WarpsConfig.DEFAULTS;
    }

    public void initializeAndHydrate() throws SQLException {
        DatabaseService db = api.database();
        db.migrate("as_warps", List.of(new DatabaseService.SchemaMigrationStep() {
            @Override
            public int version() {
                return 1;
            }

            @Override
            public void apply(Connection conn, DatabaseService.SqlDialectKind dialect, String prefix) throws SQLException {
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "island_warps ("
                            + "island_id VARCHAR(36) NOT NULL,"
                            + "warp_name VARCHAR(64) NOT NULL,"
                            + "world_name VARCHAR(64) NOT NULL,"
                            + "x DOUBLE PRECISION NOT NULL,"
                            + "y DOUBLE PRECISION NOT NULL,"
                            + "z DOUBLE PRECISION NOT NULL,"
                            + "yaw REAL NOT NULL,"
                            + "pitch REAL NOT NULL,"
                            + "is_public INTEGER NOT NULL DEFAULT 0,"
                            + "created_at BIGINT NOT NULL,"
                            + "PRIMARY KEY (island_id, warp_name)"
                            + ")");
                    SchemaMigrator.ensureIndex(conn, SqlDialect.valueOf(dialect.name()), prefix + "island_warps",
                            "idx_" + prefix + "warps_public", false, "is_public");
                }
            }
        }));
        reloadCacheSync();
    }

    public void reloadCacheSync() throws SQLException {
        DatabaseService db = api.database();
        String p = db.tablePrefix();
        ConcurrentHashMap<UUID, ConcurrentHashMap<String, WarpRecord>> fresh = new ConcurrentHashMap<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT island_id, warp_name, world_name, x, y, z, yaw, pitch, is_public, created_at FROM "
                             + p + "island_warps");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID islandId = UUID.fromString(rs.getString(1));
                String name = rs.getString(2);
                WarpRecord rec = new WarpRecord(
                        islandId,
                        name,
                        rs.getString(3),
                        rs.getDouble(4),
                        rs.getDouble(5),
                        rs.getDouble(6),
                        rs.getFloat(7),
                        rs.getFloat(8),
                        rs.getInt(9) != 0,
                        Instant.ofEpochMilli(rs.getLong(10))
                );
                fresh.computeIfAbsent(islandId, ignored -> new ConcurrentHashMap<>())
                        .put(norm(name), rec);
            }
        }
        byIsland.clear();
        byIsland.putAll(fresh);
    }

    public int countWarps(UUID islandId) {
        Map<String, WarpRecord> map = byIsland.get(islandId);
        return map != null ? map.size() : 0;
    }

    public int countPublicWarps(UUID islandId) {
        Map<String, WarpRecord> map = byIsland.get(islandId);
        if (map == null || map.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (WarpRecord rec : map.values()) {
            if (rec.isPublic()) {
                count++;
            }
        }
        return count;
    }

    public List<WarpRecord> listWarps(UUID islandId) {
        Map<String, WarpRecord> map = byIsland.get(islandId);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        return map.values().stream()
                .sorted(Comparator.comparing(WarpRecord::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public List<WarpRecord> listPublicWarps() {
        List<WarpRecord> out = new ArrayList<>();
        for (Map<String, WarpRecord> map : byIsland.values()) {
            for (WarpRecord rec : map.values()) {
                if (rec.isPublic()) {
                    out.add(rec);
                }
            }
        }
        out.sort(Comparator.comparing(WarpRecord::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    public Optional<WarpRecord> getWarp(UUID islandId, String name) {
        if (islandId == null || name == null || name.isBlank()) {
            return Optional.empty();
        }
        Map<String, WarpRecord> map = byIsland.get(islandId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(norm(name)));
    }

    public CompletableFuture<SetWarpOutcome> setWarp(
            Island island,
            Player actor,
            String rawName,
            Location location,
            boolean isPublic
    ) {
        return setWarp(island, actor, rawName, location, isPublic, false);
    }

    public CompletableFuture<SetWarpOutcome> setWarp(
            Island island,
            Player actor,
            String rawName,
            Location location,
            boolean isPublic,
            boolean adminBypass
    ) {
        WarpsConfig cfg = configSupplier.get();
        if (isPublic && !cfg.allowPublicWarps()) {
            return CompletableFuture.completedFuture(new SetWarpOutcome(SetWarpStatus.PUBLIC_DISABLED, null, null));
        }
        if (location.getWorld() == null
                || !island.geometry().contains(location.getBlockX(), location.getBlockZ())) {
            return CompletableFuture.completedFuture(new SetWarpOutcome(SetWarpStatus.OUT_OF_BOUNDS, null, null));
        }

        String trimmed = rawName.trim();
        if (trimmed.length() > 64) {
            trimmed = trimmed.substring(0, 64);
        }
        String key = norm(trimmed);
        Map<String, WarpRecord> existing = byIsland.getOrDefault(island.id(), new ConcurrentHashMap<>());
        boolean isNew = !existing.containsKey(key);
        boolean bypassLimits = adminBypass || actor.hasPermission(SkyPermissions.BYPASS_LIMITS);
        int maxAllowed = bypassLimits
                ? Integer.MAX_VALUE
                : api.quotas().resolveQuota(actor, island, "warps", "count", cfg.maxWarpsPerIsland());
        if (isNew && maxAllowed > 0 && existing.size() >= maxAllowed) {
            return CompletableFuture.completedFuture(
                    new SetWarpOutcome(SetWarpStatus.MAX_WARPS_REACHED, null, String.valueOf(maxAllowed)));
        }

        double baseFee = isNew ? Math.max(0.0, cfg.createWarpCost()) : 0.0;
        boolean async = Bukkit.getServer() != null && !Bukkit.isPrimaryThread();
        WarpPreSetEvent pre = new WarpPreSetEvent(
                island, actor, trimmed, location, isPublic, isNew, adminBypass, baseFee, async);
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().callEvent(pre);
        }
        if (pre.isCancelled()) {
            return CompletableFuture.completedFuture(
                    new SetWarpOutcome(SetWarpStatus.CANCELLED, null, pre.cancelReason()));
        }

        EconomyService eco = api.economy();
        var charge = eco.charge(chargeRequest(island, actor, adminBypass, isNew ? pre.cost() : 0));
        if (!charge.isOk()) {
            var status = switch (charge.status()) {
                case ECONOMY_UNAVAILABLE -> SetWarpStatus.ECONOMY_UNAVAILABLE;
                case BANK_NO_PERMISSION -> SetWarpStatus.BANK_NO_PERMISSION;
                case INSUFFICIENT_FUNDS -> SetWarpStatus.INSUFFICIENT_FUNDS;
                default -> SetWarpStatus.ERROR;
            };
            return CompletableFuture.completedFuture(new SetWarpOutcome(status, null, charge.formattedRequired()));
        }

        WarpRecord record = new WarpRecord(
                island.id(),
                trimmed,
                location.getWorld().getName(),
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch(),
                isPublic,
                Instant.now()
        );
        return upsertSyncAsync(record).handle((ignored, err) -> {
            if (err != null) {
                eco.refund(charge.receipt(), "warp-write-failed");
                return new SetWarpOutcome(SetWarpStatus.ERROR, null, err.getMessage());
            }
            byIsland.computeIfAbsent(island.id(), id -> new ConcurrentHashMap<>()).put(key, record);
            invalidatePlaceholders(island.id());
            return new SetWarpOutcome(SetWarpStatus.SUCCESS, record, null);
        });
    }

    public CompletableFuture<Boolean> setPublic(UUID islandId, String name, boolean nextPublic) {
        if (nextPublic && !configSupplier.get().allowPublicWarps()) {
            return CompletableFuture.completedFuture(false);
        }
        Optional<WarpRecord> opt = getWarp(islandId, name);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        WarpRecord updated = opt.get().withPublic(nextPublic);
        return upsertSyncAsync(updated).thenApply(v -> {
            byIsland.computeIfAbsent(islandId, id -> new ConcurrentHashMap<>())
                    .put(norm(updated.name()), updated);
            invalidatePlaceholders(islandId);
            return true;
        });
    }

    public CompletableFuture<Boolean> deleteWarp(UUID islandId, String name) {
        String key = norm(name);
        Map<String, WarpRecord> map = byIsland.get(islandId);
        if (map == null || !map.containsKey(key)) {
            return CompletableFuture.completedFuture(false);
        }
        WarpRecord removed = map.get(key);
        DatabaseService db = api.database();
        String p = db.tablePrefix();
        return db.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "island_warps WHERE island_id = ? AND warp_name = ?")) {
                ps.setString(1, islandId.toString());
                ps.setString(2, removed.name());
                ps.executeUpdate();
            }
        }).thenApply(v -> {
            Map<String, WarpRecord> cur = byIsland.get(islandId);
            if (cur != null) {
                cur.remove(key);
            }
            invalidatePlaceholders(islandId);
            return true;
        });
    }

    private void invalidatePlaceholders(UUID islandId) {
        var placeholders = api.placeholders();
        if (placeholders != null) placeholders.invalidateIsland(islandId, "warps");
    }

    public CompletableFuture<Void> deleteAllForIsland(UUID islandId) {
        DatabaseService db = api.database();
        String p = db.tablePrefix();
        return db.executeAsync(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + p + "island_warps WHERE island_id = ?")) {
                ps.setString(1, islandId.toString());
                ps.executeUpdate();
            }
        }).thenRun(() -> {
            byIsland.remove(islandId);
            invalidatePlaceholders(islandId);
        });
    }

    public CompletableFuture<Boolean> teleportToWarp(Player player, WarpRecord warp) {
        return api.teleports().teleportWithWarmup(
                player,
                () -> api.teleports().teleportSafe(player, warp.toIslandPoint())
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandDeleted(IslandPostDeleteEvent event) {
        deleteAllForIsland(event.island().id());
    }

    private CompletableFuture<Void> upsertSyncAsync(WarpRecord r) {
        DatabaseService db = api.database();
        String p = db.tablePrefix();
        return db.executeAsync(conn -> {
            int updated;
            try (PreparedStatement up = conn.prepareStatement(
                    "UPDATE " + p + "island_warps SET world_name = ?, x = ?, y = ?, z = ?, yaw = ?, pitch = ?, is_public = ?, created_at = ? "
                            + "WHERE island_id = ? AND warp_name = ?")) {
                up.setString(1, r.worldName());
                up.setDouble(2, r.x());
                up.setDouble(3, r.y());
                up.setDouble(4, r.z());
                up.setFloat(5, r.yaw());
                up.setFloat(6, r.pitch());
                up.setInt(7, r.isPublic() ? 1 : 0);
                up.setLong(8, r.createdAt().toEpochMilli());
                up.setString(9, r.islandId().toString());
                up.setString(10, r.name());
                updated = up.executeUpdate();
            }
            if (updated == 0) {
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO " + p + "island_warps (island_id, warp_name, world_name, x, y, z, yaw, pitch, is_public, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ins.setString(1, r.islandId().toString());
                    ins.setString(2, r.name());
                    ins.setString(3, r.worldName());
                    ins.setDouble(4, r.x());
                    ins.setDouble(5, r.y());
                    ins.setDouble(6, r.z());
                    ins.setFloat(7, r.yaw());
                    ins.setFloat(8, r.pitch());
                    ins.setInt(9, r.isPublic() ? 1 : 0);
                    ins.setLong(10, r.createdAt().toEpochMilli());
                    ins.executeUpdate();
                }
            }
        });
    }

    static EconomyService.ChargeRequest chargeRequest(@Nullable Island island, Player actor, boolean bypass, double cost) {
        return new EconomyService.ChargeRequest("as_warps:set", island, actor.getUniqueId(), null,
                com.aether.sky.api.economy.MoneyMath.toScaled(Math.max(0, cost)), null, bypass, true, null);
    }

    private static String norm(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
