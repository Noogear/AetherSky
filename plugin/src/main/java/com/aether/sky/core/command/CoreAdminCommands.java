package com.aether.sky.core.command;

import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.CommandRegistrar;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.island.Island;
import java.time.Instant;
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
                .then(Commands.literal("save").executes(ctx -> dbFlush(core, ctx.getSource().getSender())))
                .then(Commands.literal("dump").executes(ctx -> dumpDiagnostics(core, ctx.getSource().getSender())))
                .then(Commands.literal("housekeeping")
                        .then(Commands.literal("run").executes(ctx -> runHousekeeping(core, ctx.getSource().getSender()))))
                .then(Commands.literal("regions")
                        .then(Commands.literal("scan")
                                .then(Commands.argument("world", StringArgumentType.word())
                                        .executes(ctx -> regionsAction(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "world"), false))))
                        .then(Commands.literal("purge")
                                .then(Commands.argument("world", StringArgumentType.word())
                                        .executes(ctx -> regionsAction(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "world"), true)))))
                .then(Commands.literal("pregen")
                        .then(Commands.literal("status").executes(ctx -> pregenStatus(core, ctx.getSource().getSender())))
                        .then(Commands.literal("stop").executes(ctx -> pregenStop(core, ctx.getSource().getSender())))
                        .then(Commands.literal("start")
                                .then(Commands.argument("gamemode", StringArgumentType.word()).suggests(gameModes)
                                        .then(Commands.argument("slots", IntegerArgumentType.integer(1, 500))
                                                .executes(ctx -> pregenStart(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "gamemode"), IntegerArgumentType.getInteger(ctx, "slots"), 2))))))
                .then(Commands.literal("snapshot")
                        .then(Commands.literal("create")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> snapshotCreate(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), null))
                                        .then(Commands.argument("label", StringArgumentType.word())
                                                .executes(ctx -> snapshotCreate(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), StringArgumentType.getString(ctx, "label"))))))
                        .then(Commands.literal("list")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> snapshotList(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.literal("restore")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(ctx -> snapshotRestore(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), StringArgumentType.getString(ctx, "name"))))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(ctx -> snapshotDelete(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), StringArgumentType.getString(ctx, "name")))))))
                .then(Commands.literal("audit")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> showAudit(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), 10))
                                .then(Commands.argument("limit", IntegerArgumentType.integer(1, 50))
                                        .executes(ctx -> showAudit(core, ctx.getSource().getSender(), StringArgumentType.getString(ctx, "player"), IntegerArgumentType.getInteger(ctx, "limit"))))))
                .then(Commands.literal("addons").executes(ctx -> listAddons(core, ctx.getSource().getSender())))
                .then(Commands.literal("addon")
                        .then(Commands.literal("list").executes(ctx -> listAddons(core, ctx.getSource().getSender())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> addonInfo(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("reload")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> addonReload(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("unload")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> addonUnload(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "id"))))))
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
                .then(Commands.literal("clearspawn").executes(ctx -> clearServerSpawn(core, ctx.getSource().getSender())))
                .then(Commands.literal("safeloc").executes(ctx -> checkSafeLocation(core, ctx.getSource().getSender())))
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
                                        StringArgumentType.getString(ctx, "player"), false))
                                .then(Commands.literal("hard")
                                        .executes(ctx -> adminDelete(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"), true)))))
                .then(Commands.literal("reset")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminReset(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"), null))
                                .then(Commands.argument("schematic", StringArgumentType.word())
                                        .executes(ctx -> adminReset(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "schematic"))))))
                .then(Commands.literal("evacuate")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminEvacuate(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("resethomes")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(ctx -> adminResetHomes(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("setname")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> adminSetName(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name"))))))
                .then(Commands.literal("setdesc")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("description", StringArgumentType.greedyString())
                                        .executes(ctx -> adminSetDesc(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "description"))))))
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
                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 2048))
                                        .executes(ctx -> adminSetRadius(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("setmaxradius")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("maxRadius", IntegerArgumentType.integer(1, 2048))
                                        .executes(ctx -> adminSetMaxRadius(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                IntegerArgumentType.getInteger(ctx, "maxRadius"))))))
                .then(Commands.literal("setbiome")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.argument("biome", StringArgumentType.word())
                                        .suggests(biomeSuggestions)
                                        .executes(ctx -> adminSetBiome(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "biome"), "overworld"))
                                        .then(Commands.argument("dimension", StringArgumentType.word())
                                                .suggests(dimensions)
                                                .executes(ctx -> adminSetBiome(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "biome"),
                                                        StringArgumentType.getString(ctx, "dimension")))))))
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
                .then(CoreAdminBlueprintCommands.buildSchemBranch(core, gameModes))
                .then(CoreAdminBlueprintCommands.buildBlueprintBranch(core, gameModes))
                .then(Commands.literal("cluster")
                        .then(Commands.literal("status").executes(ctx -> clusterStatus(core, ctx.getSource().getSender())))
                        .then(Commands.literal("poll").executes(ctx -> clusterPoll(core, ctx.getSource().getSender())))
                        .then(Commands.literal("prune").executes(ctx -> clusterPrune(core, ctx.getSource().getSender()))))
                .then(Commands.literal("db")
                        .then(Commands.literal("status").executes(ctx -> dbStatus(core, ctx.getSource().getSender())))
                        .then(Commands.literal("flush").executes(ctx -> dbFlush(core, ctx.getSource().getSender())))
                        .then(Commands.literal("export")
                                .executes(ctx -> dbExport(core, ctx.getSource().getSender(), null))
                                .then(Commands.argument("file", StringArgumentType.word())
                                        .executes(ctx -> dbExport(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "file")))))
                        .then(Commands.literal("import")
                                .then(Commands.argument("file", StringArgumentType.word())
                                        .executes(ctx -> dbImport(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "file"))))));

        CoreAdminExtendedCommands.attachAll(root, core, onlinePlayers);
        registrar.register(root, "AetherSky core administration command", List.of("as", "asky"));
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



    private static int snapshotCreate(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String label) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        UUID actorId = sender instanceof Player p ? p.getUniqueId() : null;
        core.snapshots().createSnapshot(islandOpt.get(), label, actorId).whenComplete((info, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-created",
                        Placeholder.unparsed("name", info.name()),
                        Placeholder.unparsed("bytes", String.valueOf(info.sizeBytes())));
            }
        });
        return 1;
    }

    private static int snapshotList(AetherSkyCore core, CommandSender sender, String playerName) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        List<IslandSnapshotService.SnapshotInfo> list = core.snapshots().listSnapshots(islandOpt.get().id());
        core.messages().send(sender, localeOf(sender), "admin.snapshot-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandSnapshotService.SnapshotInfo info : list) {
            core.messages().send(sender, localeOf(sender), "admin.snapshot-list-entry",
                    Placeholder.unparsed("name", info.name()),
                    Placeholder.unparsed("bytes", String.valueOf(info.sizeBytes())),
                    Placeholder.unparsed("time", Instant.ofEpochMilli(info.createdAt()).toString()));
        }
        return 1;
    }

    private static int snapshotRestore(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        UUID actorId = sender instanceof Player p ? p.getUniqueId() : null;
        core.snapshots().restoreSnapshot(islandOpt.get(), name, actorId).whenComplete((res, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-restore-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-restored",
                        Placeholder.unparsed("name", name),
                        Placeholder.unparsed("player", playerName));
            }
        });
        return 1;
    }

    private static int snapshotDelete(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        boolean ok = core.snapshots().deleteSnapshot(islandOpt.get().id(), name);
        core.messages().send(sender, localeOf(sender), ok ? "admin.snapshot-deleted" : "admin.snapshot-not-found",
                Placeholder.unparsed("name", name));
        return 1;
    }

    private static int runHousekeeping(AetherSkyCore core, CommandSender sender) {
        core.housekeeping().runOnce().whenComplete((res, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.housekeeping-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.housekeeping-done",
                        Placeholder.unparsed("audit", String.valueOf(res.purgedAuditRows())),
                        Placeholder.unparsed("cooldowns", String.valueOf(res.purgedCooldownRows())),
                        Placeholder.unparsed("tp", String.valueOf(res.purgedStaleTpRows())));
            }
        });
        return 1;
    }

    private static int regionsAction(AetherSkyCore core, CommandSender sender, String worldName, boolean purge) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            core.messages().send(sender, localeOf(sender), "admin.world-not-loaded", Placeholder.unparsed("world", worldName));
            return 1;
        }
        var extra = core.mutableIslands().softDeletedSnapshot();
        if (!purge) {
            var candidates = core.regionPurge().scanPurgeableRegions(world, extra);
            long bytes = candidates.stream().mapToLong(c -> c.sizeBytes()).sum();
            core.messages().send(sender, localeOf(sender), "admin.regions-scan",
                    Placeholder.unparsed("world", worldName),
                    Placeholder.unparsed("count", String.valueOf(candidates.size())),
                    Placeholder.unparsed("kb", String.valueOf(bytes / 1024L)));
        } else {
            var report = core.regionPurge().purgeEmptyRegions(world, extra);
            core.messages().send(sender, localeOf(sender), "admin.regions-purge",
                    Placeholder.unparsed("world", worldName),
                    Placeholder.unparsed("deleted", String.valueOf(report.deletedRegions())),
                    Placeholder.unparsed("scanned", String.valueOf(report.scannedRegions())),
                    Placeholder.unparsed("kb", String.valueOf(report.reclaimedBytes() / 1024L)));
        }
        return 1;
    }

    private static int pregenStart(AetherSkyCore core, CommandSender sender, String gmId, int slots, int chunkRadius) {
        Optional<GameModeAddon> gm = core.addons().getGameMode(gmId);
        if (gm.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.gamemode-unknown", Placeholder.unparsed("gamemode", gmId));
            return 1;
        }
        core.messages().send(sender, localeOf(sender), "admin.pregen-started",
                Placeholder.unparsed("gamemode", gmId),
                Placeholder.unparsed("slots", String.valueOf(slots)));
        core.chunkPregen().pregenUpcomingSlots(gm.get(), core.mutableIslands().allocatorFor(gmId), slots, chunkRadius)
                .whenComplete((st, err) -> {
                    if (err != null) {
                        core.messages().send(sender, localeOf(sender), "admin.pregen-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                    } else {
                        core.messages().send(sender, localeOf(sender), "admin.pregen-done",
                                Placeholder.unparsed("completed", String.valueOf(st.completedChunks())),
                                Placeholder.unparsed("total", String.valueOf(st.totalChunks())));
                    }
                });
        return 1;
    }

    private static int pregenStatus(AetherSkyCore core, CommandSender sender) {
        var st = core.chunkPregen().status();
        core.messages().send(sender, localeOf(sender), "admin.pregen-status",
                Placeholder.unparsed("running", String.valueOf(st.running())),
                Placeholder.unparsed("world", st.worldName()),
                Placeholder.unparsed("completed", String.valueOf(st.completedChunks())),
                Placeholder.unparsed("total", String.valueOf(st.totalChunks())));
        return 1;
    }

    private static int pregenStop(AetherSkyCore core, CommandSender sender) {
        boolean stopped = core.chunkPregen().cancel();
        core.messages().send(sender, localeOf(sender), stopped ? "admin.pregen-stopped" : "admin.pregen-not-running");
        return 1;
    }

    private static int dumpDiagnostics(AetherSkyCore core, CommandSender sender) {
        core.diagnostics().writeDump().whenComplete((path, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.dump-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.dump-done", Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    private static int showAudit(AetherSkyCore core, CommandSender sender, String playerName, int limit) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        Island island = islandOpt.get();
        core.auditLog().listRecent(island.id(), limit).whenComplete((entries, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.audit-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                return;
            }
            core.messages().send(sender, localeOf(sender), "admin.audit-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(entries.size())));
            for (AuditEntry entry : entries) {
                String actor = entry.actorId() != null ? core.players().resolveName(entry.actorId()) : "SYSTEM";
                String target = entry.targetId() != null ? " -> " + core.players().resolveName(entry.targetId()) : "";
                String detail = entry.detail().isBlank() ? "" : " (" + entry.detail() + ")";
                core.messages().send(sender, localeOf(sender), "admin.audit-entry",
                        Placeholder.unparsed("time", Instant.ofEpochMilli(entry.createdAt()).toString()),
                        Placeholder.unparsed("action", entry.action().name()),
                        Placeholder.unparsed("actor", actor),
                        Placeholder.unparsed("target", target),
                        Placeholder.unparsed("detail", detail));
            }
        });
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
                Placeholder.unparsed("min_radius", String.valueOf(core.islands().radiusBounds(isl).min())),
                Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())),
                Placeholder.unparsed("diameter", String.valueOf(isl.geometry().protectionRadius() * 2 + 1)),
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
            runAsync(core, sender, localeOf(sender), core.mutableIslands().createIsland(targetId, gm, schematic, true),
                    "admin.created", Placeholder.unparsed("player", playerName), Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    private static int adminDelete(AetherSkyCore core, CommandSender sender, String playerName, boolean hard) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender),
                        hard ? core.islands().hardDeleteIsland(isl) : core.islands().deleteIsland(isl),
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
                runRadiusAsync(core, sender, core.islands().setProtectionRadius(isl, radius), () ->
                        core.messages().send(sender, localeOf(sender), "admin.radius-updated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("radius", String.valueOf(isl.geometry().protectionRadius())),
                                Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())),
                                Placeholder.unparsed("diameter", String.valueOf(isl.geometry().protectionRadius() * 2 + 1)))));
        return 1;
    }

    private static int adminSetMaxRadius(AetherSkyCore core, CommandSender sender, String playerName, int maxRadius) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runRadiusAsync(core, sender, core.islands().setMaxRadius(isl, maxRadius), () ->
                        core.messages().send(sender, localeOf(sender), "admin.max-radius-updated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("radius", String.valueOf(isl.geometry().protectionRadius())),
                                Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())))));
        return 1;
    }

    private static void runRadiusAsync(AetherSkyCore core, CommandSender sender, CompletableFuture<Void> future, Runnable onSuccess) {
        Locale locale = localeOf(sender);
        future.whenComplete((v, err) -> {
            if (err == null) {
                onSuccess.run();
                return;
            }
            Throwable root = err instanceof java.util.concurrent.CompletionException && err.getCause() != null ? err.getCause() : err;
            String msg = root.getMessage();
            if (msg != null && msg.startsWith("RADIUS_OUT_OF_RANGE:")) {
                String[] parts = msg.substring("RADIUS_OUT_OF_RANGE:".length()).split(":");
                String min = parts.length > 0 ? parts[0] : "1";
                String max = parts.length > 1 ? parts[1] : "?";
                core.messages().send(sender, locale, "admin.radius-out-of-range",
                        Placeholder.unparsed("min", min),
                        Placeholder.unparsed("max", max));
            } else {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(msg)));
            }
        });
    }

    @SuppressWarnings("UnstableApiUsage")
    private static int adminSetBiome(
            AetherSkyCore core,
            CommandSender sender,
            String playerName,
            String biomeRaw,
            String dimRaw
    ) {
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
        World.Environment env = switch (dimRaw.toLowerCase(Locale.ROOT)) {
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        runAsync(core, sender, locale, core.islands().setBiome(islOpt.get(), biome, env),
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

    private static int clearServerSpawn(AetherSkyCore core, CommandSender sender) {
        runAsync(core, sender, localeOf(sender), core.teleports().setServerSpawn(null), "admin.spawn-cleared");
        return 1;
    }

    private static int checkSafeLocation(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) return 1;
        core.teleports().findSafeLocation(IslandPoint.of(p.getLocation())).thenAccept(opt -> {
            if (opt.isPresent()) {
                IslandPoint pt = opt.get();
                core.messages().send(p, "admin.safeloc-found",
                        Placeholder.unparsed("world", pt.worldName()),
                        Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", pt.x())),
                        Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", pt.y())),
                        Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", pt.z())));
            } else {
                core.messages().send(p, "admin.safeloc-none");
            }
        });
        return 1;
    }

    private static int adminEvacuate(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                core.islands().evacuateVisitors(isl).thenAccept(count ->
                        core.messages().send(sender, localeOf(sender), "admin.evacuated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("count", String.valueOf(count)))));
        return 1;
    }

    private static int adminResetHomes(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().resetHomesToDefault(isl),
                        "admin.homes-reset", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminSetName(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().setName(isl, name),
                        "admin.name-updated", Placeholder.unparsed("player", playerName),
                        Placeholder.unparsed("name", name)));
        return 1;
    }

    private static int adminSetDesc(AetherSkyCore core, CommandSender sender, String playerName, String desc) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().setDescription(isl, desc),
                        "admin.desc-updated", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int addonInfo(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = localeOf(sender);
        Optional<AetherAddon> opt = core.addons().getAddon(id);
        if (opt.isEmpty()) {
            core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
            return 1;
        }
        var d = opt.get().context().description();
        core.messages().send(sender, loc, "admin.addon-info",
                Placeholder.unparsed("id", d.id()),
                Placeholder.unparsed("name", d.name()),
                Placeholder.unparsed("version", d.version()),
                Placeholder.unparsed("state", opt.get().state().name()),
                Placeholder.unparsed("authors", String.join(", ", d.authors())));
        return 1;
    }

    private static int addonReload(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = localeOf(sender);
        core.addons().reloadAddonAsync(id).thenCompose(ok -> {
            if (!Boolean.TRUE.equals(ok)) {
                return java.util.concurrent.CompletableFuture.completedFuture(false);
            }
            return core.blueprints().reloadBundles().thenApply(c -> true);
        }).whenComplete((ok, err) -> {
            if (err != null) {
                core.messages().send(sender, loc, "admin.reload-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else if (Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, loc, "admin.addon-reloaded", Placeholder.unparsed("id", id));
            } else {
                core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
            }
        });
        return 1;
    }

    private static int addonUnload(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = localeOf(sender);
        if (core.addons().unloadAddon(id)) {
            core.mutableBlueprints().syncFromAddons();
            core.messages().send(sender, loc, "admin.addon-unloaded", Placeholder.unparsed("id", id));
        } else {
            core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
        }
        return 1;
    }

    private static int clusterStatus(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        long seq = core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql ? sql.lastSeenSeqId() : 0L;
        int subs = core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql ? sql.subscriberCount() : 0;
        core.messages().send(sender, loc, "admin.cluster-status",
                Placeholder.unparsed("distributed", String.valueOf(core.syncBus().isDistributed())),
                Placeholder.unparsed("node", core.syncBus().nodeId()),
                Placeholder.unparsed("seq", String.valueOf(seq)),
                Placeholder.unparsed("subscribers", String.valueOf(subs)));
        return 1;
    }

    private static int clusterPoll(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        if (!(core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql)) {
            core.messages().send(sender, loc, "admin.cluster-local-only");
            return 1;
        }
        sql.pollOnce().thenAccept(count ->
                core.messages().send(sender, loc, "admin.cluster-polled", Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    private static int clusterPrune(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        if (!(core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql)) {
            core.messages().send(sender, loc, "admin.cluster-local-only");
            return 1;
        }
        sql.pruneExpired().thenAccept(count ->
                core.messages().send(sender, loc, "admin.cluster-pruned", Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    private static int dbStatus(AetherSkyCore core, CommandSender sender) {
        var st = core.mutableStorage().poolStats();
        core.messages().send(sender, localeOf(sender), "admin.db-status",
                Placeholder.unparsed("dialect", st.dialect()),
                Placeholder.unparsed("prefix", st.tablePrefix()),
                Placeholder.unparsed("active", String.valueOf(st.activeConnections())),
                Placeholder.unparsed("idle", String.valueOf(st.idleConnections())),
                Placeholder.unparsed("total", String.valueOf(st.totalConnections())),
                Placeholder.unparsed("awaiting", String.valueOf(st.threadsAwaitingConnection())),
                Placeholder.unparsed("flags", String.valueOf(st.pendingFlagWrites())),
                Placeholder.unparsed("chunks", String.valueOf(st.pendingChunkWrites())),
                Placeholder.unparsed("roles", String.valueOf(st.pendingRoleWrites())),
                Placeholder.unparsed("meta", String.valueOf(st.pendingMetaWrites())));
        return 1;
    }

    private static int dbFlush(AetherSkyCore core, CommandSender sender) {
        runAsync(core, sender, localeOf(sender), core.mutableStorage().flushWriteBehindAsync(), "admin.db-flushed");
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
