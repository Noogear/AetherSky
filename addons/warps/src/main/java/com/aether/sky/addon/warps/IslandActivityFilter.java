package com.aether.sky.addon.warps;

import com.aether.runtime.OnlineOwnerRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.player.PlayerDataService;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class IslandActivityFilter {
    private record Cached(Instant lastSeen, long expiresAt) {}
    private final OnlineOwnerRegistry online = new OnlineOwnerRegistry();
    private final Map<UUID, Cached> activity = new ConcurrentHashMap<>();
    private final PlayerDataService players;

    IslandActivityFilter(PlayerDataService players) { this.players = players; }

    void seed() { online.seedOnlinePlayers(); }
    boolean online(UUID id) { return online.isOnline(id); }
    void join(UUID player) { online.markOnline(player); }
    void quit(UUID player) { online.markOffline(player); }
    void invalidate(UUID island) { activity.remove(island); }
    void reset() { activity.clear(); }

    boolean active(Island island, Instant now, int days) {
        if (days == 0 || online(island.owner())) return true;
        var members = island.membership().members();
        for (var member : members) if (online(member.playerId())) return true;
        long timestamp = now.toEpochMilli();
        Cached cached = activity.get(island.id());
        if (cached == null || cached.expiresAt() <= timestamp) {
            Instant last = lastSeen(island.owner());
            for (var member : members) {
                Instant seen = lastSeen(member.playerId());
                if (seen.isAfter(last)) last = seen;
            }
            cached = new Cached(last, timestamp + 300_000);
            activity.put(island.id(), cached);
        }
        return !cached.lastSeen().isBefore(now.minusSeconds(days * 86_400L));
    }

    private Instant lastSeen(UUID id) {
        return players.findById(id).map(profile -> profile.lastSeen()).orElse(Instant.EPOCH);
    }
}
