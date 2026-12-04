package com.aether.sky.addon.blueprints;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.command.SkyCommandSuggestions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Registers {@code /asky schem ...}, {@code /asky blueprint ...}, and player {@code /is preview ...} subcommands.
 */
final class BlueprintCommands {

    private BlueprintCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SchematicCaptureService capture,
            Supplier<BlueprintsConfig> configSupplier
    ) {
        IslandCommandRegistry cmdReg = api.commandRegistry();

        SuggestionProvider<CommandSourceStack> gameModes = (c, b) -> SkyCommandSuggestions.suggestMatching(
                api.addons().gameModes().stream().map(GameModeAddon::gameModeId).toList(), b);

        SuggestionProvider<CommandSourceStack> schemFiles = (c, b) -> SkyCommandSuggestions.suggestMatching(
                blueprints.listSchematicFiles(null).stream().map(p -> p.getFileName().toString()).toList(), b);

        SuggestionProvider<CommandSourceStack> rotations = (c, b) ->
                SkyCommandSuggestions.suggestMatching(List.of("0", "90", "180", "270"), b);

        cmdReg.attachAdminSubcommand(
                new IslandCommandRegistry.SubcommandMeta(
                        "schem", "schem <wand|pos1|pos2|origin|show|save|paste|list|delete|rename|clearcache>",
                        "as_blueprints:blueprint.admin-schem-desc", "aethersky.admin.schem", "blueprints", ownerAddonId
                ),
                () -> buildSchemBranch(api, messages, blueprints, capture, configSupplier, gameModes, schemFiles, rotations)
        );

        cmdReg.attachAdminSubcommand(
                new IslandCommandRegistry.SubcommandMeta(
                        "blueprint", "blueprint <list|info|manage|reload>",
                        "as_blueprints:blueprint.admin-blueprint-desc", "aethersky.admin.blueprint", "blueprints", ownerAddonId
                ),
                () -> buildBlueprintBranch(api, messages, blueprints, gameModes)
        );

        cmdReg.attachGameModeSubcommand(
                GameModeAddon::supportsBlueprints,
                new IslandCommandRegistry.SubcommandMeta(
                        "preview", "preview <blueprint|stop>",
                        "as_blueprints:blueprint.preview-cmd-desc", null, "blueprints", ownerAddonId
                ),
                gm -> buildPreviewBranch(api, messages, blueprints, gm)
        );

        cmdReg.attachGameModeSubcommand(
                GameModeAddon::supportsBlueprints,
                new IslandCommandRegistry.SubcommandMeta(
                        "blueprint", "blueprint",
                        "as_blueprints:blueprint.admin-blueprint-desc", "aethersky.admin.blueprint", "blueprints", ownerAddonId
                ),
                gm -> Commands.literal("blueprint")
                        .requires(s -> s.getSender() instanceof Player && s.getSender().hasPermission("aethersky.admin.blueprint"))
                        .executes(c -> {
                            Player p = (Player) c.getSource().getSender();
                            if (!gm.openBlueprintManager(p)) {
                                messages.send(p, "admin.blueprint-manage-unsupported", Placeholder.unparsed("gamemode", gm.gameModeId()));
                                return 0;
                            }
                            return 1;
                        })
        );
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPreviewBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            GameModeAddon gm
    ) {
        SuggestionProvider<CommandSourceStack> bundles = (c, b) -> {
            List<String> keys = blueprints.listBundles(gm.gameModeId()).stream().map(BlueprintBundle::id).toList();
            return SkyCommandSuggestions.suggestMatching(
                    keys.isEmpty() ? gm.blueprintBundles().keySet() : keys, b);
        };
        return Commands.literal("preview")
                .requires(s -> s.getSender() instanceof Player)
                .then(Commands.literal("stop").executes(c -> {
                    Player p = (Player) c.getSource().getSender();
                    if (blueprints.stopPreview(p)) {
                        messages.send(p, "blueprint.preview-stopped");
                    }
                    return 1;
                }))
                .then(Commands.argument("blueprint", StringArgumentType.word())
                        .suggests(bundles)
                        .executes(c -> startPreview(api, messages, blueprints, gm,
                                (Player) c.getSource().getSender(),
                                StringArgumentType.getString(c, "blueprint"))));
    }

    private static int startPreview(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            GameModeAddon gm,
            Player p,
            String bundleId
    ) {
        Optional<BlueprintBundle> bundle = blueprints.getBundle(gm.gameModeId(), bundleId)
                .or(() -> gm.blueprintBundle(bundleId));
        if (bundle.isEmpty()) {
            messages.send(p, "blueprint.not-found", Placeholder.unparsed("id", bundleId));
            return 1;
        }
        BlueprintBundle resolved = bundle.get();
        blueprints.startPreviewDetailed(p, gm, resolved).thenAccept(res -> {
            if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
                return;
            }
            if (api.plugin() != null && p.getScheduler() != null) {
                p.getScheduler().run(api.plugin(), t -> notifyPreviewFailure(p, messages, gm, resolved, res), null);
            } else {
                notifyPreviewFailure(p, messages, gm, resolved, res);
            }
        });
        return 1;
    }

    private static void notifyPreviewFailure(
            Player p,
            MessageBundle messages,
            GameModeAddon gm,
            BlueprintBundle resolved,
            PreviewResult res
    ) {
        if (!p.isOnline()) {
            return;
        }
        switch (res) {
            case NO_PERMISSION -> messages.send(p, "blueprint.preview-no-permission",
                    Placeholder.unparsed("permission", resolved.effectivePermission(gm.gameModeId())));
            case SCHEMATIC_MISSING -> messages.send(p, "blueprint.preview-missing-schematic");
            case EMPTY_SCHEMATIC -> messages.send(p, "blueprint.preview-empty");
            case ERROR -> messages.send(p, "blueprint.preview-error");
            case DISABLED -> messages.send(p, "blueprint.preview-unavailable");
            default -> {
            }
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildSchemBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SchematicCaptureService capture,
            Supplier<BlueprintsConfig> cfgSupplier,
            SuggestionProvider<CommandSourceStack> gameModes,
            SuggestionProvider<CommandSourceStack> schemFiles,
            SuggestionProvider<CommandSourceStack> rotations
    ) {
        return Commands.literal("schem")
                .requires(s -> s.getSender().hasPermission("aethersky.admin.schem"))
                .then(Commands.literal("wand").executes(ctx -> schemWand(messages, capture, ctx.getSource().getSender())))
                .then(Commands.literal("pos1").executes(ctx -> schemPos(messages, capture, ctx.getSource().getSender(), true)))
                .then(Commands.literal("pos2").executes(ctx -> schemPos(messages, capture, ctx.getSource().getSender(), false)))
                .then(Commands.literal("origin").executes(ctx -> schemOrigin(messages, capture, ctx.getSource().getSender())))
                .then(Commands.literal("show").executes(ctx -> schemShow(messages, capture, ctx.getSource().getSender())))
                .then(Commands.literal("clearcache").executes(ctx -> {
                    api.worldEdit().invalidateCache();
                    messages.send(ctx.getSource().getSender(), localeOf(ctx.getSource().getSender()), "admin.schem-cache-cleared");
                    return 1;
                }))
                .then(Commands.literal("list")
                        .executes(ctx -> schemList(messages, blueprints, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> schemList(messages, blueprints, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("save")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> schemSave(api, messages, capture, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"), false, null))
                                .then(Commands.argument("saveAir", BoolArgumentType.bool())
                                        .executes(ctx -> schemSave(api, messages, capture, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name"),
                                                BoolArgumentType.getBool(ctx, "saveAir"), null))
                                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                                .suggests(gameModes)
                                                .executes(ctx -> schemSave(api, messages, capture, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        BoolArgumentType.getBool(ctx, "saveAir"),
                                                        StringArgumentType.getString(ctx, "gameMode")))))))
                .then(Commands.literal("paste")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests(schemFiles)
                                .executes(ctx -> {
                                    var bp = cfgSupplier.get();
                                    return schemPaste(messages, blueprints, capture, ctx.getSource().getSender(),
                                            StringArgumentType.getString(ctx, "name"),
                                            bp.defaultRotationDegrees(), bp.defaultIgnoreAir(),
                                            bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                })
                                .then(Commands.argument("rotation", IntegerArgumentType.integer(0, 270))
                                        .suggests(rotations)
                                        .executes(ctx -> {
                                            var bp = cfgSupplier.get();
                                            return schemPaste(messages, blueprints, capture, ctx.getSource().getSender(),
                                                    StringArgumentType.getString(ctx, "name"),
                                                    IntegerArgumentType.getInteger(ctx, "rotation"),
                                                    bp.defaultIgnoreAir(), bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                        })
                                        .then(Commands.argument("ignoreAir", BoolArgumentType.bool())
                                                .executes(ctx -> {
                                                    var bp = cfgSupplier.get();
                                                    return schemPaste(messages, blueprints, capture, ctx.getSource().getSender(),
                                                            StringArgumentType.getString(ctx, "name"),
                                                            IntegerArgumentType.getInteger(ctx, "rotation"),
                                                            BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                            bp.defaultCopyEntities(), bp.defaultCopyBiomes());
                                                })
                                                .then(Commands.argument("copyEntities", BoolArgumentType.bool())
                                                        .executes(ctx -> {
                                                            var bp = cfgSupplier.get();
                                                            return schemPaste(messages, blueprints, capture, ctx.getSource().getSender(),
                                                                    StringArgumentType.getString(ctx, "name"),
                                                                    IntegerArgumentType.getInteger(ctx, "rotation"),
                                                                    BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                                    BoolArgumentType.getBool(ctx, "copyEntities"),
                                                                    bp.defaultCopyBiomes());
                                                        })
                                                        .then(Commands.argument("copyBiomes", BoolArgumentType.bool())
                                                                .executes(ctx -> schemPaste(messages, blueprints, capture, ctx.getSource().getSender(),
                                                                        StringArgumentType.getString(ctx, "name"),
                                                                        IntegerArgumentType.getInteger(ctx, "rotation"),
                                                                        BoolArgumentType.getBool(ctx, "ignoreAir"),
                                                                        BoolArgumentType.getBool(ctx, "copyEntities"),
                                                                        BoolArgumentType.getBool(ctx, "copyBiomes")))))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests(schemFiles)
                                .executes(ctx -> schemDelete(messages, blueprints, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("gameMode", StringArgumentType.word())
                                        .suggests(gameModes)
                                        .executes(ctx -> schemDelete(messages, blueprints, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "gameMode"))))))
                .then(Commands.literal("rename")
                        .then(Commands.argument("oldName", StringArgumentType.word())
                                .suggests(schemFiles)
                                .then(Commands.argument("newName", StringArgumentType.word())
                                        .executes(ctx -> schemRename(messages, blueprints, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "oldName"),
                                                StringArgumentType.getString(ctx, "newName"), null))
                                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                                .suggests(gameModes)
                                                .executes(ctx -> schemRename(messages, blueprints, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "oldName"),
                                                        StringArgumentType.getString(ctx, "newName"),
                                                        StringArgumentType.getString(ctx, "gameMode")))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildBlueprintBranch(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SuggestionProvider<CommandSourceStack> gameModes
    ) {
        return Commands.literal("blueprint")
                .requires(s -> s.getSender().hasPermission("aethersky.admin.blueprint"))
                .then(Commands.literal("reload").executes(ctx -> blueprintReload(api, messages, blueprints, ctx.getSource().getSender())))
                .then(Commands.literal("manage")
                        .executes(ctx -> blueprintManage(api, messages, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> blueprintManage(api, messages, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("list")
                        .executes(ctx -> blueprintList(api, messages, blueprints, ctx.getSource().getSender(), null))
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .executes(ctx -> blueprintList(api, messages, blueprints, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "gameMode")))))
                .then(Commands.literal("info")
                        .then(Commands.argument("gameMode", StringArgumentType.word())
                                .suggests(gameModes)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> blueprintInfo(api, messages, blueprints, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "gameMode"),
                                                StringArgumentType.getString(ctx, "id"))))));
    }

    private static int schemPos(MessageBundle messages, SchematicCaptureService capture, CommandSender sender, boolean pos1) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        Location loc = p.getLocation();
        if (pos1) {
            capture.setPos1(p.getUniqueId(), loc);
        } else {
            capture.setPos2(p.getUniqueId(), loc);
        }
        messages.send(p, pos1 ? "admin.schem-pos1" : "admin.schem-pos2",
                Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
        return 1;
    }

    private static int schemOrigin(MessageBundle messages, SchematicCaptureService capture, CommandSender sender) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        Location loc = p.getLocation();
        capture.setOrigin(p.getUniqueId(), loc);
        messages.send(p, "admin.schem-origin",
                Placeholder.unparsed("x", String.valueOf(loc.getBlockX())),
                Placeholder.unparsed("y", String.valueOf(loc.getBlockY())),
                Placeholder.unparsed("z", String.valueOf(loc.getBlockZ())));
        return 1;
    }

    private static int schemWand(MessageBundle messages, SchematicCaptureService capture, CommandSender sender) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        var wand = capture.createWandItem(p.locale());
        p.getInventory().addItem(wand).values().forEach(rem -> p.getWorld().dropItemNaturally(p.getLocation(), rem));
        messages.send(p, "admin.schem-wand-given");
        return 1;
    }

    private static int schemShow(MessageBundle messages, SchematicCaptureService capture, CommandSender sender) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        boolean active = capture.toggleSelectionDisplay(p);
        messages.send(p, active ? "admin.schem-show-on" : "admin.schem-show-off");
        return 1;
    }

    private static int schemList(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        List<Path> files = blueprints.listSchematicFiles(gmId);
        messages.send(sender, loc, "admin.schem-list-header", Placeholder.unparsed("count", String.valueOf(files.size())));
        for (Path p : files) {
            long kb = 0L;
            try {
                kb = Math.max(1L, Files.size(p) / 1024L);
            } catch (Exception ignored) {
            }
            messages.send(sender, loc, "admin.schem-list-entry",
                    Placeholder.unparsed("file", p.getFileName().toString()),
                    Placeholder.unparsed("size", kb + "KB"));
        }
        return 1;
    }

    private static int schemSave(
            AetherSkyProvider api,
            MessageBundle messages,
            SchematicCaptureService capture,
            CommandSender sender,
            String name,
            boolean saveAir,
            @Nullable String gmId
    ) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = (gmId != null && !gmId.isBlank())
                ? api.addons().getGameMode(gmId).orElse(null)
                : null;
        if (gmId != null && !gmId.isBlank() && gm == null) {
            messages.send(p, "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gmId));
            return 1;
        }
        capture.capture(p.getUniqueId(), name, saveAir, gm).whenComplete((path, err) -> {
            if (err != null) {
                if (String.valueOf(err.getMessage()).contains("NEED_BOTH_POSITIONS")) {
                    messages.send(p, "admin.schem-need-both");
                } else {
                    messages.send(p, "admin.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                messages.send(p, "admin.schem-saved", Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    private static int schemPaste(
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SchematicCaptureService capture,
            CommandSender sender,
            String name,
            int rotation,
            boolean ignoreAir,
            boolean copyEntities,
            boolean copyBiomes
    ) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        Optional<Path> file = blueprints.resolveSchematicFile(null, name);
        if (file.isEmpty()) {
            messages.send(p, "admin.schem-not-found", Placeholder.unparsed("file", name));
            return 1;
        }
        SchematicPasteOptions opts = new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotation, null, Map.of());
        capture.pasteAt(p.getUniqueId(), p.getLocation(), file.get(), opts).whenComplete((res, err) -> {
            if (err != null) {
                messages.send(p, "admin.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                messages.send(p, "admin.schem-pasted",
                        Placeholder.unparsed("file", file.get().getFileName().toString()),
                        Placeholder.unparsed("blocks", String.valueOf(res.blocksPlaced())),
                        Placeholder.unparsed("ms", String.valueOf(res.elapsedMillis())));
            }
        });
        return 1;
    }

    private static int schemDelete(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String name, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        if (blueprints.deleteSchematicFile(gmId, name)) {
            messages.send(sender, loc, "admin.schem-deleted", Placeholder.unparsed("file", name));
        } else {
            messages.send(sender, loc, "admin.schem-not-found", Placeholder.unparsed("file", name));
        }
        return 1;
    }

    private static int schemRename(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String oldName, String newName, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        if (blueprints.renameSchematicFile(gmId, oldName, newName)) {
            messages.send(sender, loc, "admin.schem-renamed",
                    Placeholder.unparsed("old", oldName), Placeholder.unparsed("file", newName));
        } else {
            messages.send(sender, loc, "admin.schem-rename-failed");
        }
        return 1;
    }

    private static int blueprintReload(AetherSkyProvider api, MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender) {
        Locale loc = localeOf(sender);
        api.addons().reloadAllAsync()
                .thenCompose(v -> blueprints.reloadBundles())
                .whenComplete((count, err) -> {
                    if (err != null) {
                        messages.send(sender, loc, "admin.reload-failed",
                                Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                    } else {
                        messages.send(sender, loc, "admin.blueprint-reloaded",
                                Placeholder.unparsed("count", String.valueOf(count)));
                    }
                });
        return 1;
    }

    private static int blueprintManage(AetherSkyProvider api, MessageBundle messages, CommandSender sender, @Nullable String gmId) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = null;
        if (gmId != null && !gmId.isBlank()) {
            gm = api.addons().getGameMode(gmId).orElse(null);
            if (gm == null) {
                messages.send(p, "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gmId));
                return 1;
            }
        } else {
            for (GameModeAddon candidate : api.addons().gameModes()) {
                if (candidate.supportsBlueprints()) {
                    gm = candidate;
                    break;
                }
            }
            if (gm == null) {
                messages.send(p, "admin.no-gamemodes");
                return 1;
            }
        }
        if (!gm.supportsBlueprints() || !gm.openBlueprintManager(p)) {
            messages.send(p, "admin.blueprint-manage-unsupported", Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    private static int blueprintList(AetherSkyProvider api, MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, @Nullable String gmId) {
        Locale loc = localeOf(sender);
        Collection<GameModeAddon> gms = gmId != null && !gmId.isBlank()
                ? api.addons().getGameMode(gmId).map(List::of).orElse(List.of())
                : api.addons().gameModes();
        if (gms.isEmpty()) {
            messages.send(sender, loc, gmId != null ? "admin.unknown-gamemode" : "admin.no-gamemodes",
                    Placeholder.unparsed("gamemode", String.valueOf(gmId)));
            return 1;
        }
        for (GameModeAddon gm : gms) {
            Collection<BlueprintBundle> bundles = blueprints.listBundles(gm.gameModeId());
            messages.send(sender, loc, "admin.blueprint-list-header",
                    Placeholder.unparsed("gamemode", gm.gameModeId()),
                    Placeholder.unparsed("count", String.valueOf(bundles.size())));
            for (BlueprintBundle b : bundles) {
                String ov = b.schematicFor(World.Environment.NORMAL);
                messages.send(sender, loc, "admin.blueprint-list-entry",
                        Placeholder.unparsed("id", b.id()),
                        Placeholder.unparsed("name", b.displayName()),
                        Placeholder.unparsed("cost", api.economy().isAvailable() ? api.economy().format(b.cost()) : String.valueOf(b.cost())),
                        Placeholder.unparsed("overworld", ov != null ? ov : "-"));
            }
        }
        return 1;
    }

    private static int blueprintInfo(AetherSkyProvider api, MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String gmId, String id) {
        Locale loc = localeOf(sender);
        Optional<BlueprintBundle> opt = blueprints.getBundle(gmId, id);
        if (opt.isEmpty()) {
            messages.send(sender, loc, "admin.blueprint-not-found", Placeholder.unparsed("id", id));
            return 1;
        }
        BlueprintBundle b = opt.get();
        String ov = b.schematicFor(World.Environment.NORMAL);
        String ne = b.schematicFor(World.Environment.NETHER);
        String en = b.schematicFor(World.Environment.THE_END);
        messages.send(sender, loc, "admin.blueprint-info",
                Placeholder.unparsed("id", b.id()),
                Placeholder.unparsed("name", b.displayName()),
                Placeholder.unparsed("cost", api.economy().isAvailable() ? api.economy().format(b.cost()) : String.valueOf(b.cost())),
                Placeholder.unparsed("max_uses", String.valueOf(b.maxUses())),
                Placeholder.unparsed("overworld", ov != null ? ov : "-"),
                Placeholder.unparsed("nether", ne != null ? ne : "-"),
                Placeholder.unparsed("end", en != null ? en : "-"),
                Placeholder.unparsed("biome", b.defaultBiome() != null ? b.defaultBiome() : "-"),
                Placeholder.unparsed("preview", String.valueOf(b.previewEnabled())));
        return 1;
    }

    private static @Nullable Player requirePlayer(MessageBundle messages, CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        messages.send(sender, localeOf(sender), "admin.player-only");
        return null;
    }

    private static Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : Locale.US;
    }
}
