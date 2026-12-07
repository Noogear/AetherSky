package com.aether.sky.addon.warps;

import com.aether.sky.api.addon.AddonContext;
import com.aether.text.placeholder.registry.CachePolicy;
import java.util.Locale;

final class WarpsPlaceholders {
    private WarpsPlaceholders() {}

    static void register(AddonContext ctx, WarpService service) {
        var keys = ctx.api().placeholders().contextKeys();
        ctx.placeholders("warps")
                .scoped("island_count", keys.ISLAND_ID, CachePolicy.group(2000), c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : String.valueOf(service.countWarps(id));
                })
                .scoped("island_public_count", keys.ISLAND_ID, CachePolicy.group(2000), c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : String.valueOf(service.repository().island(id).stream().filter(WarpRecord::isPublic).count());
                })
                .scoped("island_total_visits", keys.ISLAND_ID, CachePolicy.group(5000), c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : String.valueOf(service.repository().island(id).stream().mapToLong(WarpRecord::visits).sum());
                })
                .scoped("island_total_favorites", keys.ISLAND_ID, CachePolicy.group(5000), c -> {
                    var id = c.get(keys.ISLAND_ID);
                    return id == null ? "0" : String.valueOf(service.repository().island(id).stream()
                            .mapToLong(warp -> service.repository().favoriteCount(warp.id())).sum());
                })
                .player("island_max", keys.ISLAND_ID, CachePolicy.player(2000), c -> {
                    var island = c.get(keys.ISLAND);
                    var player = c.onlinePlayer();
                    return String.valueOf(island == null || player == null ? service.config().maxWarpsPerIsland() : service.quota(player, island));
                }).register();

        ctx.placeholders("warps").defaultTag("warps_dir")
                .global("public_count", CachePolicy.global(5000), _ -> String.valueOf(service.directory().count(null, WarpDirectory.Browser.DEFAULT)))
                .global("sponsored_count", CachePolicy.global(5000), _ -> String.valueOf(service.directory().sponsoredCount()))
                .register();
        ctx.placeholders("warps").defaultTag("warps_fav")
                .player("player_favorites_count", CachePolicy.player(2000), c -> c.player() == null
                        ? "0" : String.valueOf(service.repository().favorites(c.player().getUniqueId()).size()))
                .register();
        var top = ctx.placeholders("warps").defaultTag("warps_top");
        for (WarpSortMode mode : new WarpSortMode[]{WarpSortMode.VISITS, WarpSortMode.FAVORITES, WarpSortMode.POPULAR}) {
            top.pattern("top_" + mode.name().toLowerCase(Locale.ROOT) + "_{rank:int}_{field}", CachePolicy.global(30000), (c, args) -> {
                long rank = args.longAt(0);
                var row = rank > Integer.MAX_VALUE || rank < 1 ? null : service.directory().top(mode, (int) rank);
                if (row == null) return "";
                return switch (args.stringAt(1)) {
                    case "name" -> row.warp().name();
                    case "owner" -> row.owner();
                    case "category" -> row.warp().category();
                    case "value" -> String.valueOf(switch (mode) {
                        case VISITS -> row.warp().visits();
                        case FAVORITES -> row.favorites();
                        default -> row.score();
                    });
                    default -> "";
                };
            });
        }
        top.register();
    }
}
