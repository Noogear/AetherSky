package com.aether.sky.addon.bank;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.player.PlayerMetaKey;

import java.util.UUID;

public final class BankPlayerMode {
    public enum Mode { AUTO, PERSONAL }

    public static final PlayerMetaKey<String> MODE = PlayerMetaKey.ofString(BankFlags.key("mode"));

    private final AetherSkyProvider api;

    public BankPlayerMode(AetherSkyProvider api) {
        this.api = api;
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

}
