package com.aether.sky.addon.warps;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.command.argument.SuggestionSource;
import com.aether.command.argument.Suggest;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers player ({@code /<gm> warp}, {@code setwarp}, {@code delwarp}, {@code warps})
 * and admin ({@code /asky delwarp}) subcommands for {@code AS-Warps}.
 */
final class WarpsCommands {

    private WarpsCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps
    ) {
        IslandCommandRegistry registry = api.commandRegistry();
        var commands = registry.commands();
        if (commands != null) {
            commands.registerSuggester(ownerAddonId, "as_warps:own_warps", SuggestionSource.direct((ctx, builder) -> {
                Player player = ctx.player();
                GameModeAddon mode = ctx.context(GameModeAddon.class);
                if (player == null || mode == null) {
                    return;
                }
                resolveIslandForMode(api, player, mode).ifPresent(island -> {
                    for (WarpRecord warp : warps.listWarps(island.id())) {
                        Suggest.prefix(builder, warp.name());
                    }
                });
            }));
        }
        registry.attachGameMode(null, ownerAddonId, new PlayerWarpsCommands(api, messages, warps));
        registry.attachAdmin(ownerAddonId, new AdminWarpsCommands(api, messages, warps));
    }

    private record PlayerWarpsCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps
    ) {
        @Sub(value = "warp list", category = "teleport", desc = "as_warps:warps.cmd-list-desc")
        @Perm(value = SkyPermissions.PLAYER_WARP_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int warpsCommand(Player actor, GameModeAddon gm) {
            return openOrListWarps(api, messages, warps, gm, actor);
        }

        @Sub(value = "warp [name] [player]", category = "teleport", desc = "as_warps:warps.cmd-warp-desc")
        @Perm(value = SkyPermissions.PLAYER_WARP_USE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int warpCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_warps:own_warps") @Nullable String name,
                @Arg(suggest = "online_players") @Nullable String player
        ) {
            if (name == null) {
                return openOrListWarps(api, messages, warps, gm, actor);
            }
            return player == null ? teleportOwnWarp(api, messages, warps, gm, actor, name)
                    : teleportOtherWarp(api, messages, warps, gm, actor, player, name);
        }

        @Sub(value = "warp set <name>", usage = "warp set <name> [public]", category = "teleport", desc = "as_warps:warps.cmd-setwarp-desc")
        @Perm(value = SkyPermissions.PLAYER_WARP_MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int setwarpCommand(Player actor, GameModeAddon gm, String name) {
            return setWarp(api, messages, warps, gm, actor, name, false);
        }

        @Sub(value = "warp set <name> public", hidden = true)
        @Perm(value = SkyPermissions.PERK_WARP_PUBLIC, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
        private int setwarpPublicCommand(Player actor, GameModeAddon gm, String name) {
            return setWarp(api, messages, warps, gm, actor, name, true);
        }

        @Sub(value = "warp del <name>", category = "teleport", desc = "as_warps:warps.cmd-delwarp-desc")
        @Perm(value = SkyPermissions.PLAYER_WARP_MANAGE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int delwarpCommand(Player actor, GameModeAddon gm, String name) {
            return delWarp(api, messages, warps, gm, actor, name);
        }
    }

    private record AdminWarpsCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps
    ) {
        @Sub(value = "delwarp <player> <warp>", category = "warps", desc = "as_warps:warps.admin-delwarp-desc")
        @Perm(SkyPermissions.ADMIN_MODERATE)
        private int delwarpCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String warp) {
            return adminDelWarp(api, messages, warps, sender, player, warp);
        }
    }

    private static Optional<Island> resolveIslandForMode(AetherSkyProvider api, Player p, GameModeAddon gm) {
        return api.spatial().getIslandByMember(p.getUniqueId(), gm.gameModeId())
                .or(() -> api.contextResolver().resolveForPlayer(p, gm.gameModeId()));
    }

    private static boolean hasManagePerm(Player p, Island isl) {
        return isl.owner().equals(p.getUniqueId())
                || p.hasPermission(WarpService.ADMIN_BYPASS)
                || isl.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.MANAGE_SETTINGS);
    }

    private static int openOrListWarps(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            GameModeAddon gm,
            Player p
    ) {
        Optional<Island> islOpt = resolveIslandForMode(api, p, gm);
        if (islOpt.isEmpty()) {
            messages.send(p, "warps.no-island");
            return 1;
        }
        Island isl = islOpt.get();
        if (api.addons().getAddon("as_ui").isPresent() && WarpsUiIntegration.openWarpsMenu(api, p, isl, gm)) {
            return 1;
        }
        List<WarpRecord> list = warps.listWarps(isl.id());
        messages.send(p, "warps.list-header", Placeholder.unparsed("count", String.valueOf(list.size())));
        for (WarpRecord w : list) {
            String vis = messages.raw(p.locale(), w.isPublic() ? "warps.visibility-public" : "warps.visibility-private");
            messages.send(p, "warps.list-entry",
                    Placeholder.unparsed("warp", w.name()),
                    Placeholder.unparsed("visibility", vis));
        }
        return 1;
    }

    private static int teleportOwnWarp(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            GameModeAddon gm,
            Player p,
            String name
    ) {
        Optional<Island> islOpt = resolveIslandForMode(api, p, gm);
        if (islOpt.isEmpty()) {
            messages.send(p, "warps.no-island");
            return 1;
        }
        Optional<WarpRecord> wOpt = warps.getWarp(islOpt.get().id(), name);
        if (wOpt.isEmpty()) {
            messages.send(p, "warps.not-found", Placeholder.unparsed("warp", name));
            return 1;
        }
        messages.send(p, "warps.teleporting", Placeholder.unparsed("warp", wOpt.get().name()));
        warps.teleportToWarp(p, wOpt.get());
        return 1;
    }

    private static int teleportOtherWarp(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            GameModeAddon gm,
            Player p,
            String targetName,
            String warpName
    ) {
        UUID targetId = resolveUuid(api, targetName);
        if (targetId == null) {
            messages.send(p, "warps.not-found", Placeholder.unparsed("warp", warpName));
            return 1;
        }
        Optional<Island> islOpt = api.spatial().getIslandByMember(targetId, gm.gameModeId());
        if (islOpt.isEmpty()) {
            messages.send(p, "warps.not-found", Placeholder.unparsed("warp", warpName));
            return 1;
        }
        Island isl = islOpt.get();
        Optional<WarpRecord> wOpt = warps.getWarp(isl.id(), warpName);
        if (wOpt.isEmpty() || (!wOpt.get().isPublic() && !isl.membership().isTrusted(p.getUniqueId())
                && !p.hasPermission(WarpService.ADMIN_BYPASS))) {
            messages.send(p, "warps.not-found", Placeholder.unparsed("warp", warpName));
            return 1;
        }
        messages.send(p, "warps.teleporting", Placeholder.unparsed("warp", wOpt.get().name()));
        warps.teleportToWarp(p, wOpt.get());
        return 1;
    }

    private static int setWarp(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            GameModeAddon gm,
            Player p,
            String name,
            boolean isPublic
    ) {
        Optional<Island> islOpt = resolveIslandForMode(api, p, gm);
        if (islOpt.isEmpty()) {
            messages.send(p, "warps.no-island");
            return 1;
        }
        Island isl = islOpt.get();
        if (!p.hasPermission(SkyPermissions.PLAYER_WARP_MANAGE) || !hasManagePerm(p, isl)) {
            messages.send(p, "warps.no-permission");
            return 1;
        }
        warps.setWarp(isl, p, name, p.getLocation(), isPublic).thenAccept(outcome -> {
            switch (outcome.status()) {
                case SUCCESS -> messages.send(p, "warps.set",
                        Placeholder.unparsed("warp", outcome.warp() != null ? outcome.warp().name() : name));
                case OUT_OF_BOUNDS -> messages.send(p, "warps.out-of-bounds");
                case PUBLIC_DISABLED -> messages.send(p, "warps.public-disabled");
                case MAX_WARPS_REACHED -> messages.send(p, "warps.max-warps",
                        Placeholder.unparsed("max", outcome.detail() != null ? outcome.detail() : "?"));
                case ECONOMY_UNAVAILABLE -> messages.send(p, "error.economy-unavailable");
                case BANK_NO_PERMISSION -> messages.send(p, "error.bank-no-permission");
                case INSUFFICIENT_FUNDS -> messages.send(p, "warps.insufficient-funds",
                        Placeholder.unparsed("cost", outcome.detail() != null ? outcome.detail() : "?"));
                case CANCELLED, ERROR -> messages.send(p, "warps.failed",
                        Placeholder.unparsed("error", outcome.detail() != null ? outcome.detail() : "cancelled"));
            }
        });
        return 1;
    }

    private static int delWarp(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            GameModeAddon gm,
            Player p,
            String name
    ) {
        Optional<Island> islOpt = resolveIslandForMode(api, p, gm);
        if (islOpt.isEmpty()) {
            messages.send(p, "warps.no-island");
            return 1;
        }
        Island isl = islOpt.get();
        if (!p.hasPermission(SkyPermissions.PLAYER_WARP_MANAGE) || !hasManagePerm(p, isl)) {
            messages.send(p, "warps.no-permission");
            return 1;
        }
        warps.deleteWarp(isl.id(), name).thenAccept(ok -> {
            if (ok) {
                messages.send(p, "warps.deleted", Placeholder.unparsed("warp", name));
            } else {
                messages.send(p, "warps.not-found", Placeholder.unparsed("warp", name));
            }
        });
        return 1;
    }

    private static int adminDelWarp(
            AetherSkyProvider api,
            MessageBundle messages,
            WarpService warps,
            CommandSender sender,
            String playerName,
            String warpName
    ) {
        Locale loc = sender instanceof Player p ? p.locale() : Locale.SIMPLIFIED_CHINESE;
        UUID pid = resolveUuid(api, playerName);
        if (pid == null) {
            messages.send(sender, loc, "warps.admin-not-found", Placeholder.unparsed("warp", warpName));
            return 1;
        }
        var islList = api.spatial().getIslandsByMember(pid);
        for (Island isl : islList) {
            if (warps.getWarp(isl.id(), warpName).isPresent()) {
                warps.deleteWarp(isl.id(), warpName).thenRun(() ->
                        messages.send(sender, loc, "warps.deleted", Placeholder.unparsed("warp", warpName)));
                return 1;
            }
        }
        messages.send(sender, loc, "warps.not-found", Placeholder.unparsed("warp", warpName));
        return 1;
    }

    private static UUID resolveUuid(AetherSkyProvider api, String name) {
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayerExact(name) : null;
        if (online != null) {
            return online.getUniqueId();
        }
        UUID cached = api.players().resolveUuid(name).orElse(null);
        if (cached != null) {
            return cached;
        }
        if (Bukkit.getServer() != null) {
            OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
            if (off != null) {
                return off.getUniqueId();
            }
        }
        return null;
    }
}
