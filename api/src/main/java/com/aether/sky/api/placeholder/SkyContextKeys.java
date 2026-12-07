package com.aether.sky.api.placeholder;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.text.placeholder.registry.ContextKey;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

public final class SkyContextKeys {
    public final ContextKey<Island> ISLAND;
    public final ContextKey<UUID> ISLAND_ID;
    public final ContextKey<Island> STANDING_ISLAND;
    public final ContextKey<Locale> LOCALE;
    public final ContextKey<Locale> VIEWER_LOCALE;
    public final ContextKey<Island> RELATION_ISLAND;
    public final ContextKey<UUID> RELATION_ISLAND_ID;

    public SkyContextKeys(@Nullable IslandContextResolver resolver, @Nullable SpatialIndex spatial,
                          Function<OfflinePlayer, Locale> locale) {
        ISLAND = new ContextKey<>(context -> {
            var player = context.player();
            if (player == null || resolver == null) {
                return null;
            }
            var online = context.onlinePlayer();
            return online == null ? resolver.resolveForOffline(player.getUniqueId()).orElse(null)
                    : resolver.resolveForPlayer(online).orElse(null);
        });
        ISLAND_ID = new ContextKey<>(context -> id(context.get(ISLAND)));
        STANDING_ISLAND = new ContextKey<>(context -> {
            var player = context.player();
            if (player == null || spatial == null) {
                return null;
            }
            var tracked = spatial.getCurrentIslandOf(player.getUniqueId());
            if (tracked.isPresent()) {
                return tracked.get();
            }
            var online = context.onlinePlayer();
            return com.aether.text.placeholder.registry.PlaceholderContext.ownsRegion(online)
                    ? spatial.getIslandAt(online.getLocation()).orElse(null) : null;
        });
        LOCALE = new ContextKey<>(context -> locale.apply(context.player()));
        VIEWER_LOCALE = new ContextKey<>(context -> locale.apply(context.viewer()));
        RELATION_ISLAND = new ContextKey<>(context -> {
            Island island = context.get(ISLAND);
            return island != null ? island : context.get(STANDING_ISLAND);
        });
        RELATION_ISLAND_ID = new ContextKey<>(context -> id(context.get(RELATION_ISLAND)));
    }

    private static @Nullable UUID id(@Nullable Island island) {
        return island == null ? null : island.id();
    }
}
