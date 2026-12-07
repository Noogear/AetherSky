package com.aether.sky.addon.warps;

import com.aether.sky.api.island.IslandPoint;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

public record WarpRecord(
        UUID id, UUID islandId, String name, String normName, String category,
        @Nullable String description, @Nullable String iconSpec, IslandPoint point,
        boolean isPublic, boolean locked, @Nullable String passwordHash, boolean whitelistEnabled,
        long visitCostScaled, long visits, @Nullable Instant sponsoredUntil, Instant createdAt, Instant updatedAt
) {
    public boolean hasPassword() { return passwordHash != null; }
    public boolean isFree() { return visitCostScaled == 0; }
    public boolean isRestrictedAccess() { return hasPassword() || whitelistEnabled; }
    public boolean isSponsored(Instant now) { return sponsoredUntil != null && sponsoredUntil.isAfter(now); }
    public IslandPoint toIslandPoint() { return point; }

    static String norm(String name) { return name.strip().toLowerCase(Locale.ROOT); }

    WarpRecord withVisits(long count) {
        return new WarpRecord(id, islandId, name, normName, category, description, iconSpec, point, isPublic,
                locked, passwordHash, whitelistEnabled, visitCostScaled, count, sponsoredUntil, createdAt, updatedAt);
    }

    @Override
    public String toString() {
        return "WarpRecord[id=" + id + ", islandId=" + islandId + ", name=" + name + "]";
    }
}
