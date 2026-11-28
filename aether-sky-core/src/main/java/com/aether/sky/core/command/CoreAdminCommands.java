package com.aether.sky.core.command;

import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.CommandRegistrar;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.IslandManagerImpl;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Core {@code /aethersky} administrative Brigadier commands.
 */
public final class CoreAdminCommands {

    private CoreAdminCommands() {
    }

    public static void register(CommandRegistrar registrar, AetherSkyCore core) {
        SuggestionProvider<CommandSourceStack> onlinePlayers = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(p.getName());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> gameModes = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (GameModeAddon gm : core.addons().gameModes()) {
                if (gm.gameModeId().toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(gm.gameModeId());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> dimensions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (String d : List.of("overworld", "nether", "end")) {
                if (d.startsWith(rem)) {
                    b.suggest(d);
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> settingSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (IslandSetting s : core.permissions().allSettings()) {
                if (s.key().getKey().startsWith(rem)) {
                    b.suggest(s.key().getKey());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> biomeSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            try {
                for (Biome biome : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME)) {
                    if (biome.key().value().startsWith(rem)) {
                        b.suggest(biome.key().value());
                    }
                }
            } catch (Throwable ignored) {
            }
            return b.buildFuture();
        };

        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("aethersky")
                .requires(src -> src.getSender().hasPermission("aethersky.admin"))
                .then(Commands.literal("reload").executes(ctx -> reloadAll(core, ctx.getSource().getSender())))
                .then(Commands.literal("addons").executes(ctx -> listAddons(core, ctx.getSource().getSender())))
                .then(Commands.literal("info")
                        .executes(ctx -> showSystemInfo(core, ctx.getSource().getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> inspectPlayerIsland(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("inspect").executes(ctx -> inspectHere(core, ctx.getSource().getSender())))
                .then(Commands.literal("bypass").executes(ctx -> toggleBypass(core, ctx.getSource().getSender())))
                .then(Commands.literal("why").executes(ctx -> toggleWhy(core, ctx.getSource().getSender())))
                .then(Commands.literal("setspawn").executes(ctx -> setServerSpawn(core, ctx.getSource().getSender())))
                .then(Commands.literal("spawn")
                        .executes(ctx -> spawnSelf(core, ctx.getSource().getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> spawnOther(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("tp")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminTp(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), "overworld"))
                                .then(Commands.argument("dimension", StringArgumentType.word())
                                        .suggests(dimensions)
                                        .executes(ctx -> adminTp(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "dimension"))))))
                .then(Commands.literal("create")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminCreate(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), null, null))
                                .then(Commands.argument("gameMode", StringArgumentType.word())
                                        .suggests(gameModes)
                                        .executes(ctx -> adminCreate(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "gameMode"), null))
                                        .then(Commands.argument("schematic", StringArgumentType.word())
                                                .executes(ctx -> adminCreate(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "gameMode"),
                                                        StringArgumentType.getString(ctx, "schematic")))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminDelete(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("reset")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminReset(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), null))
                                .then(Commands.argument("schematic", StringArgumentType.word())
                                        .executes(ctx -> adminReset(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "schematic"))))))
                .then(Commands.literal("setowner")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("newOwner", StringArgumentType.word())
                                        .suggests(onlinePlayers)
                                        .executes(ctx -> adminSetOwner(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "newOwner"))))))
                .then(Commands.literal("addmember")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .suggests(onlinePlayers)
                                        .executes(ctx -> adminAddMember(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"))))))
                .then(Commands.literal("kick")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .suggests(onlinePlayers)
                                        .executes(ctx -> adminKickMember(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"))))))
                .then(Commands.literal("setradius")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("radius", IntegerArgumentType.integer(8, 2048))
                                        .executes(ctx -> adminSetRadius(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("setbiome")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("biome", StringArgumentType.word())
                                        .suggests(biomeSuggestions)
                                        .executes(ctx -> adminSetBiome(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "biome"))))))
                .then(Commands.literal("setting")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("setting", StringArgumentType.word())
                                        .suggests(settingSuggestions)
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(ctx -> adminSetSetting(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "setting"),
                                                        BoolArgumentType.getBool(ctx, "value")))))))
                .then(Commands.literal("lock")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminSetLock(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), true))))
                .then(Commands.literal("open")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminSetLock(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), false))))
                .then(Commands.literal("undelete")
                        .executes(ctx -> listSoftDeleted(core, ctx.getSource().getSender()))
                        .then(Commands.argument("islandId", StringArgumentType.word())
                                .executes(ctx -> adminUndelete(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "islandId")))))
                .then(Commands.literal("purge")
                        .then(Commands.literal("protect")
                                .executes(ctx -> togglePurgeProtectHere(core, ctx.getSource().getSender()))
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests(onlinePlayers)
                                        .executes(ctx -> togglePurgeProtectPlayer(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.argument("days", IntegerArgumentType.integer(1, 3650))
                                .executes(ctx -> adminPurge(core, ctx.getSource().getSender(),
                                        IntegerArgumentType.getInteger(ctx, "days")))))
                .then(Commands.literal("setresets")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("count", IntegerArgumentType.integer(0, 10000))
                                        .executes(ctx -> adminSetResets(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("spy")
                        .executes(ctx -> toggleSpy(core, ctx.getSource().getSender())))
                .then(Commands.literal("schem")
                        .then(Commands.literal("pos1").executes(ctx -> schemPos(core, ctx.getSource().getSender(), true)))
                        .then(Commands.literal("pos2").executes(ctx -> schemPos(core, ctx.getSource().getSender(), false)))
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> schemSave(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name"))))))
                .then(Commands.literal("db")
                        .then(Commands.literal("export")
                                .executes(ctx -> dbExport(core, ctx.getSource().getSender(), null))
                                .then(Commands.argument("file", StringArgumentType.word())
                                        .executes(ctx -> dbExport(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "file")))))
                        .then(Commands.literal("import")
                                .then(Commands.argument("file", StringArgumentType.word())
                                        .executes(ctx -> dbImport(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "file"))))));

        registrar.register(root, "AetherSky core administration command", List.of("asky"));
    }

    private static int reloadAll(AetherSkyCore core, CommandSender sender) {
        Locale locale = localeOf(sender);
        long start = System.nanoTime();
        core.reloadAll().whenComplete((v, err) -> {
            long ms = (System.nanoTime() - start) / 1_000_000L;
            if (err != null) {
                core.messages().send(sender, locale, "admin.reload-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.reloaded", Placeholder.unparsed("ms", String.valueOf(ms)));
            }
        });
        return 1;
    }

    private static int listAddons(AetherSkyCore core, CommandSender sender) {
        Locale locale = localeOf(sender);
        var addons = core.addons().addons();
        if (addons.isEmpty()) {
            core.messages().send(sender, locale, "admin.addons-empty");
            return 1;
        }
        core.messages().send(sender, locale, "admin.addons-header", Placeholder.unparsed("count", String.valueOf(addons.size())));
        for (AetherAddon addon : addons) {
            var d = addon.context().description();
            Component gmTag = addon instanceof GameModeAddon g
                    ? core.messages().render(locale, "admin.addons-gamemode-tag", Placeholder.unparsed("id", g.gameModeId()))
                    : Component.empty();
            core.messages().send(sender, locale, "admin.addons-entry",
                    Placeholder.unparsed("name", d.name()),
                    Placeholder.unparsed("version", d.version()),
                    Placeholder.unparsed("state", addon.state().name()),
                    Placeholder.component("gamemode", gmTag));
        }
        return 1;
    }

    private static int showSystemInfo(AetherSkyCore core, CommandSender sender) {
        core.messages().send(sender, localeOf(sender), "admin.info",
                Placeholder.unparsed("runtime", core.isFolia() ? "Folia" : "Paper"),
                Placeholder.unparsed("engine", core.worldEdit().engineId()),
                Placeholder.unparsed("folia_safe", String.valueOf(core.worldEdit().isFoliaSafe())),
                Placeholder.unparsed("islands", String.valueOf(core.spatial().allActiveIslands().size())),
                Placeholder.unparsed("holograms", String.valueOf(core.visuals().holograms().isAvailable())),
                Placeholder.unparsed("npcs", String.valueOf(core.visuals().npcs().isAvailable())));
        return 1;
    }

    private static int toggleBypass(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player, core.toggleBypass(player) ? "admin.bypass-enabled" : "admin.bypass-disabled");
        }
        return 1;
    }

    private static int toggleWhy(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player, core.toggleDebug(player) ? "admin.why-enabled" : "admin.why-disabled");
        }
        return 1;
    }

    private static int setServerSpawn(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player == null) {
            return 1;
        }
        IslandPoint pt = IslandPoint.of(player.getLocation());
        runAsync(core, player, player.locale(), core.teleports().setServerSpawn(pt), "admin.spawn-set",
                Placeholder.unparsed("world", pt.worldName()),
                Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", pt.x())),
                Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", pt.y())),
                Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", pt.z())));
        return 1;
    }

    private static int spawnSelf(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.teleports().teleportToSpawn(player).thenAccept(ok ->
                    core.messages().send(player, ok ? "admin.spawn-teleported" : "teleport.unsafe-location"));
        }
        return 1;
    }

    private static int spawnOther(AetherSkyCore core, CommandSender sender, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            core.messages().send(sender, localeOf(sender), "admin.unknown-player", Placeholder.unparsed("player", name));
            return 1;
        }
        core.teleports().teleportToSpawn(target).thenAccept(ok ->
                core.messages().send(sender, localeOf(sender),
                        ok ? "admin.spawn-teleported-other" : "teleport.unsafe-location",
                        Placeholder.unparsed("player", target.getName())));
        return 1;
    }

    private static int inspectHere(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player == null) {
            return 1;
        }
        Optional<Island> isl = core.spatial().getIslandAt(player.getLocation());
        if (isl.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-island-here");
        } else {
            sendIslandDetail(core, sender, isl.get());
        }
        return 1;
    }

    private static int inspectPlayerIsland(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> sendIslandDetail(core, sender, isl));
        return 1;
    }

    private static void sendIslandDetail(AetherSkyCore core, CommandSender sender, Island isl) {
        core.messages().send(sender, localeOf(sender), "admin.inspect-body",
                Placeholder.unparsed("id", isl.id().toString()),
                Placeholder.unparsed("gamemode", isl.gameModeId()),
                Placeholder.unparsed("owner", core.players().resolveName(isl.owner())),
                Placeholder.unparsed("world", isl.geometry().primaryWorld()),
                Placeholder.unparsed("gx", String.valueOf(isl.geometry().gridX())),
                Placeholder.unparsed("gz", String.valueOf(isl.geometry().gridZ())),
                Placeholder.unparsed("cx", String.valueOf(isl.geometry().centerX())),
                Placeholder.unparsed("cy", String.valueOf(isl.geometry().centerY())),
                Placeholder.unparsed("cz", String.valueOf(isl.geometry().centerZ())),
                Placeholder.unparsed("radius", String.valueOf(isl.geometry().protectionRadius())),
                Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())),
                Placeholder.unparsed("members", String.valueOf(isl.membership().members().size() + 1)),
                Placeholder.unparsed("coops", String.valueOf(isl.membership().coops().size())),
                Placeholder.unparsed("bans", String.valueOf(isl.membership().banned().size())),
                Placeholder.unparsed("homes", String.valueOf(isl.geometry().homes().size())));
    }

    private static int adminTp(AetherSkyCore core, CommandSender sender, String playerName, String dimRaw) {
        Player admin = requirePlayer(core, sender);
        Optional<Island> islOpt = admin != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (admin == null || islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        World.Environment env = switch (dimRaw.toLowerCase(Locale.ROOT)) {
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        if (env == World.Environment.NORMAL) {
            core.teleports().teleportToIsland(admin, isl, "default").thenAccept(ok -> {
                if (!ok) {
                    core.messages().send(admin, "teleport.unsafe-location");
                }
            });
            return 1;
        }
        String worldName = core.worlds().worldForGameMode(isl.gameModeId(), env).orElse(null);
        World targetWorld = worldName != null ? Bukkit.getWorld(worldName) : null;
        if (targetWorld == null) {
            core.messages().send(admin, "admin.dimension-unavailable", Placeholder.unparsed("dimension", env.name()));
            return 1;
        }
        IslandPoint dest = IslandPoint.of(
                worldName,
                isl.geometry().centerX() + 0.5,
                Math.max(targetWorld.getMinHeight() + 16.0,
                        Math.min(targetWorld.getMaxHeight() - 32.0, isl.geometry().centerY() + 1.0)),
                isl.geometry().centerZ() + 0.5
        );
        core.islands().ensureDimensionPasted(isl, env)
                .thenCompose(v -> core.teleports().teleportSafe(admin, dest))
                .thenAccept(ok -> {
                    if (!ok) {
                        core.messages().send(admin, "teleport.unsafe-location");
                    }
                });
        return 1;
    }

    private static int adminCreate(AetherSkyCore core, CommandSender sender, String playerName,
                                   @Nullable String gameModeId, @Nullable String schematic) {
        UUID targetId = resolvePlayerUuid(core, sender, playerName);
        GameModeAddon gm = targetId != null ? resolveGameMode(core, sender, gameModeId) : null;
        if (targetId != null && gm != null) {
            runAsync(core, sender, localeOf(sender), core.islands().createIsland(targetId, gm, schematic),
                    "admin.created", Placeholder.unparsed("player", playerName), Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    private static int adminDelete(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().deleteIsland(isl),
                        "admin.deleted", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminReset(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String schematic) {
        Player actor = sender instanceof Player p ? p : null;
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().resetIsland(isl, actor, schematic),
                        "admin.reset", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminSetOwner(AetherSkyCore core, CommandSender sender, String islandPlayer, String newOwnerName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID newOwnerId = resolvePlayerUuid(core, sender, newOwnerName);
        if (islOpt.isPresent() && newOwnerId != null) {
            runAsync(core, sender, localeOf(sender), core.islands().transferOwner(islOpt.get(), newOwnerId),
                    "admin.owner-transferred", Placeholder.unparsed("player", newOwnerName));
        }
        return 1;
    }

    private static int adminAddMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (islOpt.isPresent() && targetId != null) {
            runAsync(core, sender, localeOf(sender), core.islands().addMember(islOpt.get(), targetId, null),
                    "admin.member-added", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", islandPlayer));
        }
        return 1;
    }

    private static int adminKickMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (islOpt.isEmpty() || targetId == null) {
            return 1;
        }
        if (islOpt.get().owner().equals(targetId)) {
            core.messages().send(sender, localeOf(sender), "admin.cannot-kick-owner");
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islands().removeMember(islOpt.get(), targetId, true),
                "admin.member-kicked", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", islandPlayer));
        return 1;
    }

    private static int adminSetRadius(AetherSkyCore core, CommandSender sender, String playerName, int radius) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().setProtectionRadius(isl, radius),
                        "admin.radius-updated", Placeholder.unparsed("player", playerName),
                        Placeholder.unparsed("radius", String.valueOf(radius))));
        return 1;
    }

    @SuppressWarnings("UnstableApiUsage")
    private static int adminSetBiome(AetherSkyCore core, CommandSender sender, String playerName, String biomeRaw) {
        Locale locale = localeOf(sender);
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islOpt.isEmpty()) {
            return 1;
        }
        NamespacedKey key = NamespacedKey.fromString(biomeRaw.trim().toLowerCase(Locale.ROOT));
        Biome biome = key != null ? RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key) : null;
        if (biome == null) {
            core.messages().send(sender, locale, "admin.unknown-biome", Placeholder.unparsed("biome", biomeRaw));
            return 1;
        }
        runAsync(core, sender, locale, core.islands().setBiome(islOpt.get(), biome),
                "admin.biome-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("biome", biome.key().value()));
        return 1;
    }

    private static int adminSetSetting(AetherSkyCore core, CommandSender sender, String playerName, String settingKey, boolean value) {
        Locale locale = localeOf(sender);
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Optional<IslandSetting> setting = core.permissions().getSetting(settingKey);
        if (setting.isEmpty()) {
            core.messages().send(sender, locale, "admin.unknown-setting", Placeholder.unparsed("setting", settingKey));
            return 1;
        }
        runAsync(core, sender, locale, core.islands().setSetting(islOpt.get(), setting.get(), value),
                "admin.setting-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("setting", setting.get().key().getKey()), Placeholder.unparsed("value", String.valueOf(value)));
        return 1;
    }

    private static int adminSetLock(AetherSkyCore core, CommandSender sender, String playerName, boolean lock) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().setSetting(isl, BuiltInSettings.VISITOR_ALLOW, !lock),
                        lock ? "admin.island-locked" : "admin.island-opened", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int listSoftDeleted(AetherSkyCore core, CommandSender sender) {
        Locale locale = localeOf(sender);
        var list = core.mutableIslands().softDeletedIslandsSnapshot();
        if (list.isEmpty()) {
            core.messages().send(sender, locale, "admin.undelete-empty");
            return 1;
        }
        for (IslandImpl isl : list) {
            core.messages().send(sender, locale, "admin.undelete-entry",
                    Placeholder.unparsed("id", isl.id().toString()),
                    Placeholder.unparsed("owner", core.players().resolveName(isl.owner())),
                    Placeholder.unparsed("gamemode", isl.gameModeId()));
        }
        return 1;
    }

    private static int adminUndelete(AetherSkyCore core, CommandSender sender, String rawId) {
        Locale locale = localeOf(sender);
        UUID id;
        try {
            id = UUID.fromString(rawId.trim());
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, locale, "admin.undelete-not-found", Placeholder.unparsed("id", rawId));
            return 1;
        }
        core.islands().undeleteIsland(id).whenComplete((ok, err) -> {
            if (err != null || !Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, locale, "admin.undelete-not-found", Placeholder.unparsed("id", id.toString()));
            } else {
                core.messages().send(sender, locale, "admin.undelete-done", Placeholder.unparsed("id", id.toString()));
            }
        });
        return 1;
    }

    private static int adminPurge(AetherSkyCore core, CommandSender sender, int days) {
        Locale locale = localeOf(sender);
        core.islands().purgeInactiveIslands(Duration.ofDays(days)).whenComplete((count, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.purge-done",
                        Placeholder.unparsed("count", String.valueOf(count)));
            }
        });
        return 1;
    }

    private static int togglePurgeProtectHere(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        Optional<Island> isl = core.spatial().getIslandAt(p.getLocation());
        if (isl.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-island-here");
            return 1;
        }
        return applyPurgeProtect(core, sender, isl.get(), core.players().resolveName(isl.get().owner()));
    }

    private static int togglePurgeProtectPlayer(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> applyPurgeProtect(core, sender, isl, playerName));
        return 1;
    }

    private static int applyPurgeProtect(AetherSkyCore core, CommandSender sender, Island isl, String ownerLabel) {
        boolean next = !Boolean.TRUE.equals(isl.meta().get(IslandManagerImpl.KEY_PURGE_PROTECTED).orElse(false));
        isl.meta().set(IslandManagerImpl.KEY_PURGE_PROTECTED, next);
        core.messages().send(sender, localeOf(sender), "admin.purge-protect-toggled",
                Placeholder.unparsed("player", ownerLabel),
                Placeholder.unparsed("state", String.valueOf(next)));
        return 1;
    }

    private static int adminSetResets(AetherSkyCore core, CommandSender sender, String playerName, int count) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid != null) {
            runAsync(core, sender, localeOf(sender), core.players().setResetCount(pid, count),
                    "admin.setresets-done", Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(count)));
        }
        return 1;
    }

    private static int toggleSpy(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p != null) {
            core.messages().send(p, core.teamChat().toggleSpy(p.getUniqueId()) ? "admin.spy-enabled" : "admin.spy-disabled");
        }
        return 1;
    }

    private static int schemPos(AetherSkyCore core, CommandSender sender, boolean pos1) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        var loc = p.getLocation();
        if (pos1) {
            core.schematicCapture().setPos1(p.getUniqueId(), loc);
        } else {
            core.schematicCapture().setPos2(p.getUniqueId(), loc);
        }
        core.messages().send(p, pos1 ? "admin.schem-pos1" : "admin.schem-pos2",
                Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
        return 1;
    }

    private static int schemSave(AetherSkyCore core, CommandSender sender, String name) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        core.schematicCapture().capture(p.getUniqueId(), name).whenComplete((path, err) -> {
            if (err != null) {
                if (String.valueOf(err.getMessage()).contains("NEED_BOTH_POSITIONS")) {
                    core.messages().send(p, "admin.schem-need-both");
                } else {
                    core.messages().send(p, "admin.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                core.messages().send(p, "admin.schem-saved", Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    private static int dbExport(AetherSkyCore core, CommandSender sender, @Nullable String file) {
        Locale locale = localeOf(sender);
        core.backups().exportSnapshot(file).whenComplete((path, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.db-exported",
                        Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    private static int dbImport(AetherSkyCore core, CommandSender sender, String file) {
        Locale locale = localeOf(sender);
        core.backups().importSnapshot(file).whenComplete((count, err) -> {
            if (err != null) {
                if (String.valueOf(err.getMessage()).contains("BACKUP_NOT_FOUND")) {
                    core.messages().send(sender, locale, "admin.db-not-found", Placeholder.unparsed("file", file));
                } else {
                    core.messages().send(sender, locale, "admin.action-failed",
                            Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                core.messages().send(sender, locale, "admin.db-imported",
                        Placeholder.unparsed("count", String.valueOf(count)),
                        Placeholder.unparsed("file", file));
            }
        });
        return 1;
    }

    static @Nullable Player requirePlayer(AetherSkyCore core, CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        core.messages().send(sender, null, "admin.player-only");
        return null;
    }

    static void runAsync(AetherSkyCore core, CommandSender sender, @Nullable Locale locale,
                         CompletableFuture<?> future, String successKey, TagResolver... tags) {
        future.whenComplete((v, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, successKey, tags);
            }
        });
    }

    private static @Nullable GameModeAddon resolveGameMode(AetherSkyCore core, CommandSender sender, @Nullable String gameModeId) {
        Collection<GameModeAddon> gms = core.addons().gameModes();
        if (gms.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-gamemodes");
            return null;
        }
        if (gameModeId == null || gameModeId.isBlank()) {
            return gms.iterator().next();
        }
        Optional<GameModeAddon> found = core.addons().getGameMode(gameModeId);
        if (found.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gameModeId));
            return null;
        }
        return found.get();
    }

    static Optional<Island> resolveIslandByPlayer(AetherSkyCore core, CommandSender sender, String playerName) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) {
            return Optional.empty();
        }
        Collection<Island> list = core.spatial().getIslandsByMember(pid);
        if (list.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.player-no-island", Placeholder.unparsed("player", playerName));
            return Optional.empty();
        }
        return Optional.of(list.iterator().next());
    }

    static @Nullable UUID resolvePlayerUuid(AetherSkyCore core, CommandSender sender, String name) {
        Optional<UUID> resolved = core.players().resolveUuid(name);
        if (resolved.isPresent()) {
            return resolved.get();
        }
        core.messages().send(sender, localeOf(sender), "admin.unknown-player", Placeholder.unparsed("player", name));
        return null;
    }

    static @Nullable Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : null;
    }
}
