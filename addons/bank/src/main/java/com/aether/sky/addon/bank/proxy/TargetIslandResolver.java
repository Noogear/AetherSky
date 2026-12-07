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
    public enum Mode { AUTO, PERSONAL }

    public static final PlayerMetaKey<String> MODE = PlayerMetaKey.ofString(BankFlags.key("mode"));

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
        if (online) {
            Island current = api.spatial().getCurrentIslandOf(player).orElse(null);
            if (current != null && permittedContext(current, player)) return current;
            if (rule.scope() != CallerPolicyResolver.Scope.OWN_ISLAND_ALWAYS) return null;
        } else if (rule.scope() == CallerPolicyResolver.Scope.CURRENT_ISLAND_ONLY) {
            return null;
        }
        return api.spatial().getIslandByMember(player)
                .filter(island -> member(island, player))
                .orElse(null);
    }

    private boolean permittedContext(Island island, UUID player) {
        return member(island, player) || !island.membership().isBanned(player)
                && island.membership().isActiveCoop(player)
                && config.get().proxy().allowCoopRouting()
                && island.permissions().getSetting(BankFlags.COOP);
    }
}
