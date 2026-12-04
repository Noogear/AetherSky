package com.aether.sky.core.command;

import com.aether.text.TagArgs;
import com.aether.command.argument.Suggest;
import com.aether.extension.OperationResult;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.command.IslandCommandRegistry.SubcommandMeta;
import com.aether.sky.core.platform.IslandCommandRegistryImpl;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.visual.BorderColor;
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
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;

/**
 * Core player island command skeleton backed by {@link IslandCommandRegistry}.
 * <p>
 * Any {@link GameModeAddon} whose {@link GameModeAddon#registerCorePlayerCommands()} returns {@code true}
 * automatically receives the complete core island command set (panel, lifecycle, homes, spawn, geometry,
 * invites, team, bans, coops, visitors, permissions, settings, and permission-filtered paginated {@code help})
 * under {@link GameModeAddon#primaryCommand()}, while feature addons dynamically attach extra subcommands.
 */
public final class CoreIslandPlayerCommands {

    private static final int DEFAULT_HELP_PAGE_SIZE = 8;

    private CoreIslandPlayerCommands() {
    }

    public static List<AutoCloseable> installBaselineSubcommands(
            IslandCommandRegistry registry,
            AetherSkyProvider api
    ) {
        List<AutoCloseable> handles = new ArrayList<>();
        SuggestionProvider<CommandSourceStack> onlineSug = (c, b) -> Suggest.onlinePlayers(b);
        SuggestionProvider<CommandSourceStack> colorSug = (c, b) -> Suggest.enumValues(BorderColor.values(), b);
        SuggestionProvider<CommandSourceStack> biomeSug = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            try {
                for (Biome biome : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME)) {
                    String k = biome.key().value();
                    if (k.startsWith(rem)) {
                        b.suggest(k);
                    }
                }
            } catch (Throwable ignored) {
            }
            return b.buildFuture();
        };

        handles.add(attach(registry, "panel", "panel", "cmd.panel", "aethersky.island.panel", "island", gm ->
                Commands.literal("panel").requires(perm("aethersky.island.panel"))
                        .executes(ctx -> openPanel(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "menu", "menu", "cmd.menu", "aethersky.island.panel", "island", gm ->
                Commands.literal("menu").requires(perm("aethersky.island.panel"))
                        .executes(ctx -> openPanel(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "create", "create [gui|<blueprint>]", "cmd.create", "aethersky.island.create", "island", gm ->
                Commands.literal("create").requires(perm("aethersky.island.create"))
                        .executes(ctx -> createIsland(api, gm, ctx.getSource().getSender(), null))
                        .then(Commands.literal("gui").executes(ctx -> openCreateMenu(api, gm, ctx.getSource().getSender())))
                        .then(Commands.argument("blueprint", StringArgumentType.word())
                                .executes(ctx -> createIsland(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "blueprint"))))));

        handles.add(attach(registry, "home", "home [name]", "cmd.home", "aethersky.island.home", "island", gm ->
                Commands.literal("home").requires(perm("aethersky.island.home"))
                        .executes(ctx -> goHome(api, gm, ctx.getSource().getSender(), "default"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> goHome(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"))))));

        handles.add(attach(registry, "sethome", "sethome [name]", "cmd.sethome", "aethersky.island.sethome", "island", gm ->
                Commands.literal("sethome").requires(perm("aethersky.island.sethome"))
                        .executes(ctx -> setHome(api, gm, ctx.getSource().getSender(), "default"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> setHome(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"))))));

        handles.add(attach(registry, "delhome", "delhome <name>", "cmd.delhome", "aethersky.island.sethome", "island", gm ->
                Commands.literal("delhome").requires(perm("aethersky.island.sethome"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> delHome(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"))))));

        handles.add(attach(registry, "renamehome", "renamehome <old> <new>", "cmd.renamehome", "aethersky.island.sethome", "island", gm ->
                Commands.literal("renamehome").requires(perm("aethersky.island.sethome"))
                        .then(Commands.argument("oldName", StringArgumentType.word())
                                .then(Commands.argument("newName", StringArgumentType.word())
                                        .executes(ctx -> renameHome(api, gm, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "oldName"),
                                                StringArgumentType.getString(ctx, "newName")))))));

        handles.add(attach(registry, "homes", "homes [gui]", "cmd.homes", "aethersky.island.homes", "island", gm ->
                Commands.literal("homes").requires(perm("aethersky.island.homes"))
                        .executes(ctx -> listHomes(api, gm, ctx.getSource().getSender(), false))
                        .then(Commands.literal("gui").executes(ctx -> listHomes(api, gm, ctx.getSource().getSender(), true)))));

        handles.add(attach(registry, "resethomes", "resethomes", "cmd.resethomes", "aethersky.island.sethome", "island", gm ->
                Commands.literal("resethomes").requires(perm("aethersky.island.sethome"))
                        .executes(ctx -> resetHomes(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "spawn", "spawn", "cmd.spawn", "aethersky.island.spawn", "island", gm ->
                Commands.literal("spawn").requires(perm("aethersky.island.spawn"))
                        .executes(ctx -> teleportSpawn(api, ctx.getSource().getSender()))));

        handles.add(attach(registry, "reset", "reset [gui|<blueprint>]", "cmd.reset", "aethersky.island.reset", "island", gm ->
                Commands.literal("reset").requires(perm("aethersky.island.reset"))
                        .executes(ctx -> confirmOrRun(api, registry, ctx.getSource().getSender(),
                                gm.primaryCommand() + " reset", "command.confirm-reset",
                                () -> resetIsland(api, gm, ctx.getSource().getSender(), null)))
                        .then(Commands.literal("gui").executes(ctx -> openResetMenu(api, gm, ctx.getSource().getSender())))
                        .then(Commands.argument("blueprint", StringArgumentType.word())
                                .executes(ctx -> {
                                    String bp = StringArgumentType.getString(ctx, "blueprint");
                                    return confirmOrRun(api, registry, ctx.getSource().getSender(),
                                            gm.primaryCommand() + " reset " + bp, "command.confirm-reset",
                                            () -> resetIsland(api, gm, ctx.getSource().getSender(), bp));
                                }))));

        handles.add(attach(registry, "delete", "delete", "cmd.delete", "aethersky.island.delete", "island", gm ->
                Commands.literal("delete").requires(perm("aethersky.island.delete"))
                        .executes(ctx -> confirmOrRun(api, registry, ctx.getSource().getSender(),
                                gm.primaryCommand() + " delete", "command.confirm-delete",
                                () -> deleteIsland(api, gm, ctx.getSource().getSender())))));

        handles.add(attach(registry, "name", "name <name>", "cmd.name", "aethersky.island.settings", "island", gm ->
                Commands.literal("name").requires(perm("aethersky.island.settings"))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> setIslandName(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "name"))))));

        handles.add(attach(registry, "desc", "desc <description>", "cmd.desc", "aethersky.island.settings", "island", gm ->
                Commands.literal("desc").requires(perm("aethersky.island.settings"))
                        .then(Commands.argument("description", StringArgumentType.greedyString())
                                .executes(ctx -> setIslandDesc(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "description"))))));

        handles.add(attach(registry, "biome", "biome [biome]", "cmd.biome", "aethersky.island.biome", "island", gm ->
                Commands.literal("biome").requires(perm("aethersky.island.biome"))
                        .executes(ctx -> openBiomeMenu(api, gm, ctx.getSource().getSender()))
                        .then(Commands.argument("biome", StringArgumentType.word()).suggests(biomeSug)
                                .executes(ctx -> setBiome(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "biome"))))));

        handles.add(attach(registry, "radius", "radius [gui|info|<size>]", "cmd.radius", "aethersky.island.radius", "island", gm ->
                Commands.literal("radius").requires(perm("aethersky.island.radius"))
                        .executes(ctx -> openOrShowRadius(api, gm, ctx.getSource().getSender()))
                        .then(Commands.literal("gui").executes(ctx -> openRadiusMenu(api, gm, ctx.getSource().getSender())))
                        .then(Commands.literal("info").executes(ctx -> showRadiusInfo(api, gm, ctx.getSource().getSender())))
                        .then(Commands.argument("size", IntegerArgumentType.integer(1, 2048))
                                .executes(ctx -> setRadius(api, gm, ctx.getSource().getSender(),
                                        IntegerArgumentType.getInteger(ctx, "size"))))));

        handles.add(attach(registry, "border", "border [color]", "cmd.border", "aethersky.island.border", "island", gm ->
                Commands.literal("border").requires(perm("aethersky.island.border"))
                        .executes(ctx -> openBorderMenu(api, gm, ctx.getSource().getSender()))
                        .then(Commands.argument("color", StringArgumentType.word()).suggests(colorSug)
                                .executes(ctx -> setBorder(api, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "color"))))));

        handles.add(attach(registry, "lang", "lang <locale>", "cmd.lang", "aethersky.island.lang", "general", gm ->
                Commands.literal("lang").requires(perm("aethersky.island.lang"))
                        .then(Commands.argument("locale", StringArgumentType.word())
                                .executes(ctx -> setLocale(api, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "locale"))))));

        handles.add(attach(registry, "members", "members [gui]", "cmd.members", "aethersky.island.members", "team", gm ->
                Commands.literal("members").requires(perm("aethersky.island.members"))
                        .executes(ctx -> listMembers(api, gm, ctx.getSource().getSender(), true))
                        .then(Commands.literal("gui").executes(ctx -> listMembers(api, gm, ctx.getSource().getSender(), true)))));

        handles.add(attach(registry, "team", "team", "cmd.team", "aethersky.island.members", "team", gm ->
                Commands.literal("team").requires(perm("aethersky.island.members"))
                        .executes(ctx -> listMembers(api, gm, ctx.getSource().getSender(), false))));

        handles.add(attach(registry, "invite", "invite <player>", "cmd.invite", "aethersky.island.invite", "team", gm ->
                Commands.literal("invite").requires(perm("aethersky.island.invite"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> invitePlayer(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "accept", "accept", "cmd.accept", "aethersky.island.invite", "team", gm ->
                Commands.literal("accept").requires(perm("aethersky.island.invite"))
                        .executes(ctx -> acceptInvite(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "decline", "decline", "cmd.decline", "aethersky.island.invite", "team", gm ->
                Commands.literal("decline").requires(perm("aethersky.island.invite"))
                        .executes(ctx -> declineInvite(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "uninvite", "uninvite <player>", "cmd.uninvite", "aethersky.island.invite", "team", gm ->
                Commands.literal("uninvite").requires(perm("aethersky.island.invite"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> cancelInvite(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "leave", "leave", "cmd.leave", "aethersky.island.leave", "team", gm ->
                Commands.literal("leave").requires(perm("aethersky.island.leave"))
                        .executes(ctx -> leaveIsland(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "kick", "kick <player>", "cmd.kick", "aethersky.island.kick", "team", gm ->
                Commands.literal("kick").requires(perm("aethersky.island.kick"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> kickMember(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "transfer", "transfer <player>", "cmd.transfer", "aethersky.island.transfer", "team", gm ->
                Commands.literal("transfer").requires(perm("aethersky.island.transfer"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> transferOwner(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "ban", "ban <player>", "cmd.ban", "aethersky.island.ban", "safety", gm ->
                Commands.literal("ban").requires(perm("aethersky.island.ban"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> banPlayer(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "unban", "unban <player>", "cmd.unban", "aethersky.island.ban", "safety", gm ->
                Commands.literal("unban").requires(perm("aethersky.island.ban"))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(ctx -> unbanPlayer(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "bans", "bans", "cmd.bans", "aethersky.island.ban", "safety", gm ->
                Commands.literal("bans").requires(perm("aethersky.island.ban"))
                        .executes(ctx -> listBans(api, gm, ctx.getSource().getSender(), true))));

        handles.add(attach(registry, "banlist", "banlist [gui]", "cmd.banlist", "aethersky.island.ban", "safety", gm ->
                Commands.literal("banlist").requires(perm("aethersky.island.ban"))
                        .executes(ctx -> listBans(api, gm, ctx.getSource().getSender(), false))
                        .then(Commands.literal("gui").executes(ctx -> listBans(api, gm, ctx.getSource().getSender(), true)))));

        handles.add(attach(registry, "expel", "expel [all|<player>]", "cmd.expel", "aethersky.island.expel", "safety", gm ->
                Commands.literal("expel").requires(perm("aethersky.island.expel"))
                        .then(Commands.literal("all").executes(ctx -> expelAll(api, gm, ctx.getSource().getSender())))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> expelPlayer(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "visit", "visit <player>", "cmd.visit", "aethersky.island.visit", "social", gm ->
                Commands.literal("visit").requires(perm("aethersky.island.visit"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> visitIsland(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "setvisit", "setvisit", "cmd.setvisit", "aethersky.island.sethome", "social", gm ->
                Commands.literal("setvisit").requires(perm("aethersky.island.sethome"))
                        .executes(ctx -> setHome(api, gm, ctx.getSource().getSender(), "visit"))));

        handles.add(attach(registry, "visitors", "visitors", "cmd.visitors", "aethersky.island.visitors", "safety", gm ->
                Commands.literal("visitors").requires(perm("aethersky.island.visitors"))
                        .executes(ctx -> showVisitors(api, gm, ctx.getSource().getSender()))));

        handles.add(attach(registry, "coop", "coop <player|list|add>", "cmd.coop", "aethersky.island.coop", "team", gm ->
                Commands.literal("coop").requires(perm("aethersky.island.coop"))
                        .then(Commands.literal("list").executes(ctx -> listCoops(api, gm, ctx.getSource().getSender(), false)))
                        .then(Commands.literal("add")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                        .executes(ctx -> addCoop(api, gm, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player")))))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                .executes(ctx -> addCoop(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "uncoop", "uncoop <player>", "cmd.uncoop", "aethersky.island.coop", "team", gm ->
                Commands.literal("uncoop").requires(perm("aethersky.island.coop"))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(ctx -> removeCoop(api, gm, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"))))));

        handles.add(attach(registry, "coops", "coops", "cmd.coops", "aethersky.island.coop", "team", gm ->
                Commands.literal("coops").requires(perm("aethersky.island.coop"))
                        .executes(ctx -> listCoops(api, gm, ctx.getSource().getSender(), true))));

        handles.add(attach(registry, "lock", "lock", "cmd.lock", "aethersky.island.settings", "safety", gm ->
                Commands.literal("lock").requires(perm("aethersky.island.settings"))
                        .executes(ctx -> setLocked(api, gm, ctx.getSource().getSender(), true))));

        handles.add(attach(registry, "open", "open", "cmd.open", "aethersky.island.settings", "safety", gm ->
                Commands.literal("open").requires(perm("aethersky.island.settings"))
                        .executes(ctx -> setLocked(api, gm, ctx.getSource().getSender(), false))));

        handles.add(attach(registry, "info", "info", "cmd.info", "aethersky.island.info", "general", gm ->
                Commands.literal("info").requires(perm("aethersky.island.info"))
                        .executes(ctx -> showInfo(api, gm, ctx.getSource().getSender()))));

        CoreIslandPermissionCommands.installAll(registry, api, handles);

        handles.add(attach(registry, "help", "help [page] [category]", "cmd.help", null, "general", gm ->
                Commands.literal("help")
                        .executes(ctx -> renderHelp(api, gm, ctx.getSource().getSender(), 1, null))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1, 999))
                                .executes(ctx -> renderHelp(api, gm, ctx.getSource().getSender(),
                                        IntegerArgumentType.getInteger(ctx, "page"), null))
                                .then(Commands.argument("category", StringArgumentType.word())
                                        .executes(ctx -> renderHelp(api, gm, ctx.getSource().getSender(),
                                                IntegerArgumentType.getInteger(ctx, "page"),
                                                StringArgumentType.getString(ctx, "category")))))));

        return handles;
    }

    public static @Nullable AutoCloseable registerGameModeRoot(
            IslandCommandRegistry registry,
            AetherSkyProvider api,
            GameModeAddon gameMode
    ) {
        if (!gameMode.registerCorePlayerCommands()) {
            return null;
        }
        String label = gameMode.primaryCommand();
        if (label == null || label.isBlank()) {
            return null;
        }
        return registry.defineGameModeRoot(
                gameMode,
                () -> Commands.literal(label.trim())
                        .executes(ctx -> handleRootExecution(api, gameMode, ctx.getSource().getSender())),
                "AetherSky " + gameMode.gameModeId() + " island command",
                gameMode.commandAliases()
        );
    }

    public static int renderHelp(
            AetherSkyProvider api,
            GameModeAddon gameMode,
            CommandSender sender,
            int page,
            @Nullable String category
    ) {
        api.commandRegistry().commands().renderHelp(
                IslandCommandRegistryImpl.gameModeSlot(gameMode.gameModeId()), gameMode.primaryCommand(),
                sender, page, DEFAULT_HELP_PAGE_SIZE, category);
        return 1;
    }

    static AutoCloseable attach(
            IslandCommandRegistry registry,
            String literal,
            String usage,
            String descKey,
            @Nullable String perm,
            String category,
            java.util.function.Function<GameModeAddon, LiteralArgumentBuilder<CommandSourceStack>> factory
    ) {
        return registry.attachGameModeSubcommand(
                null,
                new SubcommandMeta(literal, usage, descKey, perm, category, "core"),
                factory
        );
    }

    private static int handleRootExecution(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        if (!(sender instanceof Player p)) {
            return renderHelp(api, gm, sender, 1, null);
        }
        Optional<Island> own = api.contextResolver().resolveForPlayer(p, gm.gameModeId());
        if (own.isPresent()) {
            if (api.ui().isAvailable()) {
                api.ui().openMainPanel(p, own.get(), gm);
            } else {
                api.teleports().teleportToIsland(p, own.get(), "default");
            }
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openCreateMenu(p, gm);
            return 1;
        }
        return createIsland(api, gm, sender, null);
    }

    private static int openPanel(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) {
            if (api.ui().isAvailable()) {
                api.ui().openCreateMenu(p, gm);
            }
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openMainPanel(p, isl.get(), gm);
            return 1;
        }
        return showInfo(api, gm, sender);
    }

    private static int openCreateMenu(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        if (api.spatial().getIslandByMember(p.getUniqueId(), gm.gameModeId()).isPresent()) {
            send(api, p, "island.already-has-island");
            return 0;
        }
        if (api.ui().isAvailable()) {
            api.ui().openCreateMenu(p, gm);
            return 1;
        }
        return createIsland(api, gm, sender, null);
    }

    private static int openResetMenu(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openResetMenu(p, isl.get(), gm);
            return 1;
        }
        return confirmOrRun(api, api.commandRegistry(), sender, gm.primaryCommand() + " reset",
                "command.confirm-reset", () -> resetIsland(api, gm, sender, null));
    }

    private static int createIsland(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, @Nullable String blueprint) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        api.lifecycle().createIsland(IslandCreateRequest.of(p.getUniqueId(), gm, blueprint))
                .whenComplete((res, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.create-failed", err);
                        return;
                    }
                    if (res.isFailure()) {
                        sendOperationFailure(api, p, res);
                        return;
                    }
                    Island created = res.value();
                    if (created != null) {
                        api.teleports().teleportToIsland(p, created, "default");
                    }
                });
        return 1;
    }

    private static int goHome(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String homeName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        api.teleports().teleportToIsland(p, own.get(), homeName);
        return 1;
    }

    private static int setHome(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String homeName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        Island island = own.get();
        if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            send(api, p, "player-cmd.home-outside");
            return 0;
        }
        api.geometry().setHome(island, homeName, IslandPoint.of(p.getLocation()), p.getUniqueId())
                .whenComplete((v, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.home-set-failed", err);
                    } else {
                        send(api, p, "player-cmd.home-updated", "home", homeName);
                    }
                });
        return 1;
    }

    private static int delHome(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String homeName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().deleteHome(own.get(), homeName).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.home-deleted" : "player-cmd.home-delete-failed"), "home", homeName));
        return 1;
    }

    private static int renameHome(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String oldName, String newName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().renameHome(own.get(), oldName, newName).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.home-renamed" : "player-cmd.home-rename-failed"), "old", oldName, "new", newName));
        return 1;
    }

    private static int listHomes(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean preferUi) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (preferUi && api.ui().isAvailable()) {
            api.ui().openHomesMenu(p, own.get());
            return 1;
        }
        var homes = own.get().geometry().homes();
        send(api, p, "player-cmd.homes-header", "count", homes.size());
        homes.forEach((k, pt) -> send(api, p, "player-cmd.homes-entry", "home", k, "world", pt.worldName(), "x", (int) pt.x(), "y", (int) pt.y(), "z", (int) pt.z()));
        return 1;
    }

    private static int resetHomes(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().resetHomesToDefault(own.get())
                .thenRun(() -> send(api, p, "player-cmd.homes-reset"));
        return 1;
    }

    private static int teleportSpawn(AetherSkyProvider api, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        api.teleports().teleportToSpawn(p).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                send(api, p, "player-cmd.spawn-teleported");
            }
        });
        return 1;
    }

    private static int resetIsland(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, @Nullable String blueprint) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (!own.get().owner().equals(p.getUniqueId()) && !api.isBypassing(p)) {
            send(api, p, "player-cmd.reset-owner-only");
            return 0;
        }
        api.lifecycle().resetIsland(IslandResetRequest.of(own.get(), p, blueprint))
                .whenComplete((res, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.reset-failed", err);
                    } else if (res.isFailure()) {
                        sendOperationFailure(api, p, res);
                    } else {
                        api.teleports().teleportToIsland(p, own.get(), "default");
                    }
                });
        return 1;
    }

    private static int deleteIsland(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (!own.get().owner().equals(p.getUniqueId()) && !api.isBypassing(p)) {
            send(api, p, "player-cmd.delete-owner-only");
            return 0;
        }
        api.lifecycle().deleteIsland(own.get()).whenComplete((res, err) -> {
            if (err != null) {
                sendOperationFailure(api, p, "player-cmd.delete-failed", err);
            } else if (res.isFailure()) {
                sendOperationFailure(api, p, res);
            } else {
                send(api, p, "player-cmd.deleted");
            }
        });
        return 1;
    }

    private static int setIslandName(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String name) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        var safe = SafeMiniMessage.parseAndValidate(SafeProfile.SAFE_USER, name, 1, 64, 256);
        if (!safe.isOk() || safe.text() == null) {
            send(api, p, "player-cmd.name-invalid");
            return 0;
        }
        api.geometry().setName(own.get(), safe.text().raw())
                .thenRun(() -> send(api, p, "player-cmd.name-updated"));
        return 1;
    }

    private static int setIslandDesc(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String desc) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        var safe = SafeMiniMessage.parseAndValidate(SafeProfile.SAFE_USER, desc, 0, 160, 512);
        if (!safe.isOk() || safe.text() == null) {
            send(api, p, "player-cmd.description-invalid");
            return 0;
        }
        api.geometry().setDescription(own.get(), safe.text().raw())
                .thenRun(() -> send(api, p, "player-cmd.description-updated"));
        return 1;
    }

    private static int openBiomeMenu(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openBiomeMenu(p, own.get());
        } else {
            send(api, p, "player-cmd.biome-usage", "root", gm.primaryCommand());
        }
        return 1;
    }

    private static int setBiome(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String rawBiome) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        NamespacedKey key = NamespacedKey.fromString(rawBiome.trim().toLowerCase(Locale.ROOT));
        Biome biome = key != null ? RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key) : null;
        if (biome == null) {
            send(api, p, "player-cmd.biome-unknown", "biome", rawBiome);
            return 0;
        }
        api.geometry().setBiome(own.get(), biome, World.Environment.NORMAL, p.getUniqueId())
                .thenRun(() -> send(api, p, "player-cmd.biome-updated", "biome", key.value()));
        return 1;
    }

    private static int openOrShowRadius(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        return api.ui().isAvailable() ? openRadiusMenu(api, gm, sender) : showRadiusInfo(api, gm, sender);
    }

    private static int openRadiusMenu(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openRadiusMenu(p, own.get());
            return 1;
        }
        return showRadiusInfo(api, gm, sender);
    }

    private static int showRadiusInfo(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        RadiusBounds b = api.geometry().radiusBounds(own.get());
        int cur = own.get().geometry().protectionRadius();
        send(api, p, "player-cmd.radius-info", "radius", cur, "min", b.min(), "max", b.max());
        return 1;
    }

    private static int setRadius(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, int size) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_BORDER);
        if (own.isEmpty()) return 0;
        RadiusBounds b = api.geometry().radiusBounds(own.get());
        if (!b.contains(size)) {
            send(api, p, "player-cmd.radius-invalid", "min", b.min(), "max", b.max());
            return 0;
        }
        api.geometry().setProtectionRadius(own.get(), size, p.getUniqueId())
                .thenRun(() -> send(api, p, "player-cmd.radius-updated", "radius", size));
        return 1;
    }

    private static int openBorderMenu(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openBorderMenu(p, own.get());
        } else {
            send(api, p, "player-cmd.border-usage", "root", gm.primaryCommand());
        }
        return 1;
    }

    private static int setBorder(AetherSkyProvider api, CommandSender sender, String colorStr) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        BorderColor color;
        try {
            color = BorderColor.valueOf(colorStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            send(api, p, "player-cmd.border-invalid", "color", colorStr);
            return 0;
        }
        var meta = api.players().meta(p.getUniqueId());
        meta.set(PlayerMetaKeys.BORDER_COLOR, color == BorderColor.OFF ? BorderColor.BLUE : color);
        meta.set(PlayerMetaKeys.BORDER_ENABLED, color != BorderColor.OFF);
        api.spatial().getIslandAt(p.getLocation()).ifPresent(isl -> {
            if (color == BorderColor.OFF) {
                api.visuals().borders().clearBorder(p);
            } else {
                api.visuals().borders().applyBorder(p, isl, color);
            }
        });
        send(api, p, "player-cmd.border-updated", "color", label(api, p, "border-color", color));
        return 1;
    }

    private static int setLocale(AetherSkyProvider api, CommandSender sender, String rawLocale) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        String target = "reset".equalsIgnoreCase(rawLocale) || "auto".equalsIgnoreCase(rawLocale) ? null : rawLocale;
        if (target != null && Locale.forLanguageTag(target.replace('_', '-')).getLanguage().isEmpty()) {
            send(api, p, "player-cmd.locale-invalid", "locale", target);
            return 0;
        }
        api.players().updateLocale(p.getUniqueId(), target)
                .thenRun(() -> send(api, p, (target == null ? "player-cmd.locale-auto" : "player-cmd.locale-updated"), "locale", target));
        return 1;
    }

    private static int listMembers(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean preferUi) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (preferUi && api.ui().isAvailable()) {
            api.ui().openMembersMenu(p, own.get());
            return 1;
        }
        Island isl = own.get();
        send(api, p, "player-cmd.team-header", "count", 1 + isl.membership().members().size(), "owner", api.players().resolveName(isl.owner()));
        for (IslandMember m : isl.membership().members()) {
            String role = m.roleId() != null
                    ? isl.membership().role(m.roleId()).map(IslandRole::name).orElse("member")
                    : "member";
            send(api, p, "player-cmd.team-entry", "player", api.players().resolveName(m.playerId()), "role", role);
        }
        return 1;
    }

    private static int invitePlayer(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.INVITE_MEMBER);
        if (own.isEmpty()) return 0;
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        OperationResult<IslandInvite> res = api.invites().sendInvite(
                own.get(), p.getUniqueId(), target.getUniqueId(), Duration.ofSeconds(60));
        if (res.isFailure()) {
            sendOperationFailure(api, p, res);
            return 0;
        }
        send(api, p, "player-cmd.invite-sent", "player", target.getName());
        send(api, target, "player-cmd.invite-received", "player", p.getName(), "root", gm.primaryCommand());
        return 1;
    }

    private static int acceptInvite(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        api.invites().acceptInvite(p.getUniqueId(), gm.gameModeId()).whenComplete((res, err) -> {
            if (err != null) {
                sendOperationFailure(api, p, "player-cmd.invite-accept-failed", err);
            } else if (res.isFailure()) {
                sendOperationFailure(api, p, res);
            } else if (res.value() != null) {
                send(api, p, "player-cmd.invite-accepted");
                api.teleports().teleportToIsland(p, res.value(), "default");
            }
        });
        return 1;
    }

    private static int declineInvite(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        boolean ok = api.invites().declineInvite(p.getUniqueId(), gm.gameModeId());
        send(api, p, (ok ? "player-cmd.invite-declined" : "player-cmd.invite-none"));
        return ok ? 1 : 0;
    }

    private static int cancelInvite(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.INVITE_MEMBER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        boolean ok = api.invites().cancelInvite(own.get().id(), tid.get());
        send(api, p, (ok ? "player-cmd.invite-revoked" : "player-cmd.invite-not-found"), "player", targetName);
        return ok ? 1 : 0;
    }

    private static int leaveIsland(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (own.get().owner().equals(p.getUniqueId())) {
            send(api, p, "player-cmd.leave-owner");
            return 0;
        }
        api.membership().removeMember(own.get(), p.getUniqueId(), false)
                .thenRun(() -> send(api, p, "player-cmd.left"));
        return 1;
    }

    private static int kickMember(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty() || own.get().membership().member(tid.get()).isEmpty()) {
            send(api, p, "player-cmd.member-not-found");
            return 0;
        }
        api.membership().removeMember(own.get(), tid.get(), true)
                .thenRun(() -> send(api, p, "player-cmd.member-kicked", "player", targetName));
        return 1;
    }

    private static int transferOwner(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty() || !own.get().owner().equals(p.getUniqueId())) {
            send(api, p, "player-cmd.transfer-owner-only");
            return 0;
        }
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty() || own.get().membership().member(tid.get()).isEmpty()) {
            send(api, p, "player-cmd.transfer-member-only");
            return 0;
        }
        api.membership().transferOwner(own.get(), tid.get())
                .thenRun(() -> send(api, p, "player-cmd.transferred", "player", targetName));
        return 1;
    }

    private static int banPlayer(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.BAN_PLAYER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        api.membership().banPlayer(own.get(), tid.get())
                .thenRun(() -> send(api, p, "player-cmd.banned", "player", targetName));
        return 1;
    }

    private static int unbanPlayer(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.BAN_PLAYER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        api.membership().unbanPlayer(own.get(), tid.get())
                .thenRun(() -> send(api, p, "player-cmd.unbanned", "player", targetName));
        return 1;
    }

    private static int listBans(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean preferUi) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (preferUi && api.ui().isAvailable()) {
            api.ui().openBansMenu(p, own.get());
            return 1;
        }
        var banned = own.get().membership().banned();
        send(api, p, "player-cmd.bans-header", "count", banned.size());
        for (UUID uid : banned) {
            send(api, p, "player-cmd.player-entry", "player", api.players().resolveName(uid));
        }
        return 1;
    }

    private static int expelAll(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        api.membership().evacuateVisitors(own.get())
                .thenAccept(count -> send(api, p, "player-cmd.expelled-all", "count", count));
        return 1;
    }

    private static int expelPlayer(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        api.membership().expelPlayer(own.get(), target.getUniqueId()).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.visitor-expelled" : "player-cmd.visitor-not-found"), "player", target.getName()));
        return 1;
    }

    private static int visitIsland(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String ownerName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<UUID> tid = api.players().resolveUuid(ownerName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", ownerName));
            return 0;
        }
        Optional<Island> target = api.spatial().getIslandByMember(tid.get(), gm.gameModeId());
        if (target.isEmpty()) {
            send(api, p, "player-cmd.visit-island-missing", "player", ownerName);
            return 0;
        }
        String homeKey = target.get().geometry().home("visit").isPresent() ? "visit" : "default";
        api.teleports().teleportToIsland(p, target.get(), homeKey);
        return 1;
    }

    private static int showVisitors(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openVisitorsMenu(p, own.get());
            return 1;
        }
        List<? extends Player> visitors = Bukkit.getOnlinePlayers().stream()
                .filter(op -> !own.get().membership().isTrusted(op.getUniqueId()))
                .filter(op -> api.spatial().getIslandAt(op.getLocation()).map(h -> h.id().equals(own.get().id())).orElse(false))
                .toList();
        send(api, p, "player-cmd.visitors-header", "count", visitors.size());
        for (Player v : visitors) {
            send(api, p, "player-cmd.player-entry", "player", v.getName());
        }
        return 1;
    }

    private static int addCoop(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.INVITE_MEMBER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        api.coops().addCoop(own.get(), tid.get(), p.getUniqueId(), CoopGrantOptions.DEFAULTS)
                .whenComplete((coop, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.coop-failed", err);
                    } else {
                        send(api, p, "player-cmd.coop-granted", "player", targetName);
                    }
                });
        return 1;
    }

    private static int removeCoop(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String targetName) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(targetName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        api.coops().removeCoop(own.get(), tid.get()).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.coop-revoked" : "player-cmd.coop-not-found"), "player", targetName));
        return 1;
    }

    private static int listCoops(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean preferUi) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (preferUi && api.ui().isAvailable()) {
            api.ui().openCoopsMenu(p, own.get());
            return 1;
        }
        var coops = own.get().membership().coops();
        send(api, p, "player-cmd.coops-header", "count", coops.size());
        for (IslandCoop c : coops) {
            send(api, p, "player-cmd.player-entry", "player", api.players().resolveName(c.playerId()));
        }
        return 1;
    }

    private static int setLocked(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean locked) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.islandPermissions().setSetting(own.get(), BuiltInSettings.VISITOR_ALLOW, !locked)
                .thenRun(() -> send(api, p, (locked ? "player-cmd.locked" : "player-cmd.opened")));
        return 1;
    }

    private static int showInfo(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> own = api.spatial().getIslandAt(p.getLocation())
                .or(() -> api.contextResolver().resolveForPlayer(p, gm.gameModeId()));
        if (own.isEmpty()) {
            api.messages().send(p, "island.no-island");
            return 0;
        }
        Island isl = own.get();
        send(api, p, "player-cmd.island-info", "id", isl.id().toString().substring(0, 8), "mode", isl.gameModeId(), "owner", api.players().resolveName(isl.owner()), "members", isl.membership().members().size(), "coops", isl.membership().coops().size(), "radius", isl.geometry().protectionRadius(), "max", isl.geometry().maxRadius());
        return 1;
    }

    static @Nullable Player requirePlayer(AetherSkyProvider api, CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        api.messages().send(sender, "error.player-only");
        return null;
    }

    static Optional<Island> resolveMemberIsland(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = api.contextResolver().resolveForPlayer(p, gm.gameModeId());
        if (own.isEmpty()) {
            api.messages().send(p, "island.no-island");
        }
        return own;
    }

    static Optional<Island> requirePermittedIsland(
            AetherSkyProvider api,
            GameModeAddon gm,
            Player p,
            IslandPermission perm
    ) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) {
            return Optional.empty();
        }
        if (!own.get().owner().equals(p.getUniqueId())
                && !api.isBypassing(p)
                && !own.get().permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.ADMIN_OVERRIDE)
                && !own.get().permissions().hasPermission(p.getUniqueId(), perm)) {
            send(api, p, "error.no-permission", "permission", perm.key().getKey());
            return Optional.empty();
        }
        return own;
    }

    static java.util.function.Predicate<CommandSourceStack> perm(String node) {
        return src -> src.getSender().hasPermission(node);
    }

    private static int confirmOrRun(
            AetherSkyProvider api,
            IslandCommandRegistry registry,
            CommandSender sender,
            String fullInput,
            String messageKey,
            Runnable action
    ) {
        if (requirePlayer(api, sender) == null) {
            return 0;
        }
        registry.commands().confirmOrPrompt(sender, fullInput, 15, true, messageKey, action);
        return 1;
    }

    static void send(AetherSkyProvider api, CommandSender sender, String key, Object... args) {
        api.messages().sendArgs(sender, key, args);
    }

    static Component label(AetherSkyProvider api, Player player, String group, Enum<?> value) {
        var messages = api.messages();
        return messages.render(messages.resolveLocale(player),
                "player-cmd.label." + group + "." + value.name().toLowerCase(Locale.ROOT));
    }

    static void sendOperationFailure(AetherSkyProvider api, Player player, String fallbackKey, Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause instanceof IslandOperationException operation) {
            sendOperationFailure(api, player, operation.result());
            return;
        }
        send(api, player, fallbackKey);
    }

    private static void sendOperationFailure(AetherSkyProvider api, Player p, OperationResult<?> res) {
        if (res.customReason() != null) {
            p.sendMessage(res.customReason());
        } else if (res.errorMessageKey() != null
                && api.messages().hasKey(api.messages().resolveLocale(p), res.errorMessageKey())) {
            api.messages().send(p, res.errorMessageKey(), TagArgs.fromMap(res.params()));
        } else {
            String code = res.errorCode() != null ? res.errorCode().asString() : "aethersky:failed";
            send(api, p, "error.operation-failed", "error", code);
        }
    }
}
