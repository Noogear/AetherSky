package com.aether.sky.addon.warps;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.command.SkyCommandSuggestions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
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
        IslandCommandRegistry cmdReg = api.commandRegistry();
        SuggestionProvider<CommandSourceStack> onlinePlayers = (c, b) -> SkyCommandSuggestions.suggestMatching(
                Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), b);

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "warps", "warps",
                        "as_warps:warps.cmd-list-desc", null, "teleport", ownerAddonId
                ),
                gm -> Commands.literal("warps")
                        .requires(s -> s.getSender() instanceof Player)
                        .executes(c -> openOrListWarps(api, messages, warps, gm, (Player) c.getSource().getSender()))
        );

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "warp", "warp <name> [player]",
                        "as_warps:warps.cmd-warp-desc", null, "teleport", ownerAddonId
                ),
                gm -> {
                    SuggestionProvider<CommandSourceStack> warpNames = (c, b) -> {
                        if (!(c.getSource().getSender() instanceof Player p)) {
                            return b.buildFuture();
                        }
                        Optional<Island> isl = resolveIslandForMode(api, p, gm);
                        List<String> own = isl.map(i -> warps.listWarps(i.id()).stream().map(WarpRecord::name).toList())
                                .orElse(List.of());
                        return SkyCommandSuggestions.suggestMatching(own, b);
                    };
                    return Commands.literal("warp")
                            .requires(s -> s.getSender() instanceof Player)
                            .executes(c -> openOrListWarps(api, messages, warps, gm, (Player) c.getSource().getSender()))
                            .then(Commands.argument("name", StringArgumentType.word()).suggests(warpNames)
                                    .executes(c -> teleportOwnWarp(api, messages, warps, gm,
                                            (Player) c.getSource().getSender(),
                                            StringArgumentType.getString(c, "name")))
                                    .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                            .executes(c -> teleportOtherWarp(api, messages, warps, gm,
                                                    (Player) c.getSource().getSender(),
                                                    StringArgumentType.getString(c, "player"),
                                                    StringArgumentType.getString(c, "name")))));
                }
        );

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "setwarp", "setwarp <name> [public]",
                        "as_warps:warps.cmd-setwarp-desc", null, "teleport", ownerAddonId
                ),
                gm -> Commands.literal("setwarp")
                        .requires(s -> s.getSender() instanceof Player)
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> setWarp(api, messages, warps, gm,
                                        (Player) c.getSource().getSender(),
                                        StringArgumentType.getString(c, "name"), false))
                                .then(Commands.literal("public")
                                        .executes(c -> setWarp(api, messages, warps, gm,
                                                (Player) c.getSource().getSender(),
                                                StringArgumentType.getString(c, "name"), true))))
        );

        cmdReg.attachGameModeSubcommand(
                null,
                new IslandCommandRegistry.SubcommandMeta(
                        "delwarp", "delwarp <name>",
                        "as_warps:warps.cmd-delwarp-desc", null, "teleport", ownerAddonId
                ),
                gm -> Commands.literal("delwarp")
                        .requires(s -> s.getSender() instanceof Player)
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> delWarp(api, messages, warps, gm,
                                        (Player) c.getSource().getSender(),
                                        StringArgumentType.getString(c, "name"))))
        );

        cmdReg.attachAdminSubcommand(
                new IslandCommandRegistry.SubcommandMeta(
                        "delwarp", "delwarp <player> <warp>",
                        "as_warps:warps.admin-delwarp-desc", "aethersky.admin", "warps", ownerAddonId
                ),
                () -> Commands.literal("delwarp")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("warp", StringArgumentType.word())
                                        .executes(c -> adminDelWarp(api, messages, warps,
                                                c.getSource().getSender(),
                                                StringArgumentType.getString(c, "player"),
                                                StringArgumentType.getString(c, "warp")))))
        );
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
        if (!hasManagePerm(p, isl)) {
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
        if (!hasManagePerm(p, isl)) {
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
