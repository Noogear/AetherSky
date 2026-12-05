package com.aether.sky.addon.bank.proxy;

import com.aether.sky.addon.bank.BankConfig;
import com.aether.sky.addon.bank.BankFlags;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.player.PlayerMetaKey;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Supplier;

public final class TargetIslandResolver {
    public enum Mode { AUTO, LOCKED, PERSONAL }

    public static final PlayerMetaKey<String> MODE = PlayerMetaKey.ofString(BankFlags.key("mode"));
    public static final PlayerMetaKey<String> PRIMARY = PlayerMetaKey.ofString(BankFlags.key("primary-island"));
    public static final PlayerMetaKey<Boolean> AMBIGUOUS = PlayerMetaKey.ofBoolean(BankFlags.key("ambiguous-bank"));
    public static final PlayerMetaKey<String> LAST_VISITED = PlayerMetaKey.ofString(BankFlags.key("last-visited-island"));

    private final AetherSkyProvider api;
    private final Supplier<BankConfig> config;

    public TargetIslandResolver(AetherSkyProvider api, Supplier<BankConfig> config) {
        this.api = api;
        this.config = config;
    }

    public Mode mode(UUID player) {
        try {
            return Mode.valueOf(api.players().meta(player).get(MODE).orElse(Mode.AUTO.name()));
        } catch (IllegalArgumentException ignored) {
            return Mode.AUTO;
        }
    }

    public static boolean member(Island island, UUID player) {
        return !island.membership().isBanned(player)
                && (island.owner().equals(player) || island.membership().isMember(player));
    }

    public @Nullable Island resolve(UUID player, boolean online, @Nullable UUID anchor, CallerPolicyResolver.Rule rule) {
        Mode mode = mode(player);
        if (rule.respectMode() && mode == Mode.PERSONAL) return null;
        if (anchor != null) {
            Island island = api.spatial().getIslandById(anchor).orElse(null);
            return island != null && permittedContext(island, player) ? island : null;
        }
        if (mode == Mode.LOCKED) return bound(player, PRIMARY);
        if (online) {
            Island current = api.spatial().getCurrentIslandOf(player).orElse(null);
            if (current != null && permittedContext(current, player)) return current;
            if (rule.scope() != CallerPolicyResolver.Scope.OWN_ISLAND_ALWAYS) return null;
        } else if (rule.scope() == CallerPolicyResolver.Scope.CURRENT_ISLAND_ONLY) {
            return null;
        }
        var settings = config.get().proxy();
        if (settings.preferExplicitPrimary()) {
            Island primary = bound(player, PRIMARY);
            if (primary != null) return primary;
        }
        String gameMode = settings.defaultGameMode();
        Island option = null;
        Island owner = null;
        int count = 0;
        int owned = 0;
        for (Island island : api.spatial().getIslandsByMember(player)) {
            if (!eligibleMemberIsland(island, player, gameMode)) continue;
            option = island;
            count++;
            if (island.owner().equals(player)) {
                owner = island;
                owned++;
            }
        }
        if (count == 1) return option;
        if (owned == 1 && settings.preferOwnerOverMember()) return owner;
        if (settings.ambiguousFallback() == BankConfig.AmbiguousFallback.MOST_RECENT_VISITED) {
            Island visited = bound(player, LAST_VISITED);
            if (visited != null && eligibleMemberIsland(visited, player, gameMode)) return visited;
        }
        if (!online && count > 1) api.players().meta(player).set(AMBIGUOUS, true);
        return null;
    }

    private static boolean eligibleMemberIsland(Island island, UUID player, String gameMode) {
        return member(island, player) && (gameMode.isBlank() || gameMode.equalsIgnoreCase(island.gameModeId()));
    }

    public @Nullable Island primaryIsland(UUID player) {
        return bound(player, PRIMARY);
    }

    private @Nullable Island bound(UUID player, PlayerMetaKey<String> key) {
        String raw = api.players().meta(player).get(key).orElse(null);
        if (raw == null) return null;
        try {
            return api.spatial().getIslandById(UUID.fromString(raw)).filter(island -> member(island, player)).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private boolean permittedContext(Island island, UUID player) {
        return member(island, player) || !island.membership().isBanned(player)
                && island.membership().isActiveCoop(player)
                && config.get().proxy().allowCoopRouting()
                && island.permissions().getSetting(BankFlags.COOP);
    }
}
