package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Brigadier {@code /is} command tree for the Classic Skyblock game mode, delegating
 * social/warp/coop branches to {@link ClassicSocialSubcommands} and permission/setting
 * branches to {@link ClassicPermissionSubcommands}.
 */
final class ClassicIslandCommand {

    private final AddonContext ctx;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;
    private final MessageBundle messages;
    private final CommandHelpers h;

    ClassicIslandCommand(AddonContext ctx, ClassicSkyblockAddon addon) {
        this.ctx = ctx;
        this.addon = addon;
        this.api = ctx.api();
        this.messages = addon.messages();
        this.h = new CommandHelpers(addon, api, messages);
    }

    void register() {
        SuggestionProvider<CommandSourceStack> schematicSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (String key : addon.blueprintBundles().keySet()) {
                if (key.toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(key);
                }
            }
            for (String key : addon.availableSchematics().keySet()) {
                if (key.toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(key);
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> borderColors = (c, b) ->
                com.aether.command.CommandHelpers.suggestEnum(BorderColor.values(), b);
        SuggestionProvider<CommandSourceStack> uiModes = (c, b) ->
                com.aether.command.CommandHelpers.suggestEnum(UiPreference.values(), b);

        ClassicSocialSubcommands social = new ClassicSocialSubcommands(h);
        ClassicPermissionSubcommands perms = new ClassicPermissionSubcommands(h);

        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(addon.primaryCommand())
                .requires(src -> src.getSender() instanceof Player)
                .executes(c -> openPanelOrHome(c.getSource()))
                .then(Commands.literal("panel").executes(c -> openPanel(c.getSource())))
                .then(Commands.literal("menu").executes(c -> openPanel(c.getSource())))
                .then(Commands.literal("create")
                        .executes(c -> createIsland(c.getSource(), null))
                        .then(Commands.literal("gui").executes(c -> openCreateMenu(c.getSource())))
                        .then(Commands.argument("schematic", StringArgumentType.word())
                                .suggests(schematicSuggestions)
                                .executes(c -> createIsland(c.getSource(), StringArgumentType.getString(c, "schematic")))))
                .then(Commands.literal("blueprint")
                        .requires(src -> src.getSender().hasPermission("aethersky.admin"))
                        .executes(c -> openBlueprintManager(c.getSource())))
                .then(Commands.literal("bp")
                        .requires(src -> src.getSender().hasPermission("aethersky.admin"))
                        .executes(c -> openBlueprintManager(c.getSource())))
                .then(Commands.literal("preview")
                        .then(Commands.literal("stop").executes(c -> stopPreview(c.getSource())))
                        .then(Commands.argument("blueprint", StringArgumentType.word())
                                .suggests(schematicSuggestions)
                                .executes(c -> startPreview(c.getSource(), StringArgumentType.getString(c, "blueprint")))))
                .then(Commands.literal("home")
                        .executes(c -> teleportHome(c.getSource(), "default"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> teleportHome(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("sethome")
                        .executes(c -> setHome(c.getSource(), "default"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> setHome(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("delhome")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> deleteHome(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("renamehome")
                        .then(Commands.argument("oldName", StringArgumentType.word())
                                .then(Commands.argument("newName", StringArgumentType.word())
                                        .executes(c -> renameHome(c.getSource(),
                                                StringArgumentType.getString(c, "oldName"),
                                                StringArgumentType.getString(c, "newName"))))))
                .then(Commands.literal("homes")
                        .executes(c -> listHomes(c.getSource()))
                        .then(Commands.literal("gui").executes(c -> openHomesMenu(c.getSource()))))
                .then(Commands.literal("resethomes").executes(c -> resetHomes(c.getSource())))
                .then(Commands.literal("spawn").executes(c -> teleportSpawn(c.getSource())))
                .then(Commands.literal("reset")
                        .executes(c -> promptReset(c.getSource(), null))
                        .then(Commands.literal("confirm")
                                .executes(c -> resetIsland(c.getSource(), null))
                                .then(Commands.argument("blueprint", StringArgumentType.word())
                                        .suggests(schematicSuggestions)
                                        .executes(c -> resetIsland(c.getSource(), StringArgumentType.getString(c, "blueprint")))))
                        .then(Commands.argument("blueprint", StringArgumentType.word())
                                .suggests(schematicSuggestions)
                                .executes(c -> promptReset(c.getSource(), StringArgumentType.getString(c, "blueprint")))
                                .then(Commands.literal("confirm")
                                        .executes(c -> resetIsland(c.getSource(), StringArgumentType.getString(c, "blueprint"))))))
                .then(Commands.literal("delete")
                        .executes(c -> promptDelete(c.getSource()))
                        .then(Commands.literal("confirm").executes(c -> deleteIsland(c.getSource()))))
                .then(Commands.literal("info").executes(c -> showInfo(c.getSource())))
                .then(Commands.literal("name")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(c -> setIslandName(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("desc")
                        .then(Commands.argument("description", StringArgumentType.greedyString())
                                .executes(c -> setIslandDescription(c.getSource(), StringArgumentType.getString(c, "description")))))
                .then(Commands.literal("biome")
                        .executes(c -> openBiomeMenu(c.getSource()))
                        .then(Commands.argument("biome", StringArgumentType.word())
                                .suggests(h.biomeSuggestions())
                                .executes(c -> setBiome(c.getSource(), StringArgumentType.getString(c, "biome")))))
                .then(Commands.literal("radius")
                        .executes(c -> openOrShowRadius(c.getSource()))
                        .then(Commands.literal("gui").executes(c -> openRadiusMenu(c.getSource())))
                        .then(Commands.literal("info").executes(c -> showRadiusInfo(c.getSource())))
                        .then(Commands.argument("size", IntegerArgumentType.integer(1, 2048))
                                .executes(c -> setRadius(c.getSource(), IntegerArgumentType.getInteger(c, "size")))))
                .then(Commands.literal("border")
                        .executes(c -> openBorderMenu(c.getSource()))
                        .then(Commands.argument("color", StringArgumentType.word())
                                .suggests(borderColors)
                                .executes(c -> setBorder(c.getSource(), StringArgumentType.getString(c, "color")))))
                .then(Commands.literal("fly")
                        .executes(c -> toggleFly(c.getSource(), null))
                        .then(Commands.literal("on").executes(c -> toggleFly(c.getSource(), true)))
                        .then(Commands.literal("off").executes(c -> toggleFly(c.getSource(), false))))
                .then(Commands.literal("ui")
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .suggests(uiModes)
                                .executes(c -> setUiMode(c.getSource(), StringArgumentType.getString(c, "mode")))))
                .then(Commands.literal("lang")
                        .then(Commands.argument("locale", StringArgumentType.word())
                                .executes(c -> setLocale(c.getSource(), StringArgumentType.getString(c, "locale")))))
                .then(Commands.literal("settings").executes(c -> openSettingsMenu(c.getSource())))
                .then(Commands.literal("perms").executes(c -> openPermsMenu(c.getSource())))
                .then(Commands.literal("coops").executes(c -> openCoopsMenu(c.getSource())))
                .then(Commands.literal("templates").executes(c -> openTemplatesMenu(c.getSource())));

        social.attachAll(root);
        new ClassicVisualSubcommands(h).attachAll(root);
        root.then(perms.buildRoleSubcommand())
                .then(perms.buildGuestSubcommand())
                .then(perms.buildMemberSubcommand())
                .then(perms.buildTemplateSubcommand())
                .then(perms.buildSettingSubcommand());

        ctx.commands().register(root, addon.config().effectiveCommandDescription(), addon.config().effectiveCommandAliases());
    }

    private int openPanelOrHome(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (isl.isEmpty()) {
            if (api.ui().isAvailable()) {
                api.ui().openCreateMenu(p, addon);
            } else {
                messages.send(p, "root.no-island", Placeholder.unparsed("command", addon.primaryCommand()));
            }
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openMainPanel(p, isl.get(), addon);
        } else {
            messages.send(p, "root.teleporting");
            h.teleportWithFeedback(p, api.teleports().teleportToIsland(p, isl.get(), "default"), "home.unsafe");
        }
        return 1;
    }

    private int openPanel(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (api.ui().isAvailable()) {
            if (isl.isPresent()) {
                api.ui().openMainPanel(p, isl.get(), addon);
            } else {
                api.ui().openCreateMenu(p, addon);
            }
        } else if (isl.isEmpty()) {
            messages.send(p, "root.no-island", Placeholder.unparsed("command", addon.primaryCommand()));
        } else {
            return showInfo(src);
        }
        return 1;
    }

    private int openCreateMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId()).isPresent()) {
            messages.send(p, "create.already-has-island", Placeholder.unparsed("command", addon.primaryCommand()));
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openCreateMenu(p, addon);
        } else {
            return createIsland(src, null);
        }
        return 1;
    }

    private int startPreview(CommandSourceStack src, String bundleId) {
        Player p = (Player) src.getSender();
        Optional<BlueprintBundle> bundle = api.blueprints().getBundle(addon.gameModeId(), bundleId)
                .or(() -> addon.blueprintBundle(bundleId));
        if (bundle.isEmpty()) {
            messages.send(p, "preview.not-found", Placeholder.unparsed("bundle", bundleId));
            return 1;
        }
        BlueprintBundle resolved = bundle.get();
        api.blueprints().startPreviewDetailed(p, addon, resolved).thenAccept(res -> {
            if (res == PreviewResult.STARTED || res == PreviewResult.PLAYER_UNAVAILABLE) {
                return;
            }
            p.getScheduler().run(api.plugin(), t -> {
                if (!p.isOnline()) {
                    return;
                }
                switch (res) {
                    case NO_PERMISSION -> messages.send(p, "preview.no-permission",
                            Placeholder.unparsed("permission", resolved.effectivePermission(addon.gameModeId())));
                    case SCHEMATIC_MISSING -> messages.send(p, "preview.missing-schematic");
                    case EMPTY_SCHEMATIC -> messages.send(p, "preview.empty");
                    case ERROR -> messages.send(p, "preview.error");
                    case DISABLED -> messages.send(p, "preview.unavailable");
                    default -> {
                    }
                }
            }, null);
        });
        return 1;
    }

    private int stopPreview(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (!api.blueprints().stopPreview(p)) {
            messages.send(p, "preview.not-active");
        }
        return 1;
    }

    private int createIsland(CommandSourceStack src, @Nullable String schem) {
        Player p = (Player) src.getSender();
        if (api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId()).isPresent()) {
            messages.send(p, "create.already-has-island", Placeholder.unparsed("command", addon.primaryCommand()));
            return 1;
        }
        if (!p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            long rem = api.cooldowns().remainingSeconds(p.getUniqueId(), "classic:create");
            if (rem > 0L) {
                String actionLabel = messages.raw(p.locale(), "actions.create");
                messages.send(p, "common.cooldown",
                        Placeholder.unparsed("action", actionLabel.isEmpty() ? "create" : actionLabel),
                        Placeholder.unparsed("seconds", String.valueOf(rem)));
                return 1;
            }
        }
        int createCdSec = addon.config().createCooldownSeconds();
        if (createCdSec > 0) {
            api.cooldowns().setCooldown(p.getUniqueId(), "classic:create", Duration.ofSeconds(createCdSec));
        }
        messages.send(p, "create.starting");
        api.islands().createIsland(p.getUniqueId(), addon, schem).whenComplete((island, err) -> {
            if (err != null) {
                api.cooldowns().clearCooldown(p.getUniqueId(), "classic:create");
                String notFound = CommandHelpers.extractCauseValue(err, "BLUEPRINT_NOT_FOUND:");
                String noPerm = CommandHelpers.extractCauseValue(err, "BLUEPRINT_NO_PERMISSION:");
                String maxUses = CommandHelpers.extractCauseValue(err, "BLUEPRINT_MAX_USES:");
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                if (CommandHelpers.containsCauseMessage(err, "MAX_ISLANDS_REACHED")) {
                    messages.send(p, "create.max-islands");
                } else if (notFound != null) {
                    messages.send(p, "preview.not-found", Placeholder.unparsed("bundle", notFound));
                } else if (noPerm != null) {
                    messages.send(p, "create.no-permission", Placeholder.unparsed("permission", noPerm));
                } else if (maxUses != null) {
                    messages.send(p, "create.max-uses", Placeholder.unparsed("max", maxUses));
                } else if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else {
                    messages.send(p, "create.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
                return;
            }
            if (addon.config().teleportOnCreate()) {
                api.teleports().teleportToIsland(p, island, "default").thenRun(() -> messages.send(p, "create.ready"));
            } else {
                messages.send(p, "create.ready");
            }
        });
        return 1;
    }

    private int openBlueprintManager(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        addon.openBlueprintManager(p);
        return 1;
    }

    private int promptReset(CommandSourceStack src, @Nullable String blueprintId) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireOwnerIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        String resolved = (blueprintId != null && addon.config().resetAllowBlueprintChoice()) ? blueprintId : null;
        if (blueprintId != null && !addon.config().resetAllowBlueprintChoice()) {
            messages.send(p, "reset.blueprint-choice-disabled");
            return 1;
        }
        if (blueprintId == null && addon.config().resetAllowBlueprintChoice()
                && api.ui().isAvailable() && addon.blueprintBundles().size() > 1) {
            api.ui().openResetMenu(p, isl.get(), addon);
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openConfirm(p, messages.render(p.locale(), "reset.confirm-title"),
                    messages.render(p.locale(), "reset.confirm-prompt",
                            Placeholder.unparsed("command", addon.primaryCommand())),
                    () -> resetIsland(src, resolved));
        } else {
            messages.send(p, "reset.confirm-prompt", Placeholder.unparsed("command", addon.primaryCommand()));
        }
        return 1;
    }

    private int promptDelete(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (h.requireOwnerIsland(p).isEmpty()) {
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openConfirm(p, messages.render(p.locale(), "delete.confirm-title"),
                    messages.render(p.locale(), "delete.confirm-prompt",
                            Placeholder.unparsed("command", addon.primaryCommand())),
                    () -> deleteIsland(src));
        } else {
            messages.send(p, "delete.confirm-prompt", Placeholder.unparsed("command", addon.primaryCommand()));
        }
        return 1;
    }

    private int resetIsland(CommandSourceStack src, @Nullable String blueprintId) {
        Player p = (Player) src.getSender();
        if (blueprintId != null && !addon.config().resetAllowBlueprintChoice()) {
            messages.send(p, "reset.blueprint-choice-disabled");
            return 1;
        }
        Optional<Island> isl = h.requireOwnerIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        if (!p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            long rem = api.cooldowns().remainingSeconds(p.getUniqueId(), "classic:reset");
            if (rem > 0L) {
                String actionLabel = messages.raw(p.locale(), "actions.reset");
                messages.send(p, "common.cooldown",
                        Placeholder.unparsed("action", actionLabel.isEmpty() ? "reset" : actionLabel),
                        Placeholder.unparsed("seconds", String.valueOf(rem)));
                return 1;
            }
        }
        int resetCdSec = addon.config().resetCooldownSeconds();
        if (resetCdSec > 0) {
            api.cooldowns().setCooldown(p.getUniqueId(), "classic:reset", Duration.ofSeconds(resetCdSec));
        }
        messages.send(p, "reset.starting");
        api.islands().resetIsland(isl.get(), p, blueprintId).whenComplete((v, err) -> {
            if (err != null) {
                api.cooldowns().clearCooldown(p.getUniqueId(), "classic:reset");
                String max = CommandHelpers.extractCauseValue(err, "MAX_RESETS_EXCEEDED:");
                String notFound = CommandHelpers.extractCauseValue(err, "BLUEPRINT_NOT_FOUND:");
                String missingSchem = CommandHelpers.extractCauseValue(err, "SCHEMATIC_NOT_FOUND:");
                String noPerm = CommandHelpers.extractCauseValue(err, "BLUEPRINT_NO_PERMISSION:");
                String maxUses = CommandHelpers.extractCauseValue(err, "BLUEPRINT_MAX_USES:");
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                if (CommandHelpers.containsCauseMessage(err, "RESET_IN_PROGRESS")) {
                    messages.send(p, "reset.in-progress");
                } else if (max != null) {
                    messages.send(p, "reset.limit-reached", Placeholder.unparsed("max", max));
                } else if (notFound != null) {
                    messages.send(p, "preview.not-found", Placeholder.unparsed("bundle", notFound));
                } else if (missingSchem != null) {
                    messages.send(p, "preview.missing-schematic");
                } else if (noPerm != null) {
                    messages.send(p, "reset.no-permission", Placeholder.unparsed("permission", noPerm));
                } else if (maxUses != null) {
                    messages.send(p, "reset.max-uses", Placeholder.unparsed("max", maxUses));
                } else if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else {
                    messages.send(p, "reset.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                if (addon.config().teleportOnReset()) {
                    api.teleports().teleportToIsland(p, isl.get(), "default");
                }
                messages.send(p, "reset.done");
            }
        });
        return 1;
    }

    private int deleteIsland(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireOwnerIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        messages.send(p, "delete.starting");
        api.islands().deleteIsland(isl.get()).whenComplete((v, err) -> {
            if (err != null) {
                if (CommandHelpers.containsCauseMessage(err, "ISLAND_HAS_MEMBERS")) {
                    messages.send(p, "delete.has-members");
                } else {
                    messages.send(p, "delete.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                messages.send(p, "delete.done");
            }
        });
        return 1;
    }

    private int teleportHome(CommandSourceStack src, String home) {
        Player p = (Player) src.getSender();
        h.requireMemberIsland(p).ifPresent(isl -> {
            messages.send(p, "home.teleporting", Placeholder.unparsed("home", home));
            h.teleportWithFeedback(p, api.teleports().teleportToIsland(p, isl, home), "home.unsafe");
        });
        return 1;
    }

    private int setHome(CommandSourceStack src, String home) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (islOpt.isEmpty() || !islOpt.get().geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "home.must-stand-inside");
            return 1;
        }
        Island isl = islOpt.get();
        Map<String, IslandPoint> homes = isl.geometry().homes();
        int maxHomes = api.quotas().resolveQuota(p, isl, "homes", addon.config().maxHomes());
        if (!homes.containsKey(home) && homes.size() >= maxHomes && !p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            messages.send(p, "home.max-homes", Placeholder.unparsed("max", String.valueOf(maxHomes)));
            return 1;
        }
        api.islands().setHome(isl, home, IslandPoint.of(p.getLocation()), p.getUniqueId()).whenComplete((v, err) -> {
            if (err != null) {
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else {
                    messages.send(p, "common.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
                return;
            }
            messages.send(p, "home.set", Placeholder.unparsed("home", home));
        });
        return 1;
    }

    private int resetHomes(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        api.islands().resetHomesToDefault(isl.get()).thenRun(() -> messages.send(p, "home.reset-all"));
        return 1;
    }

    private int deleteHome(CommandSourceStack src, String home) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        if ("default".equalsIgnoreCase(home)) {
            messages.send(p, "home.cannot-delete-default");
            return 1;
        }
        api.islands().deleteHome(isl.get(), home).thenAccept(ok ->
                messages.send(p, Boolean.TRUE.equals(ok) ? "home.deleted" : "home.not-found",
                        Placeholder.unparsed("home", home)));
        return 1;
    }

    private int renameHome(CommandSourceStack src, String oldName, String newName) {
        Player p = (Player) src.getSender();
        h.requireMemberIsland(p).ifPresent(isl ->
                api.islands().renameHome(isl, oldName, newName).thenAccept(ok -> {
                    if (Boolean.TRUE.equals(ok)) {
                        messages.send(p, "home.renamed",
                                Placeholder.unparsed("old", oldName), Placeholder.unparsed("new", newName));
                    } else {
                        messages.send(p, "home.rename-failed");
                    }
                }));
        return 1;
    }

    private int listHomes(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireMemberIsland(p).ifPresent(isl -> {
            Map<String, IslandPoint> homes = isl.geometry().homes();
            messages.send(p, "home.list-header", Placeholder.unparsed("count", String.valueOf(homes.size())));
            for (var entry : homes.entrySet()) {
                IslandPoint pt = entry.getValue();
                messages.send(p, "home.list-entry",
                        Placeholder.unparsed("home", entry.getKey()),
                        Placeholder.unparsed("world", pt.worldName()),
                        Placeholder.unparsed("x", String.valueOf((int) Math.floor(pt.x()))),
                        Placeholder.unparsed("y", String.valueOf((int) Math.floor(pt.y()))),
                        Placeholder.unparsed("z", String.valueOf((int) Math.floor(pt.z()))));
            }
        });
        return 1;
    }

    private int teleportSpawn(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.teleportWithFeedback(p, api.teleports().teleportToSpawn(p), "home.unsafe");
        messages.send(p, "spawn.teleported");
        return 1;
    }

    private int showInfo(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            String titleName = isl.identity().name() != null && !isl.identity().name().isBlank()
                    ? isl.identity().name()
                    : h.resolveDisplayName(isl.owner());
            messages.send(p, "info.body",
                    Placeholder.unparsed("name", titleName),
                    Placeholder.unparsed("owner", h.resolveDisplayName(isl.owner())),
                    Placeholder.unparsed("gx", String.valueOf(isl.geometry().gridX())),
                    Placeholder.unparsed("gz", String.valueOf(isl.geometry().gridZ())),
                    Placeholder.unparsed("cx", String.valueOf(isl.geometry().centerX())),
                    Placeholder.unparsed("cz", String.valueOf(isl.geometry().centerZ())),
                    Placeholder.unparsed("radius", String.valueOf(isl.geometry().protectionRadius())),
                    Placeholder.unparsed("min_radius", String.valueOf(api.islands().radiusBounds(isl).min())),
                    Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())),
                    Placeholder.unparsed("diameter", String.valueOf(isl.geometry().protectionRadius() * 2 + 1)),
                    Placeholder.unparsed("members", String.valueOf(isl.membership().members().size() + 1)),
                    Placeholder.unparsed("max_members", String.valueOf(addon.config().maxMembers())),
                    Placeholder.unparsed("command", addon.primaryCommand()));
        });
        return 1;
    }

    private int setIslandName(CommandSourceStack src, String name) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS).ifPresent(isl ->
                api.islands().setName(isl, name).thenRun(() ->
                        messages.send(p, "name.updated", Placeholder.unparsed("name", name))));
        return 1;
    }

    private int setIslandDescription(CommandSourceStack src, String desc) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS).ifPresent(isl ->
                api.islands().setDescription(isl, desc).thenRun(() ->
                        messages.send(p, "desc.updated", Placeholder.unparsed("desc", desc))));
        return 1;
    }

    private int openBiomeMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openBiomeMenu(p, isl);
            } else {
                messages.send(p, "biome.specify", Placeholder.unparsed("command", addon.primaryCommand()));
            }
        });
        return 1;
    }

    @SuppressWarnings("UnstableApiUsage")
    private int setBiome(CommandSourceStack src, String biomeRaw) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        NamespacedKey key = NamespacedKey.fromString(biomeRaw.trim().toLowerCase(Locale.ROOT));
        Biome biome = key != null ? RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key) : null;
        if (biome == null) {
            messages.send(p, "biome.unknown", Placeholder.unparsed("biome", biomeRaw));
            return 1;
        }
        api.islands().setBiome(isl.get(), biome, org.bukkit.World.Environment.NORMAL, p.getUniqueId()).whenComplete((v, err) -> {
            if (err != null) {
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else {
                    messages.send(p, "common.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
                return;
            }
            messages.send(p, "biome.updated", Placeholder.unparsed("biome", biome.key().value()));
        });
        return 1;
    }

    private int openHomesMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openHomesMenu(p, isl);
            } else {
                listHomes(src);
            }
        });
        return 1;
    }

    private int openOrShowRadius(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openRadiusMenu(p, isl);
            } else {
                sendRadiusStatus(p, isl);
            }
        });
        return 1;
    }

    private int openRadiusMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openRadiusMenu(p, isl);
            } else {
                messages.send(p, "root.no-ui");
            }
        });
        return 1;
    }

    private int showRadiusInfo(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> sendRadiusStatus(p, isl));
        return 1;
    }

    private void sendRadiusStatus(Player p, Island isl) {
        RadiusBounds bounds = api.islands().radiusBounds(isl);
        int cur = isl.geometry().protectionRadius();
        int remaining = Math.max(0, bounds.max() - cur);
        messages.send(p, "radius.status",
                Placeholder.unparsed("radius", String.valueOf(cur)),
                Placeholder.unparsed("diameter", String.valueOf(cur * 2 + 1)),
                Placeholder.unparsed("min", String.valueOf(bounds.min())),
                Placeholder.unparsed("initial", String.valueOf(bounds.initial())),
                Placeholder.unparsed("max", String.valueOf(bounds.max())),
                Placeholder.unparsed("remaining", String.valueOf(remaining)));
        double unitCost = cur < bounds.max() ? api.islands().radiusChangeCost(isl, cur + 1) : 0.0;
        if (unitCost > 0.0) {
            String fmt = api.economy().format(unitCost);
            messages.send(p, "radius.cost-line",
                    Placeholder.unparsed("cost", fmt),
                    Placeholder.unparsed("command", addon.primaryCommand()));
        } else {
            messages.send(p, "radius.free-line", Placeholder.unparsed("command", addon.primaryCommand()));
        }
    }

    private int setRadius(CommandSourceStack src, int size) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.MANAGE_BORDER);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        RadiusBounds bounds = api.islands().radiusBounds(isl);
        if (!bounds.contains(size)) {
            messages.send(p, "radius.invalid-range",
                    Placeholder.unparsed("min", String.valueOf(bounds.min())),
                    Placeholder.unparsed("max", String.valueOf(bounds.max())),
                    Placeholder.unparsed("current", String.valueOf(isl.geometry().protectionRadius())));
            return 1;
        }
        api.islands().setProtectionRadius(isl, size, p.getUniqueId()).whenComplete((v, err) -> {
            if (err != null) {
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                String range = CommandHelpers.extractCauseValue(err, "RADIUS_OUT_OF_RANGE:");
                if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else if (range != null) {
                    String[] parts = range.split(":");
                    messages.send(p, "radius.invalid-range",
                            Placeholder.unparsed("min", parts.length > 0 ? parts[0] : String.valueOf(bounds.min())),
                            Placeholder.unparsed("max", parts.length > 1 ? parts[1] : String.valueOf(bounds.max())),
                            Placeholder.unparsed("current", String.valueOf(isl.geometry().protectionRadius())));
                } else {
                    messages.send(p, "common.action-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
                return;
            }
            int applied = isl.geometry().protectionRadius();
            messages.send(p, "radius.updated",
                    Placeholder.unparsed("size", String.valueOf(applied)),
                    Placeholder.unparsed("diameter", String.valueOf(applied * 2 + 1)),
                    Placeholder.unparsed("max", String.valueOf(bounds.max())));
        });
        return 1;
    }

    private int openBorderMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openBorderMenu(p, isl);
            } else {
                messages.send(p, "border.invalid-color");
            }
        });
        return 1;
    }

    private int setBorder(CommandSourceStack src, String colorStr) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireContextIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        BorderColor color = CommandHelpers.parseEnum(BorderColor.class, colorStr);
        if (color == null) {
            messages.send(p, "border.invalid-color");
            return 1;
        }
        api.players().updateBorder(p.getUniqueId(), color, color != BorderColor.OFF);
        api.visuals().borders().applyBorder(p, isl.get(), color);
        String colorKey = "border.color-" + color.name().toLowerCase(Locale.ROOT);
        String colorLabel = messages.hasKey(p.locale(), colorKey) ? messages.raw(p.locale(), colorKey) : color.name();
        messages.send(p, "border.updated", Placeholder.unparsed("color", colorLabel));
        return 1;
    }

    private int toggleFly(CommandSourceStack src, @Nullable Boolean explicit) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = api.spatial().getIslandAt(p.getLocation());
        if (islOpt.isEmpty()) {
            messages.send(p, "common.no-island-here");
            return 1;
        }
        Island isl = islOpt.get();
        if (!isl.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.ISLAND_FLY)
                && !p.hasPermission(CommandHelpers.BYPASS_PERMISSION)
                && !p.hasPermission("aethersky.fly.bypass")) {
            messages.send(p, "common.missing-permission",
                    Placeholder.component("flag", h.localizedPermissionName(p.locale(), BuiltInPermissions.ISLAND_FLY)));
            return 1;
        }
        boolean next = explicit != null ? explicit : !api.players().getOrDefault(p.getUniqueId()).flyEnabled();
        api.players().updateFly(p.getUniqueId(), next).thenRun(() ->
                p.getScheduler().run(api.plugin(), t -> {
                    api.syncPlayerFly(p);
                    messages.send(p, next ? "fly.enabled" : "fly.disabled");
                }, null));
        return 1;
    }

    private int setUiMode(CommandSourceStack src, String rawMode) {
        Player p = (Player) src.getSender();
        UiPreference pref = CommandHelpers.parseEnum(UiPreference.class, rawMode);
        if (pref == null) {
            messages.send(p, "ui.invalid-mode");
            return 1;
        }
        String modeKey = "ui.mode-label." + pref.name().toLowerCase(Locale.ROOT);
        String modeLabel = messages.hasKey(p.locale(), modeKey) ? messages.raw(p.locale(), modeKey) : pref.name();
        api.players().updateUiPreference(p.getUniqueId(), pref).thenRun(() ->
                messages.send(p, "ui.mode-updated", Placeholder.unparsed("mode", modeLabel)));
        return 1;
    }

    private int setLocale(CommandSourceStack src, String tag) {
        Player p = (Player) src.getSender();
        String target = "reset".equalsIgnoreCase(tag) || "auto".equalsIgnoreCase(tag) ? null : tag;
        api.players().updateLocale(p.getUniqueId(), target).thenRun(() ->
                messages.send(p, "lang.updated", Placeholder.unparsed("locale", target != null ? target : "auto")));
        return 1;
    }

    private int openPermsMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openPermissionsMenu(p, isl, null);
            } else {
                messages.send(p, "root.no-ui");
            }
        });
        return 1;
    }

    private int openCoopsMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openCoopsMenu(p, isl);
            } else {
                messages.send(p, "root.no-ui");
            }
        });
        return 1;
    }

    private int openSettingsMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openSettingsMenu(p, isl);
            } else {
                messages.send(p, "root.no-ui");
            }
        });
        return 1;
    }

    private int openTemplatesMenu(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openTemplatesMenu(p, isl);
            } else {
                messages.send(p, "root.no-ui");
            }
        });
        return 1;
    }
}
