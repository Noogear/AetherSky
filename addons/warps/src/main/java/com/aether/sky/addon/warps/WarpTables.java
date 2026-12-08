package com.aether.sky.addon.warps;

import com.aether.database.annotation.Column;
import com.aether.database.annotation.Embedded;
import com.aether.database.annotation.FkAction;
import com.aether.database.annotation.ForeignKey;
import com.aether.database.annotation.Id;
import com.aether.database.annotation.Index;
import com.aether.database.annotation.Table;
import com.aether.database.annotation.Unique;
import com.aether.database.annotation.Version;
import com.aether.sky.api.island.IslandPoint;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

final class WarpTables {
    private WarpTables() {}

    @Table("island_warps")
    @Unique({"island_id", "norm_name"})
    @Index(name = "public_cat", columns = {"is_public", "category"})
    record WarpRow(
            @Id UUID warpId,
            @Index @Column(updatable = false) UUID islandId,
            @Column(length = 64) String warpName,
            @Column(length = 64) String normName,
            @Column(length = 32, defaultSql = "'general'") String category,
            @Nullable @Column(length = 256) String description,
            @Nullable @Column(length = 128) String iconSpec,
            @Embedded IslandPoint point,
            @Column(defaultSql = "0") boolean isPublic,
            @Column(defaultSql = "0") boolean isLocked,
            @Nullable @Column(length = 160) String passwordHash,
            @Column(defaultSql = "0") boolean whitelistEnabled,
            @Column(defaultSql = "0") long visitCostScaled,
            @Column(defaultSql = "0", updatable = false) long visits,
            @Index @Nullable Instant sponsoredUntil,
            @Column(updatable = false) Instant createdAt,
            @Version Instant updatedAt
    ) {
        static WarpRow from(WarpRecord r) {
            return new WarpRow(
                    r.id(), r.islandId(), r.name(), r.normName(), r.category(),
                    r.description(), r.iconSpec(), r.point(), r.isPublic(), r.locked(),
                    r.passwordHash(), r.whitelistEnabled(), r.visitCostScaled(), r.visits(),
                    r.sponsoredUntil(), r.createdAt(), r.updatedAt()
            );
        }

        WarpRecord toDomain() {
            return new WarpRecord(
                    warpId, islandId, warpName, normName, category,
                    description, iconSpec, point, isPublic, isLocked,
                    passwordHash, whitelistEnabled, visitCostScaled, visits,
                    sponsoredUntil, createdAt, updatedAt
            );
        }
    }

    @Table(value = "island_warp_favorites", withoutRowId = true)
    record WarpFavoriteRow(
            @Id UUID playerId,
            @Id @Index @ForeignKey(target = WarpRow.class, onDelete = FkAction.CASCADE) UUID warpId,
            @Column(updatable = false) Instant createdAt
    ) {}

    @Table(value = "island_warp_whitelist", withoutRowId = true)
    record WarpWhitelistRow(
            @Id @ForeignKey(target = WarpRow.class, onDelete = FkAction.CASCADE) UUID warpId,
            @Id UUID playerId,
            @Column(updatable = false) Instant addedAt
    ) {}
}
