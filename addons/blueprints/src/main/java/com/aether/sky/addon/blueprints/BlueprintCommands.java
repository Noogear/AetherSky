package com.aether.sky.addon.blueprints;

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
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.world.SchematicPasteOptions;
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
 * Registers {@code /asky schem ...}, {@code /asky blueprint ...}, and player {@code /is island preview ...} subcommands.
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
        IslandCommandRegistry registry = api.commandRegistry();
        var commands = registry.commands();
        if (commands != null) {
            commands.registerSuggester(ownerAddonId, "as_blueprints:schem_files", SuggestionSource.direct((ctx, builder) -> {
                for (Path file : blueprints.listSchematicFiles(null)) {
                    Suggest.prefix(builder, file.getFileName().toString());
                }
            }));
            commands.registerSuggester(ownerAddonId, "as_blueprints:rotations",
                    SuggestionSource.staticStrings("0", "90", "180", "270"));
            commands.registerSuggester(ownerAddonId, "as_blueprints:bundles", SuggestionSource.direct((ctx, builder) -> {
                GameModeAddon gameMode = ctx.requireContext(GameModeAddon.class);
                var bundles = blueprints.listBundles(gameMode.gameModeId());
                if (bundles.isEmpty()) {
                    gameMode.blueprintBundles().keySet().forEach(id -> Suggest.prefix(builder, id));
                } else {
                    for (BlueprintBundle bundle : bundles) {
                        Suggest.prefix(builder, bundle.id());
                    }
                }
            }));
        }
        registry.attachAdmin(ownerAddonId, new AdminSchemCommands(api, messages, blueprints, capture, configSupplier));
        registry.attachAdmin(ownerAddonId, new AdminBlueprintCommands(api, messages, blueprints));
        registry.attachGameMode(GameModeAddon::supportsBlueprints, ownerAddonId,
                new PlayerBlueprintCommands(api, messages, blueprints));
    }

    private record AdminSchemCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SchematicCaptureService capture,
            Supplier<BlueprintsConfig> cfgSupplier
    ) {
        @Sub(value = "schem wand", usage = "schem <wand|pos1|pos2|origin|show|save|paste|list|delete|rename|clearcache>", category = "blueprints", desc = "as_blueprints:blueprint.admin-schem-desc")
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemWandCommand(CommandSender sender) {
            return schemWand(messages, capture, sender);
        }

        @Sub(value = "schem pos1", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemPos1Command(CommandSender sender) {
            return schemPos(messages, capture, sender, true);
        }

        @Sub(value = "schem pos2", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemPos2Command(CommandSender sender) {
            return schemPos(messages, capture, sender, false);
        }

        @Sub(value = "schem origin", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemOriginCommand(CommandSender sender) {
            return schemOrigin(messages, capture, sender);
        }

        @Sub(value = "schem show", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemShowCommand(CommandSender sender) {
            return schemShow(messages, capture, sender);
        }

        @Sub(value = "schem clearcache", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemClearcacheCommand(CommandSender sender) {
            api.worldEdit().invalidateCache();
            messages.send(sender, localeOf(sender), "admin.schem-cache-cleared");
            return 1;
        }

        @Sub(value = "schem list [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemListCommand(CommandSender sender, @Arg(suggest = "sky:gamemodes") @Nullable String gameMode) {
            return schemList(messages, blueprints, sender, gameMode);
        }

        @Sub(value = "schem save <name> [saveAir] [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemSaveCommand(
                CommandSender sender,
                String name,
                @Arg(def = "false") boolean saveAir,
                @Arg(suggest = "sky:gamemodes") @Nullable String gameMode
        ) {
            return schemSave(api, messages, capture, sender, name, saveAir, gameMode);
        }

        @Sub(value = "schem paste <name> [rotation] [ignoreAir] [copyEntities] [copyBiomes]", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemPasteCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:schem_files") String name,
                @Arg(min = 0, max = 270, suggest = "as_blueprints:rotations") @Nullable Integer rotation,
                @Nullable Boolean ignoreAir,
                @Nullable Boolean copyEntities,
                @Nullable Boolean copyBiomes
        ) {
            var defaults = cfgSupplier.get();
            return schemPaste(messages, blueprints, capture, sender, name,
                    rotation != null ? rotation : defaults.defaultRotationDegrees(),
                    ignoreAir != null ? ignoreAir : defaults.defaultIgnoreAir(),
                    copyEntities != null ? copyEntities : defaults.defaultCopyEntities(),
                    copyBiomes != null ? copyBiomes : defaults.defaultCopyBiomes());
        }

        @Sub(value = "schem delete <name> [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemDeleteCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:schem_files") String name,
                @Arg(suggest = "sky:gamemodes") @Nullable String gameMode
        ) {
            return schemDelete(messages, blueprints, sender, name, gameMode);
        }

        @Sub(value = "schem rename <oldName> <newName> [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_SCHEM)
        private int schemRenameCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:schem_files") String oldName,
                String newName,
                @Arg(suggest = "sky:gamemodes") @Nullable String gameMode
        ) {
            return schemRename(messages, blueprints, sender, oldName, newName, gameMode);
        }
    }

    private record AdminBlueprintCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints
    ) {
        @Sub(value = "blueprint reload", usage = "blueprint <list|info|manage|reload>", category = "blueprints", desc = "as_blueprints:blueprint.admin-blueprint-desc")
        @Perm(SkyPermissions.ADMIN_BLUEPRINT)
        private int blueprintReloadCommand(CommandSender sender) {
            return blueprintReload(api, messages, blueprints, sender);
        }

        @Sub(value = "blueprint manage [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_BLUEPRINT)
        private int blueprintManageCommand(
                CommandSender sender,
                @Arg(suggest = "sky:gamemodes") @Nullable String gameMode
        ) {
            return blueprintManage(api, messages, sender, gameMode);
        }

        @Sub(value = "blueprint list [gameMode]", hidden = true)
        @Perm(SkyPermissions.ADMIN_BLUEPRINT)
        private int blueprintListCommand(
                CommandSender sender,
                @Arg(suggest = "sky:gamemodes") @Nullable String gameMode
        ) {
            return blueprintList(api, messages, blueprints, sender, gameMode);
        }

        @Sub(value = "blueprint info <gameMode> <id>", hidden = true)
        @Perm(SkyPermissions.ADMIN_BLUEPRINT)
        private int blueprintInfoCommand(
                CommandSender sender,
                @Arg(suggest = "sky:gamemodes") String gameMode,
                String id
        ) {
            return blueprintInfo(api, messages, blueprints, sender, gameMode, id);
        }
    }

    private record PlayerBlueprintCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints
    ) {
        @Sub(value = "island preview stop", usage = "island preview <blueprint|stop>", category = "blueprints", desc = "as_blueprints:blueprint.preview-cmd-desc")
        @Perm(value = SkyPermissions.PLAYER_PREVIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int previewStopCommand(Player actor) {
                                if (blueprints.stopPreview(actor)) {
                messages.send(actor, "blueprint.preview-stopped");
            }
            return 1;
        }

        @Sub(value = "island preview <blueprint>", hidden = true)
        @Perm(value = SkyPermissions.PLAYER_PREVIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int previewCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_blueprints:bundles") String blueprint
        ) {
            return startPreview(api, messages, blueprints, gm, actor, blueprint);
        }

        @Sub(value = "island blueprint", category = "blueprints", desc = "as_blueprints:blueprint.admin-blueprint-desc")
        @Perm(SkyPermissions.ADMIN_BLUEPRINT)
        private int blueprintCommand(Player actor, GameModeAddon gm) {
                                        if (!gm.openBlueprintManager(actor)) {
                messages.send(actor, "admin.blueprint-manage-unsupported", Placeholder.unparsed("gamemode", gm.gameModeId()));
                return 0;
            }
            return 1;
        }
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
                        Placeholder.unparsed("cost", api.economy().isAvailable() ? api.economy().formatScaled(com.aether.sky.api.economy.MoneyMath.toScaled(b.cost())) : String.valueOf(b.cost())),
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
                Placeholder.unparsed("cost", api.economy().isAvailable() ? api.economy().formatScaled(com.aether.sky.api.economy.MoneyMath.toScaled(b.cost())) : String.valueOf(b.cost())),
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
