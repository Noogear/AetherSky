package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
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

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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
    private final Map<UUID, Long> createCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> resetCooldowns = new ConcurrentHashMap<>();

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
            for (String key : addon.availableSchematics().keySet()) {
                if (key.toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(key);
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> borderColors = (c, b) -> {
            for (BorderColor col : BorderColor.values()) {
                b.suggest(col.name().toLowerCase(Locale.ROOT));
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> uiModes = (c, b) -> {
            for (UiPreference pref : UiPreference.values()) {
                b.suggest(pref.name().toLowerCase(Locale.ROOT));
            }
            return b.buildFuture();
        };

        ClassicSocialSubcommands social = new ClassicSocialSubcommands(h);
        ClassicPermissionSubcommands perms = new ClassicPermissionSubcommands(h);

        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("is")
                .requires(src -> src.getSender() instanceof Player)
                .executes(c -> openPanelOrHome(c.getSource()))
                .then(Commands.literal("panel").executes(c -> openPanel(c.getSource())))
                .then(Commands.literal("menu").executes(c -> openPanel(c.getSource())))
                .then(Commands.literal("create")
                        .executes(c -> createIsland(c.getSource(), null))
                        .then(Commands.argument("schematic", StringArgumentType.word())
                                .suggests(schematicSuggestions)
                                .executes(c -> createIsland(c.getSource(), StringArgumentType.getString(c, "schematic")))))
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
                .then(Commands.literal("homes").executes(c -> listHomes(c.getSource())))
                .then(Commands.literal("spawn").executes(c -> teleportSpawn(c.getSource())))
                .then(Commands.literal("reset")
                        .executes(c -> promptReset(c.getSource()))
                        .then(Commands.literal("confirm").executes(c -> resetIsland(c.getSource()))))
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
                        .then(Commands.argument("size", IntegerArgumentType.integer(16, 1024))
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
                                .executes(c -> setLocale(c.getSource(), StringArgumentType.getString(c, "locale")))));

        social.attachAll(root);
        root.then(perms.buildRoleSubcommand())
                .then(perms.buildGuestSubcommand())
                .then(perms.buildMemberSubcommand())
                .then(perms.buildTemplateSubcommand())
                .then(perms.buildSettingSubcommand());

        ctx.commands().register(root, "Classic Skyblock island command", addon.config().effectiveCommandAliases());
    }

    private int openPanelOrHome(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (isl.isEmpty()) {
            if (api.ui().isAvailable()) {
                api.ui().openCreateMenu(p, addon);
            } else {
                messages.send(p, "root.no-island");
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
            messages.send(p, "root.no-island");
        } else {
            return showInfo(src);
        }
        return 1;
    }

    private int createIsland(CommandSourceStack src, @Nullable String schem) {
        Player p = (Player) src.getSender();
        if (api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId()).isPresent()) {
            messages.send(p, "create.already-has-island");
            return 1;
        }
        if (!h.checkCooldown(p, createCooldowns, addon.config().createCooldownSeconds(), "actions.create")) {
            return 1;
        }
        CommandHelpers.recordCooldown(p, createCooldowns);
        messages.send(p, "create.starting");
        api.islands().createIsland(p.getUniqueId(), addon, schem).whenComplete((island, err) -> {
            if (err != null) {
                createCooldowns.remove(p.getUniqueId());
                if (CommandHelpers.containsCauseMessage(err, "MAX_ISLANDS_REACHED")) {
                    messages.send(p, "create.max-islands");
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

    private int promptReset(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (h.requireOwnerIsland(p).isEmpty()) {
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openConfirm(p, messages.render(p.locale(), "reset.confirm-title"),
                    messages.render(p.locale(), "reset.confirm-prompt"), () -> resetIsland(src));
        } else {
            messages.send(p, "reset.confirm-prompt");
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
                    messages.render(p.locale(), "delete.confirm-prompt"), () -> deleteIsland(src));
        } else {
            messages.send(p, "delete.confirm-prompt");
        }
        return 1;
    }

    private int resetIsland(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireOwnerIsland(p);
        if (isl.isEmpty() || !h.checkCooldown(p, resetCooldowns, addon.config().resetCooldownSeconds(), "actions.reset")) {
            return 1;
        }
        CommandHelpers.recordCooldown(p, resetCooldowns);
        messages.send(p, "reset.starting");
        api.islands().resetIsland(isl.get(), p, null).whenComplete((v, err) -> {
            if (err != null) {
                resetCooldowns.remove(p.getUniqueId());
                String max = CommandHelpers.extractCauseValue(err, "MAX_RESETS_EXCEEDED:");
                if (max != null) {
                    messages.send(p, "reset.limit-reached", Placeholder.unparsed("max", max));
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
        if (!homes.containsKey(home) && homes.size() >= addon.config().maxHomes() && !p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            messages.send(p, "home.max-homes", Placeholder.unparsed("max", String.valueOf(addon.config().maxHomes())));
            return 1;
        }
        api.islands().setHome(isl, home, IslandPoint.of(p.getLocation()));
        messages.send(p, "home.set", Placeholder.unparsed("home", home));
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
                    Placeholder.unparsed("max_radius", String.valueOf(isl.geometry().maxRadius())),
                    Placeholder.unparsed("members", String.valueOf(isl.membership().members().size() + 1)),
                    Placeholder.unparsed("max_members", String.valueOf(addon.config().maxMembers())));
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
                messages.send(p, "biome.specify");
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
        api.islands().setBiome(isl.get(), biome).thenRun(() ->
                messages.send(p, "biome.updated", Placeholder.unparsed("biome", biome.key().value())));
        return 1;
    }

    private int setRadius(CommandSourceStack src, int size) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.MANAGE_BORDER);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        int maxAllowed = p.hasPermission(CommandHelpers.BYPASS_PERMISSION) ? addon.maxProtectionRadius() : isl.geometry().maxRadius();
        if (size < 16 || size > maxAllowed) {
            messages.send(p, "radius.invalid-range", Placeholder.unparsed("max", String.valueOf(maxAllowed)));
            return 1;
        }
        api.islands().setProtectionRadius(isl, size).thenRun(() ->
                messages.send(p, "radius.updated", Placeholder.unparsed("size", String.valueOf(size))));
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
        messages.send(p, "border.updated", Placeholder.unparsed("color", color.name()));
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
        api.players().updateUiPreference(p.getUniqueId(), pref).thenRun(() ->
                messages.send(p, "ui.mode-updated", Placeholder.unparsed("mode", pref.name())));
        return 1;
    }

    private int setLocale(CommandSourceStack src, String tag) {
        Player p = (Player) src.getSender();
        String target = "reset".equalsIgnoreCase(tag) || "auto".equalsIgnoreCase(tag) ? null : tag;
        api.players().updateLocale(p.getUniqueId(), target).thenRun(() ->
                messages.send(p, "lang.updated", Placeholder.unparsed("locale", target != null ? target : "auto")));
        return 1;
    }
}
