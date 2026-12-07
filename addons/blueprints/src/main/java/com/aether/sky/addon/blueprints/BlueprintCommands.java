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
                for (Path file : blueprints.listSchematicFiles()) {
                    Suggest.prefix(builder, file.getFileName().toString());
                }
            }));
            commands.registerSuggester(ownerAddonId, "as_blueprints:rotations",
                    SuggestionSource.staticStrings("0", "90", "180", "270"));
            commands.registerSuggester(ownerAddonId, "as_blueprints:bundles", SuggestionSource.direct((ctx, builder) -> {
                var bundles = blueprints.listBundles();
                if (bundles.isEmpty()) {
                    api.addons().activeGameMode().ifPresent(gm ->
                            gm.blueprintBundles().keySet().forEach(id -> Suggest.prefix(builder, id)));
                } else {
                    for (BlueprintBundle bundle : bundles) {
                        Suggest.prefix(builder, bundle.id());
                    }
                }
            }));
        }
        registry.attachAdmin(ownerAddonId, new AdminSchemCommands(api, messages, blueprints, capture, configSupplier));
        registry.attachAdmin(ownerAddonId, new AdminBlueprintCommands(api, messages, blueprints));
        registry.attachPlayer(GameModeAddon::supportsBlueprints, ownerAddonId,
                new PlayerBlueprintCommands(api, messages, blueprints));
    }

    private record AdminSchemCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints,
            SchematicCaptureService capture,
            Supplier<BlueprintsConfig> cfgSupplier
    ) {
        @Sub(value = "blueprints schem wand", usage = "blueprints schem <wand|pos1|pos2|origin|show|save|paste|list|delete|rename|clearcache>", category = "blueprints", desc = "as_blueprints:blueprint.admin-schem-desc")
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemWandCommand(CommandSender sender) {
            return schemWand(messages, capture, sender);
        }

        @Sub(value = "blueprints schem pos1", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemPos1Command(CommandSender sender) {
            return schemPos(messages, capture, sender, true);
        }

        @Sub(value = "blueprints schem pos2", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemPos2Command(CommandSender sender) {
            return schemPos(messages, capture, sender, false);
        }

        @Sub(value = "blueprints schem origin", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemOriginCommand(CommandSender sender) {
            return schemOrigin(messages, capture, sender);
        }

        @Sub(value = "blueprints schem show", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemShowCommand(CommandSender sender) {
            return schemShow(messages, capture, sender);
        }

        @Sub(value = "blueprints schem clearcache", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemClearcacheCommand(CommandSender sender) {
            api.worldEdit().invalidateCache();
            messages.send(sender, localeOf(sender), "admin.schem-cache-cleared");
            return 1;
        }

        @Sub(value = "blueprints schem list", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemListCommand(CommandSender sender) {
            return schemList(messages, blueprints, sender);
        }

        @Sub(value = "blueprints schem save <name> [saveAir]", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemSaveCommand(
                CommandSender sender,
                String name,
                @Arg(def = "false") boolean saveAir
        ) {
            return schemSave(api, messages, capture, sender, name, saveAir);
        }

        @Sub(value = "blueprints schem paste <name> [rotation] [ignoreAir] [copyEntities] [copyBiomes]", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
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

        @Sub(value = "blueprints schem delete <name>", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemDeleteCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:schem_files") String name
        ) {
            return schemDelete(messages, blueprints, sender, name);
        }

        @Sub(value = "blueprints schem rename <oldName> <newName>", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_SCHEM)
        private int schemRenameCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:schem_files") String oldName,
                String newName
        ) {
            return schemRename(messages, blueprints, sender, oldName, newName);
        }
    }

    private record AdminBlueprintCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints
    ) {
        @Sub(value = "blueprints reload", usage = "blueprints <list|info|manage|reload|schem>", category = "blueprints", desc = "as_blueprints:blueprint.admin-blueprint-desc")
        @Perm(BlueprintsPermissions.ADMIN_MANAGE)
        private int blueprintReloadCommand(CommandSender sender) {
            return blueprintReload(api, messages, blueprints, sender);
        }

        @Sub(value = "blueprints manage", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_MANAGE)
        private int blueprintManageCommand(CommandSender sender) {
            return blueprintManage(api, messages, sender);
        }

        @Sub(value = "blueprints list", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_MANAGE)
        private int blueprintListCommand(CommandSender sender) {
            return blueprintList(api, messages, blueprints, sender);
        }

        @Sub(value = "blueprints info <id>", hidden = true)
        @Perm(BlueprintsPermissions.ADMIN_MANAGE)
        private int blueprintInfoCommand(
                CommandSender sender,
                @Arg(suggest = "as_blueprints:bundles") String id
        ) {
            return blueprintInfo(api, messages, blueprints, sender, id);
        }
    }

    private record PlayerBlueprintCommands(
            AetherSkyProvider api,
            MessageBundle messages,
            BlueprintServiceImpl blueprints
    ) {
        @Sub(value = "island preview stop", usage = "island preview <blueprint|stop>", category = "blueprints", desc = "as_blueprints:blueprint.preview-cmd-desc")
        @Perm(value = BlueprintsPermissions.PREVIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int previewStopCommand(Player actor) {
            if (blueprints.stopPreview(actor)) {
                messages.send(actor, "blueprint.preview-stopped");
            }
            return 1;
        }

        @Sub(value = "island preview <blueprint>", hidden = true)
        @Perm(value = BlueprintsPermissions.PREVIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        private int previewCommand(
                Player actor,
                GameModeAddon gm,
                @Arg(suggest = "as_blueprints:bundles") String blueprint
        ) {
            return startPreview(api, messages, blueprints, gm, actor, blueprint);
        }

        @Sub(value = "island blueprint", category = "blueprints", desc = "as_blueprints:blueprint.admin-blueprint-desc")
        @Perm(BlueprintsPermissions.ADMIN_MANAGE)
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
        Optional<BlueprintBundle> bundle = blueprints.getBundle(bundleId)
                .or(() -> gm.blueprintBundle(bundleId));
        if (bundle.isEmpty()) {
            messages.send(p, "blueprint.not-found", Placeholder.unparsed("id", bundleId));
            return 1;
        }
        BlueprintBundle resolved = bundle.get();
        blueprints.startPreviewDetailed(p, resolved).thenAccept(res -> {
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

    private static int schemList(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender) {
        Locale loc = localeOf(sender);
        List<Path> files = blueprints.listSchematicFiles();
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
            boolean saveAir
    ) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = api.addons().activeGameMode().orElse(null);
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
        Optional<Path> file = blueprints.resolveSchematicFile(name);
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

    private static int schemDelete(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String name) {
        Locale loc = localeOf(sender);
        if (blueprints.deleteSchematicFile(name)) {
            messages.send(sender, loc, "admin.schem-deleted", Placeholder.unparsed("file", name));
        } else {
            messages.send(sender, loc, "admin.schem-not-found", Placeholder.unparsed("file", name));
        }
        return 1;
    }

    private static int schemRename(MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String oldName, String newName) {
        Locale loc = localeOf(sender);
        if (blueprints.renameSchematicFile(oldName, newName)) {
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

    private static int blueprintManage(AetherSkyProvider api, MessageBundle messages, CommandSender sender) {
        Player p = requirePlayer(messages, sender);
        if (p == null) {
            return 1;
        }
        GameModeAddon gm = api.addons().activeGameMode().orElse(null);
        if (gm == null) {
            messages.send(p, "admin.no-gamemodes");
            return 1;
        }
        if (!gm.supportsBlueprints() || !gm.openBlueprintManager(p)) {
            messages.send(p, "admin.blueprint-manage-unsupported", Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    private static int blueprintList(AetherSkyProvider api, MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender) {
        Locale loc = localeOf(sender);
        GameModeAddon gm = api.addons().activeGameMode().orElse(null);
        if (gm == null) {
            messages.send(sender, loc, "admin.no-gamemodes");
            return 1;
        }
        Collection<BlueprintBundle> bundles = blueprints.listBundles();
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
        return 1;
    }

    private static int blueprintInfo(AetherSkyProvider api, MessageBundle messages, BlueprintServiceImpl blueprints, CommandSender sender, String id) {
        Locale loc = localeOf(sender);
        Optional<BlueprintBundle> opt = blueprints.getBundle(id);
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
