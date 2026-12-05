package com.aether.sky.addon.perks;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.PlayerOnly;
import com.aether.command.annotation.Sub;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers player {@code /<gm> fly [on|off]} and admin {@code /asky fly <player> <enabled>} commands
 * via {@code aether-command} v2 annotations.
 */
final class PerksCommands {

    public enum FlyMode {
        ON,
        OFF
    }

    private PerksCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            PerksListener listener
    ) {
        IslandCommandRegistry cmdReg = api.commandRegistry();
        cmdReg.attachGameMode(null, ownerAddonId, new PlayerFlyHandler(api, messages, listener));
        cmdReg.attachAdmin(ownerAddonId, new AdminFlyHandler(api, messages, listener));
    }

    public static final class PlayerFlyHandler {
        private final AetherSkyProvider api;
        private final MessageBundle messages;
        private final PerksListener listener;

        PlayerFlyHandler(AetherSkyProvider api, MessageBundle messages, PerksListener listener) {
            this.api = api;
            this.messages = messages;
            this.listener = listener;
        }

        @Sub(value = "fly [mode]", desc = "as_perks:perks.fly-cmd-desc", category = "perks")
        @Perm(value = SkyPermissions.PERK_FLY, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        @PlayerOnly
        public void fly(Player p, @Arg(optional = true) @Nullable FlyMode mode) {
            Optional<Island> islOpt = api.spatial().getIslandAt(p.getLocation());
            if (islOpt.isEmpty()) {
                messages.send(p, "perks.fly-no-island-here");
                return;
            }
            Island isl = islOpt.get();
            if (!listener.canFlyOnIsland(p, isl)) {
                messages.send(p, "perks.fly-no-permission");
                return;
            }
            var meta = api.players().meta(p.getUniqueId());
            boolean next = mode != null
                    ? mode == FlyMode.ON
                    : !meta.getOrDefault(PerksFlags.FLY_ENABLED, false);
            meta.set(PerksFlags.FLY_ENABLED, next);
            listener.runForPlayer(p, () -> {
                listener.syncPlayerFly(p, isl);
                messages.send(p, next ? "perks.fly-enabled" : "perks.fly-disabled");
            });
        }
    }

    public static final class AdminFlyHandler {
        private final AetherSkyProvider api;
        private final MessageBundle messages;
        private final PerksListener listener;

        AdminFlyHandler(AetherSkyProvider api, MessageBundle messages, PerksListener listener) {
            this.api = api;
            this.messages = messages;
            this.listener = listener;
        }

        @Sub(value = "fly", desc = "as_perks:perks.admin-fly-desc", category = "perks")
        @Perm(SkyPermissions.ADMIN_PLAYER)
        public void adminSetFly(
                CommandSender sender,
                @Arg(suggest = "online_players") String playerName,
                boolean enabled
        ) {
            Locale loc = sender instanceof Player p ? p.locale() : Locale.SIMPLIFIED_CHINESE;
            Player online = Bukkit.getServer() != null ? Bukkit.getPlayerExact(playerName) : null;
            UUID pid = online != null ? online.getUniqueId() : api.players().resolveUuid(playerName).orElse(null);
            if (pid == null && Bukkit.getServer() != null) {
                OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(playerName);
                if (off != null) {
                    pid = off.getUniqueId();
                }
            }
            if (pid == null) {
                messages.send(sender, loc, "perks.admin-player-not-found", Placeholder.unparsed("player", playerName));
                return;
            }
            api.players().meta(pid).set(PerksFlags.FLY_ENABLED, enabled);
            if (online != null && online.isOnline()) {
                listener.runForPlayer(online, () -> listener.syncPlayerFlyNow(online));
            }
            messages.send(sender, loc, "perks.admin-fly-updated",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("state", String.valueOf(enabled)));
        }
    }
}
