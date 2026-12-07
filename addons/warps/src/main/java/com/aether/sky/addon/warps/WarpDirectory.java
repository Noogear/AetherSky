package com.aether.sky.addon.warps;

import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

final class WarpDirectory {
    record Browser(String category, WarpSortMode sort, String search) {
        static final Browser DEFAULT = new Browser("", WarpSortMode.POPULAR, "");
    }
    record Row(WarpRecord warp, String owner, int favorites, boolean online, long score) {}

    static final Comparator<WarpRecord> NAME = Comparator.comparing(WarpRecord::normName).thenComparing(WarpRecord::id);
    private static final Comparator<Row> TIE = Comparator.<Row, Instant>comparing(row -> row.warp().createdAt())
            .reversed().thenComparing(Row::warp, NAME);
    private final WarpService service;
    private final IslandActivityFilter activity;
    private volatile Map<WarpSortMode, List<Row>> top = Map.of();

    WarpDirectory(WarpService service, IslandActivityFilter activity) {
        this.service = service;
        this.activity = activity;
    }

    static boolean open(Island island) {
        return island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW);
    }

    boolean visible(UUID viewer, WarpRecord warp) {
        return publicWarp(warp, service.config()) && eligible(viewer, service.island(warp.islandId()), Instant.now(),
                service.config().activityFilter().inactiveHideDays());
    }

    private static boolean publicWarp(WarpRecord warp, WarpsConfig cfg) {
        return cfg.allowPublicWarps() && warp.isPublic() && (!cfg.activityFilter().hideLockedFromPublic() || !warp.locked())
                && (cfg.activityFilter().showRestrictedInPublic() || !warp.isRestrictedAccess());
    }

    private boolean eligible(UUID viewer, Island island, Instant now, int days) {
        return island != null && open(island) && (viewer == null || !island.membership().isBanned(viewer))
                && activity.active(island, now, days);
    }

    private List<WarpRecord> matches(UUID viewer, Browser browser, Instant now, WarpsConfig cfg, boolean sponsored) {
        Map<UUID, Boolean> eligible = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        String query = WarpRecord.norm(browser.search());
        List<WarpRecord> results = new ArrayList<>();
        var candidates = sponsored ? service.repository().sponsored() : service.repository().publicWarps();
        for (var iter = candidates.iterator(); iter.hasNext();) {
            WarpRecord warp = iter.next();
            if (!publicWarp(warp, cfg) || !browser.category().isEmpty() && !browser.category().equals(warp.category())) continue;
            if (sponsored && !warp.isSponsored(now)) continue;
            if (!eligible.computeIfAbsent(warp.islandId(), id ->
                    eligible(viewer, service.island(id), now, cfg.activityFilter().inactiveHideDays()))) continue;
            if (!query.isEmpty() && !warp.normName().contains(query)
                    && !WarpRecord.norm(names.computeIfAbsent(warp.islandId(), id -> owner(service.island(id)))).contains(query)
                    && (warp.description() == null || !WarpRecord.norm(SafeMiniMessage.plainText(
                    SafeMiniMessage.deserialize(SafeProfile.COLOR_BASIC, warp.description()))).contains(query))) continue;
            results.add(warp);
        }
        return results;
    }

    List<Row> list(UUID viewer, Browser browser, boolean sponsored) {
        var cfg = service.config();
        Instant now = Instant.now();
        if (sponsored && !cfg.sponsor().enabled()) return List.of();
        List<WarpRecord> matches = matches(viewer, browser, now, cfg, sponsored);
        Map<UUID, Island> islands = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        List<Row> rows = new ArrayList<>(matches.size());
        for (WarpRecord warp : matches) {
            Island island = islands.computeIfAbsent(warp.islandId(), service::island);
            rows.add(row(warp, island, names.computeIfAbsent(warp.islandId(), _ -> owner(island)), cfg));
        }
        if (sponsored) return rows.stream().sorted(order(WarpSortMode.POPULAR)).limit(cfg.sponsor().maxActiveSlots()).toList();
        if (viewer != null && cfg.directory().deduplicateSponsored() && cfg.sponsor().enabled()) {
            var promoted = rows.stream().filter(row -> row.warp().isSponsored(now))
                    .sorted(order(WarpSortMode.POPULAR)).limit(cfg.sponsor().maxActiveSlots())
                    .map(row -> row.warp().id()).collect(java.util.stream.Collectors.toSet());
            rows.removeIf(row -> promoted.contains(row.warp().id()));
        }
        rows.sort(order(browser.sort()));
        return rows;
    }

    int count(UUID viewer, Browser browser) {
        Instant now = Instant.now();
        var cfg = service.config();
        var matches = matches(viewer, browser, now, cfg, false);
        if (viewer == null || !cfg.directory().deduplicateSponsored() || !cfg.sponsor().enabled()) return matches.size();
        long sponsored = matches.stream().filter(warp -> warp.isSponsored(now)).count();
        return matches.size() - (int) Math.min(sponsored, cfg.sponsor().maxActiveSlots());
    }

    WarpRecord random(UUID viewer, UUID own, String category) {
        WarpRecord chosen = null;
        int eligible = 0;
        for (WarpRecord warp : matches(viewer, new Browser(category, WarpSortMode.NAME, ""), Instant.now(), service.config(), false)) {
            if (warp.islandId().equals(own) || !warp.isFree() || warp.locked() || warp.isRestrictedAccess()) continue;
            Island target = service.island(warp.islandId());
            if (target == null || target.membership().isTrusted(viewer)) continue;
            if (ThreadLocalRandom.current().nextInt(++eligible) == 0) chosen = warp;
        }
        return chosen;
    }

    Row row(WarpRecord warp) {
        Island island = service.island(warp.islandId());
        return row(warp, island, owner(island), service.config());
    }

    private String owner(Island island) {
        return island == null ? "?" : Objects.toString(service.api().players().resolveName(island.owner()), "?");
    }

    private Row row(WarpRecord warp, Island island, String owner, WarpsConfig cfg) {
        boolean online = island != null && activity.online(island.owner());
        int favorites = service.repository().favoriteCount(warp.id());
        long score = MoneyMath.addClamped(warp.visits(), favorites * (long) cfg.directory().popularityFavoriteWeight()
                + (online ? cfg.directory().onlineOwnerBonus() : 0));
        return new Row(warp, owner, favorites, online, score);
    }

    private static Comparator<Row> order(WarpSortMode mode) {
        return switch (mode) {
            case POPULAR -> Comparator.comparingLong(Row::score).reversed().thenComparing(TIE);
            case VISITS -> Comparator.<Row>comparingLong(row -> row.warp().visits()).reversed().thenComparing(TIE);
            case FAVORITES -> Comparator.comparingInt(Row::favorites).reversed().thenComparing(TIE);
            case NEWEST -> TIE;
            case NAME -> Comparator.comparing(Row::warp, NAME);
        };
    }

    void refreshTop() {
        List<Row> rows = list(null, Browser.DEFAULT, false);
        Map<WarpSortMode, List<Row>> next = new EnumMap<>(WarpSortMode.class);
        next.put(WarpSortMode.POPULAR, rows);
        next.put(WarpSortMode.VISITS, rows.stream().sorted(order(WarpSortMode.VISITS)).toList());
        next.put(WarpSortMode.FAVORITES, rows.stream().sorted(order(WarpSortMode.FAVORITES)).toList());
        top = next;
        service.api().placeholders().invalidateGlobal("warps_top");
        service.api().placeholders().invalidateGlobal("warps_dir");
    }

    Row top(WarpSortMode sort, int rank) {
        var rows = top.getOrDefault(sort, List.of());
        return rank < 1 || rank > rows.size() ? null : rows.get(rank - 1);
    }

    int sponsoredCount() {
        if (!service.config().sponsor().enabled()) return 0;
        Instant now = Instant.now();
        return (int) service.repository().sponsored().filter(warp -> warp.isSponsored(now)).count();
    }

    long earliestSponsorWaitSeconds(Instant now) {
        return service.repository().sponsored().filter(warp -> warp.isSponsored(now))
                .map(WarpRecord::sponsoredUntil)
                .mapToLong(until -> Math.max(1L, java.time.Duration.between(now, until).toSeconds()))
                .min().orElse(0L);
    }
}
