package com.aether.sky.core.command;

import com.aether.item.InventoryDrops;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.core.AetherSkyCore;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.aether.sky.core.command.CoreAdminCommands.localeOf;
import static com.aether.sky.core.command.CoreAdminCommands.requirePlayer;

/**
 * Administrative {@code /aethersky schem ...} and {@code /aethersky blueprint ...} subcommand trees.
 */
final class CoreAdminBlueprintCommands {

    private CoreAdminBlueprintCommands() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildSchemBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> gameModes
    ) {
        SuggestionProvider<CommandSourceStack> schemFiles = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (Path p : core.blueprints().listSchematicFiles(null)) {
                String name = p.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(name);
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> rotations = (c, b) -> {
            for (String r : List.of("0", "90", "180", "270")) {
                b.suggest(r);
            }
            return b.buildFuture();
        };

        return Commands.literal("schem")
                .then(Commands.literal("wand").executes(ctx -> schemWand(core, ctx.getSource().getSender())))
                .then(Commands.literal("pos1").executes(ctx -> schemPos(core, ctx.getSource().getSender(), true)))
                .then(Commands.literal("pos2").executes(ctx -> schemPos(core, ctx.getSource().getSender(), false)))
                .then(Commands.literal("origin").executes(ctx -> schemOrigin(core, ctx.getSource().getSender())))
                .then(Commands.literal("show").executes(ctx -> schemShow(core, ctx.getSource().getSender())))
                .then(Commands.literal("clearcache").executes(ctx -> schemClearCache(core, ctx.getSource().getSender())))
                .then(Commands.literal("list")
                        .executes(ctx -> schemList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> schemList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("save")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> schemSave(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"), false, null))
                                .then(Commands.argument("saveAir", BoolArgumentType.bool())
                                        .executes(ctx -> schemSave(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name"),
                                                BoolArgumentType.getBool(ctx, "saveAir"), null))
                                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                                .suggests(gameModes)
                                                .executes(ctx -> schemSave(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        BoolArgumentType.getBool(ctx, "saveAir"),
                                                        StringArgumentType.getString(ctx, "gameMode")))))))
                .then(Commands.literal("paste")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests(schemFiles)
                                .executes(ctx -> {
                                    var bp = core.config().effectiveBlueprints();
                                    return schemPaste(core, ctx.getSource().getSender(),
                                            StringArgumentType.getString(ctx, "name"),
                                            bp.defaultRotationDegrees(), bp.defaultIgnoreAir(),
                                            bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                })
                                .then(Commands.argument("rotation", IntegerArgumentType.integer(0, 270))
                                        .suggests(rotations)
                                        .executes(ctx -> {
                                            var bp = core.config().effectiveBlueprints();
                                            return schemPaste(core, ctx.getSource().getSender(),
                                                    StringArgumentType.getString(ctx, "name"),
                                                    IntegerArgumentType.getInteger(ctx, "rotation"),
                                                    bp.defaultIgnoreAir(), bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                        })
                                        .then(Commands.argument("ignoreAir", BoolArgumentType.bool())
                                                .executes(ctx -> {
                                                    var bp = core.config().effectiveBlueprints();
                                                    return schemPaste(core, ctx.getSource().getSender(),
                                                            StringArgumentType.getString(ctx, "name"),
                                                            IntegerArgumentType.getInteger(ctx, "rotation"),
                                                            BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                            bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                                })
                                                .then(Commands.argument("copyEntities", BoolArgumentType.bool())
                                                        .executes(ctx -> {
                                                            var bp = core.config().effectiveBlueprints();
                                                            return schemPaste(core, ctx.getSource().getSender(),
                                                                    StringArgumentType.getString(ctx, "name"),
                                                                    IntegerArgumentType.getInteger(ctx, "rotation"),
                                                                    BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                                    BoolArgumentType.getBool(ctx, "copyEntities"),
                                                                    bp.defaultCopyBiomes());
                                                        })
                                                        .then(Commands.argument("copyBiomes", BoolArgumentType.bool())
                                                                .executes(ctx -> schemPaste(core, ctx.getSource().getSender(),
                                                                        StringArgumentType.getString(ctx, "name"),
                                                                        IntegerArgumentType.getInteger(ctx, "rotation"),
                                                                        BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                                        BoolArgumentType.getBool(ctx, "copyEntities"),
                                                                        BoolArgumentType.getBool(ctx, "copyBiomes")))))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests(schemFiles)
                                .executes(ctx -> schemDelete(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("gameMode", StringArgumentType.word())
                                        .suggests(gameModes)
                                        .executes(ctx -> schemDelete(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "gameMode"))))))
                .then(Commands.literal("rename")
                        .then(Commands.argument("oldName", StringArgumentType.word())
                                .suggests(schemFiles)
                                .then(Commands.argument("newName", StringArgumentType.word())
                                        .executes(ctx -> schemRename(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "oldName"),
                                                StringArgumentType.getString(ctx, "newName"), null))
                                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                                .suggests(gameModes)
                                                .executes(ctx -> schemRename(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "oldName"),
                                                        StringArgumentType.getString(ctx, "newName"),
                                                        StringArgumentType.getString(ctx, "gameMode")))))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildBlueprintBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> gameModes
    ) {
        return Commands.literal("blueprint")
                .then(Commands.literal("reload").executes(ctx -> blueprintReload(core, ctx.getSource().getSender())))
                .then(Commands.literal("manage")
                        .executes(ctx -> blueprintManage(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> blueprintManage(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("list")
                        .executes(ctx -> blueprintList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> blueprintList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("info")
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> blueprintInfo(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "gameMode"),
                                                StringArgumentType.getString(ctx, "id"))))));
    }

    private static int schemPos(AetherSkyCore core, CommandSender sender, boolean pos1) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        Location loc = p.getLocation();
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

    private static int schemOrigin(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        Location loc = p.getLocation();
        core.schematicCapture().setOrigin(p.getUniqueId(), loc);
        core.messages().send(p, "admin.schem-origin",
                Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
        return 1;
    }

    private static int schemWand(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        var wand = core.schematicCapture().createWandItem(p.locale());
        InventoryDrops.giveOrDropAtPlayer(p, List.of(wand));
        core.messages().send(p, "admin.schem-wand-given");
        return 1;
    }

    private static int schemShow(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        boolean active = core.schematicCapture().toggleSelectionDisplay(p);
        core.messages().send(p, active ? "admin.schem-show-on" : "admin.schem-show-off");
        return 1;
    }

    private static int schemClearCache(AetherSkyCore core, CommandSender sender) {
        core.worldEdit().invalidateCache();
        core.messages().send(sender, localeOf(sender), "admin.schem-cache-cleared");
        return 1;
    }

    private static int schemList(AetherSkyCore core, CommandSender sender, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        List<Path> files = core.blueprints().listSchematicFiles(gmId);
        core.messages().send(sender, loc, "admin.schem-list-header",
                Placeholder.unparsed("count", String.valueOf(files.size())));
        for (Path p : files) {
            long kb = 0L;
            try {
                kb = Math.max(1L, Files.size(p) / 1024L);
            } catch (Exception ignored) {
            }
            core.messages().send(sender, loc, "admin.schem-list-entry",
                    Placeholder.unparsed("file", p.getFileName().toString()),
                    Placeholder.unparsed("size", kb + "KB"));
        }
        return 1;
    }

    private static int schemSave(
            AetherSkyCore core,
            CommandSender sender,
            String name,
            boolean saveAir,
            @Nullable String gmId
    ) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = (gmId != null && !gmId.isBlank())
                ? core.addons().getGameMode(gmId).orElse(null)
                : null;
        if (gmId != null && !gmId.isBlank() && gm == null) {
            core.messages().send(p, "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gmId));
            return 1;
        }
        core.schematicCapture().capture(p.getUniqueId(), name, saveAir, gm).whenComplete((path, err) -> {
            if (err != null) {
                if (String.valueOf(err.getMessage()).contains("NEED_BOTH_POSITIONS")) {
                    core.messages().send(p, "admin.schem-need-both");
                } else {
                    core.messages().send(p, "admin.action-failed",
                            Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                core.messages().send(p, "admin.schem-saved",
                        Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    private static int schemPaste(
            AetherSkyCore core,
            CommandSender sender,
            String name,
            int rotation,
            boolean ignoreAir,
            boolean copyEntities,
            boolean copyBiomes
    ) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        Optional<Path> file = core.blueprints().resolveSchematicFile(null, name);
        if (file.isEmpty()) {
            core.messages().send(p, "admin.schem-not-found", Placeholder.unparsed("file", name));
            return 1;
        }
        SchematicPasteOptions opts = new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotation, null, java.util.Map.of());
        core.schematicCapture().pasteAt(p.getUniqueId(), p.getLocation(), file.get(), opts).whenComplete((res, err) -> {
            if (err != null) {
                core.messages().send(p, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(p, "admin.schem-pasted",
                        Placeholder.unparsed("file", file.get().getFileName().toString()),
                        Placeholder.unparsed("blocks", String.valueOf(res.blocksPlaced())),
                        Placeholder.unparsed("ms", String.valueOf(res.elapsedMillis())));
            }
        });
        return 1;
    }

    private static int schemDelete(AetherSkyCore core, CommandSender sender, String name, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        if (core.blueprints().deleteSchematicFile(gmId, name)) {
            core.messages().send(sender, loc, "admin.schem-deleted", Placeholder.unparsed("file", name));
        } else {
            core.messages().send(sender, loc, "admin.schem-not-found", Placeholder.unparsed("file", name));
        }
        return 1;
    }

    private static int schemRename(
            AetherSkyCore core,
            CommandSender sender,
            String oldName,
            String newName,
            @Nullable String gmId
    ) {
        Locale loc = localeOf(sender);
        if (core.blueprints().renameSchematicFile(gmId, oldName, newName)) {
            core.messages().send(sender, loc, "admin.schem-renamed",
                    Placeholder.unparsed("old", oldName),
                    Placeholder.unparsed("file", newName));
        } else {
            core.messages().send(sender, loc, "admin.schem-rename-failed");
        }
        return 1;
    }

    private static int blueprintReload(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        core.addons().reloadAllAsync()
                .thenCompose(v -> core.blueprints().reloadBundles())
                .whenComplete((count, err) -> {
                    if (err != null) {
                        core.messages().send(sender, loc, "admin.reload-failed",
                                Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                    } else {
                        core.messages().send(sender, loc, "admin.blueprint-reloaded",
                                Placeholder.unparsed("count", String.valueOf(count)));
                    }
                });
        return 1;
    }

    private static int blueprintManage(AetherSkyCore core, CommandSender sender, @Nullable String gmId) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = null;
        if (gmId != null && !gmId.isBlank()) {
            gm = core.addons().getGameMode(gmId).orElse(null);
            if (gm == null) {
                core.messages().send(p, "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gmId));
                return 1;
            }
        } else {
            for (GameModeAddon candidate : core.addons().gameModes()) {
                if (candidate.supportsBlueprints()) {
                    gm = candidate;
                    break;
                }
            }
            if (gm == null) {
                core.messages().send(p, "admin.no-gamemodes");
                return 1;
            }
        }
        if (!gm.supportsBlueprints() || !gm.openBlueprintManager(p)) {
            core.messages().send(p, "admin.blueprint-manage-unsupported",
                    Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    private static int blueprintList(AetherSkyCore core, CommandSender sender, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        Collection<GameModeAddon> gms = gmId != null && !gmId.isBlank()
                ? core.addons().getGameMode(gmId).map(List::of).orElse(List.of())
                : core.addons().gameModes();
        if (gms.isEmpty()) {
            core.messages().send(sender, loc, gmId != null ? "admin.unknown-gamemode" : "admin.no-gamemodes",
                    Placeholder.unparsed("gamemode", String.valueOf(gmId)));
            return 1;
        }
        for (GameModeAddon gm : gms) {
            Collection<BlueprintBundle> bundles = core.blueprints().listBundles(gm.gameModeId());
            core.messages().send(sender, loc, "admin.blueprint-list-header",
                    Placeholder.unparsed("gamemode", gm.gameModeId()),
                    Placeholder.unparsed("count", String.valueOf(bundles.size())));
            for (BlueprintBundle b : bundles) {
                String ov = b.schematicFor(org.bukkit.World.Environment.NORMAL);
                core.messages().send(sender, loc, "admin.blueprint-list-entry",
                        Placeholder.unparsed("id", b.id()),
                        Placeholder.unparsed("name", b.displayName()),
                        Placeholder.unparsed("cost", core.economy().format(b.cost())),
                        Placeholder.unparsed("overworld", ov != null ? ov : "-"));
            }
        }
        return 1;
    }

    private static int blueprintInfo(AetherSkyCore core, CommandSender sender, String gmId, String id) {
        Locale loc = localeOf(sender);
        Optional<BlueprintBundle> opt = core.blueprints().getBundle(gmId, id);
        if (opt.isEmpty()) {
            core.messages().send(sender, loc, "admin.blueprint-not-found", Placeholder.unparsed("id", id));
            return 1;
        }
        BlueprintBundle b = opt.get();
        String ov = b.schematicFor(org.bukkit.World.Environment.NORMAL);
        String ne = b.schematicFor(org.bukkit.World.Environment.NETHER);
        String en = b.schematicFor(org.bukkit.World.Environment.THE_END);
        core.messages().send(sender, loc, "admin.blueprint-info",
                Placeholder.unparsed("id", b.id()),
                Placeholder.unparsed("name", b.displayName()),
                Placeholder.unparsed("cost", core.economy().format(b.cost())),
                Placeholder.unparsed("max_uses", String.valueOf(b.maxUses())),
                Placeholder.unparsed("overworld", ov != null ? ov : "-"),
                Placeholder.unparsed("nether", ne != null ? ne : "-"),
                Placeholder.unparsed("end", en != null ? en : "-"),
                Placeholder.unparsed("biome", b.defaultBiome() != null ? b.defaultBiome() : "-"),
                Placeholder.unparsed("preview", String.valueOf(b.previewEnabled())));
        return 1;
    }
}
