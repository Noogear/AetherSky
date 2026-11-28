package com.aether.sky.core.command;

import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.visual.IslandVisualManager;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.aether.sky.core.command.CoreAdminCommands.localeOf;
import static com.aether.sky.core.command.CoreAdminCommands.requirePlayer;
import static com.aether.sky.core.command.CoreAdminCommands.resolveIslandByPlayer;
import static com.aether.sky.core.command.CoreAdminCommands.resolvePlayerUuid;
import static com.aether.sky.core.command.CoreAdminCommands.runAsync;

/**
 * Extended administrative subcommands covering visuals (hologram/npc), island social/permission
 * delegation, protection rules inspection, permission/setting registries, server presets,
 * and player profile management.
 */
final class CoreAdminExtendedCommands {

    private CoreAdminExtendedCommands() {
    }

    static void attachAll(
            LiteralArgumentBuilder<CommandSourceStack> root,
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        SuggestionProvider<CommandSourceStack> permSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (IslandPermission p : core.permissions().allPermissions()) {
                if (p.key().getKey().startsWith(rem)) {
                    b.suggest(p.key().getKey());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> stateSuggestions = (c, b) -> {
            for (String s : List.of("allow", "deny", "inherit")) {
                b.suggest(s);
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> presetSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (PermissionTemplate tpl : core.templates().listPresets()) {
                if (tpl.key().toLowerCase(Locale.ROOT).startsWith(rem)) {
                    b.suggest(tpl.key());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> flagSuggestions = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (IslandPermission p : core.permissions().allPermissions()) {
                if (p.key().getKey().startsWith(rem)) b.suggest(p.key().getKey());
            }
            for (IslandSetting s : core.permissions().allSettings()) {
                if (s.key().getKey().startsWith(rem)) b.suggest(s.key().getKey());
            }
            return b.buildFuture();
        };

        root
                .then(buildHologramBranch(core, onlinePlayers))
                .then(buildNpcBranch(core, onlinePlayers))
                .then(Commands.literal("ban")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> adminBan(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"), true)))))
                .then(Commands.literal("unban")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> adminBan(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"), false)))))
                .then(buildRoleBranch(core, onlinePlayers, permSuggestions, stateSuggestions))
                .then(Commands.literal("guest")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.literal("set")
                                        .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSuggestions)
                                                .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                        .executes(ctx -> adminGuestSet(core, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "permission"),
                                                                StringArgumentType.getString(ctx, "state"))))))))
                .then(Commands.literal("member")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.literal("set")
                                        .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                                .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSuggestions)
                                                        .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                                .executes(ctx -> adminMemberSet(core, ctx.getSource().getSender(),
                                                                        StringArgumentType.getString(ctx, "player"),
                                                                        StringArgumentType.getString(ctx, "target"),
                                                                        StringArgumentType.getString(ctx, "permission"),
                                                                        StringArgumentType.getString(ctx, "state")))))))))
                .then(buildCoopBranch(core, onlinePlayers))
                .then(buildWarpBranch(core, onlinePlayers))
                .then(buildHomeBranch(core, onlinePlayers))
                .then(buildMetaBranch(core, onlinePlayers))
                .then(buildRulesBranch(core))
                .then(buildPermsBranch(core))
                .then(buildSettingsListBranch(core))
                .then(buildPresetBranch(core, presetSuggestions, flagSuggestions, stateSuggestions))
                .then(buildPlayerBranch(core, onlinePlayers));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildHologramBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("hologram")
                .then(Commands.literal("list")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> holoList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("create")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(ctx -> holoCreate(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "text"))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> holoRemove(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("clear")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> holoClear(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildNpcBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("npc")
                .then(Commands.literal("list")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> npcList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> npcSpawn(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name"), null, null))
                                        .then(Commands.argument("skin", StringArgumentType.word())
                                                .executes(ctx -> npcSpawn(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "skin"), null))
                                                .then(Commands.argument("command", StringArgumentType.greedyString())
                                                        .executes(ctx -> npcSpawn(core, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                StringArgumentType.getString(ctx, "skin"),
                                                                StringArgumentType.getString(ctx, "command"))))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> npcRemove(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("clear")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> npcClear(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRoleBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers,
            SuggestionProvider<CommandSourceStack> permSuggestions,
            SuggestionProvider<CommandSourceStack> stateSuggestions
    ) {
        return Commands.literal("role")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("list").executes(ctx -> adminRoleList(core, ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "player"))))
                        .then(Commands.literal("create")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("priority", IntegerArgumentType.integer(0, 1000))
                                                .executes(ctx -> adminRoleCreate(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        IntegerArgumentType.getInteger(ctx, "priority"))))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> adminRoleDelete(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("assign")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .then(Commands.argument("role", StringArgumentType.word())
                                                .executes(ctx -> adminRoleAssign(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "target"),
                                                        StringArgumentType.getString(ctx, "role"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSuggestions)
                                                .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                        .executes(ctx -> adminRoleSet(core, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "role"),
                                                                StringArgumentType.getString(ctx, "permission"),
                                                                StringArgumentType.getString(ctx, "state"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildCoopBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("coop")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("list").executes(ctx -> adminCoopList(core, ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "player"))))
                        .then(Commands.literal("add")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> adminCoopAdd(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"), null))
                                        .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 43200))
                                                .executes(ctx -> adminCoopAdd(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "target"),
                                                        IntegerArgumentType.getInteger(ctx, "minutes"))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .executes(ctx -> adminCoopRemove(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "target"))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildWarpBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("warp")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("list").executes(ctx -> adminWarpList(core, ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "player"))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> adminWarpDelete(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name"))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildHomeBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("home")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("list").executes(ctx -> adminHomeList(core, ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "player"))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> adminHomeSet(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> adminHomeDelete(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "name"))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildMetaBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("meta")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("list").executes(ctx -> adminMetaList(core, ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "player"))))
                        .then(Commands.literal("get")
                                .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                        .executes(ctx -> adminMetaGet(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                ctx.getArgument("key", NamespacedKey.class)))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                        .then(Commands.argument("value", StringArgumentType.greedyString())
                                                .executes(ctx -> adminMetaSet(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        ctx.getArgument("key", NamespacedKey.class),
                                                        StringArgumentType.getString(ctx, "value"))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                        .executes(ctx -> adminMetaRemove(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                ctx.getArgument("key", NamespacedKey.class))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRulesBranch(AetherSkyCore core) {
        return Commands.literal("rules")
                .then(Commands.literal("list")
                        .executes(ctx -> rulesList(core, ctx.getSource().getSender(), "interact", 1))
                        .then(Commands.argument("type", StringArgumentType.word())
                                .executes(ctx -> rulesList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "type"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1, 500))
                                        .executes(ctx -> rulesList(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "type"),
                                                IntegerArgumentType.getInteger(ctx, "page"))))))
                .then(Commands.literal("check")
                        .then(Commands.argument("material", StringArgumentType.word())
                                .executes(ctx -> rulesCheck(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "material")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPermsBranch(AetherSkyCore core) {
        return Commands.literal("perms")
                .executes(ctx -> permsList(core, ctx.getSource().getSender(), null))
                .then(Commands.literal("list")
                        .executes(ctx -> permsList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .executes(ctx -> permsList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "group")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildSettingsListBranch(AetherSkyCore core) {
        return Commands.literal("settings")
                .executes(ctx -> settingsList(core, ctx.getSource().getSender(), null))
                .then(Commands.literal("list")
                        .executes(ctx -> settingsList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .executes(ctx -> settingsList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "group")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPresetBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> presetSuggestions,
            SuggestionProvider<CommandSourceStack> flagSuggestions,
            SuggestionProvider<CommandSourceStack> stateSuggestions
    ) {
        return Commands.literal("preset")
                .then(Commands.literal("list").executes(ctx -> presetList(core, ctx.getSource().getSender())))
                .then(Commands.literal("reload").executes(ctx -> presetReload(core, ctx.getSource().getSender())))
                .then(Commands.literal("create")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                .then(Commands.argument("scope", StringArgumentType.word())
                                        .executes(ctx -> presetCreate(core, ctx.getSource().getSender(),
                                                extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                StringArgumentType.getString(ctx, "scope"), null))
                                        .then(Commands.argument("displayName", StringArgumentType.greedyString())
                                                .executes(ctx -> presetCreate(core, ctx.getSource().getSender(),
                                                        extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                        StringArgumentType.getString(ctx, "scope"),
                                                        StringArgumentType.getString(ctx, "displayName")))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey()).suggests(presetSuggestions)
                                .then(Commands.argument("flag", StringArgumentType.word()).suggests(flagSuggestions)
                                        .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                .executes(ctx -> presetSet(core, ctx.getSource().getSender(),
                                                        extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                        StringArgumentType.getString(ctx, "flag"),
                                                        StringArgumentType.getString(ctx, "state")))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey()).suggests(presetSuggestions)
                                .executes(ctx -> presetDelete(core, ctx.getSource().getSender(),
                                        extractKey(ctx.getArgument("key", NamespacedKey.class))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildPlayerBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("player")
                .then(Commands.literal("info")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> playerInfo(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("border")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("color", StringArgumentType.word())
                                        .executes(ctx -> playerBorder(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "color"))))))
                .then(Commands.literal("fly")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(ctx -> playerFly(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                BoolArgumentType.getBool(ctx, "enabled"))))))
                .then(Commands.literal("ui")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("mode", StringArgumentType.word())
                                        .executes(ctx -> playerUi(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "mode"))))))
                .then(Commands.literal("lang")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("locale", StringArgumentType.word())
                                        .executes(ctx -> playerLang(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "locale"))))));
    }

    // ==================== Implementations ====================

    private static int holoList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        var list = core.islandVisuals().listHolograms(isl.get());
        core.messages().send(sender, loc, "admin.hologram-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (var h : list) {
            core.messages().send(sender, loc, "admin.hologram-list-entry",
                    Placeholder.unparsed("id", h.id().substring(0, Math.min(8, h.id().length()))),
                    Placeholder.unparsed("world", h.world()),
                    Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", h.x())),
                    Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", h.y())),
                    Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", h.z())),
                    Placeholder.unparsed("text", String.join(" | ", h.lines())));
        }
        return 1;
    }

    private static int holoCreate(AetherSkyCore core, CommandSender sender, String playerName, String rawText) {
        Player p = requirePlayer(core, sender);
        Optional<Island> isl = p != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (p == null || isl.isEmpty()) return 1;
        List<String> lines = List.of(rawText.split("\\|"));
        try {
            var created = core.islandVisuals().addHologram(isl.get(), IslandPoint.of(p.getLocation()), lines, -1);
            core.messages().send(p, "admin.hologram-created",
                    Placeholder.unparsed("id", created.id().substring(0, 8)),
                    Placeholder.unparsed("player", playerName));
        } catch (Throwable ex) {
            core.messages().send(p, "admin.action-failed", Placeholder.unparsed("error", String.valueOf(ex.getMessage())));
        }
        return 1;
    }

    private static int holoRemove(AetherSkyCore core, CommandSender sender, String playerName, String id) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        if (core.islandVisuals().removeHologram(isl.get(), id)) {
            core.messages().send(sender, localeOf(sender), "admin.hologram-removed", Placeholder.unparsed("id", id));
        } else {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Hologram not found"));
        }
        return 1;
    }

    private static int holoClear(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            core.islandVisuals().clearHolograms(isl);
            core.messages().send(sender, localeOf(sender), "admin.hologram-cleared", Placeholder.unparsed("player", playerName));
        });
        return 1;
    }

    private static int npcList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        var list = core.islandVisuals().listNpcs(isl.get());
        core.messages().send(sender, loc, "admin.npc-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (var n : list) {
            core.messages().send(sender, loc, "admin.npc-list-entry",
                    Placeholder.unparsed("id", n.id().substring(0, Math.min(8, n.id().length()))),
                    Placeholder.unparsed("name", n.displayName()),
                    Placeholder.unparsed("command", n.command() != null ? n.command() : "-"));
        }
        return 1;
    }

    private static int npcSpawn(AetherSkyCore core, CommandSender sender, String playerName, String name,
                                @Nullable String skin, @Nullable String command) {
        Player p = requirePlayer(core, sender);
        Optional<Island> isl = p != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (p == null || isl.isEmpty()) return 1;
        try {
            String effectiveSkin = "-".equals(skin) ? null : skin;
            var npc = core.islandVisuals().spawnNpc(isl.get(), IslandPoint.of(p.getLocation()), name, effectiveSkin, command, -1);
            core.messages().send(p, "admin.npc-spawned",
                    Placeholder.unparsed("id", npc.id().substring(0, 8)),
                    Placeholder.unparsed("player", playerName));
        } catch (Throwable ex) {
            core.messages().send(p, "admin.action-failed", Placeholder.unparsed("error", String.valueOf(ex.getMessage())));
        }
        return 1;
    }

    private static int npcRemove(AetherSkyCore core, CommandSender sender, String playerName, String id) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        if (core.islandVisuals().removeNpc(isl.get(), id)) {
            core.messages().send(sender, localeOf(sender), "admin.npc-removed", Placeholder.unparsed("id", id));
        } else {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "NPC not found"));
        }
        return 1;
    }

    private static int npcClear(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            core.islandVisuals().clearNpcs(isl);
            core.messages().send(sender, localeOf(sender), "admin.npc-cleared", Placeholder.unparsed("player", playerName));
        });
        return 1;
    }

    private static int adminBan(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName, boolean ban) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        runAsync(core, sender, localeOf(sender),
                ban ? core.islands().banPlayer(isl.get(), targetId) : core.islands().unbanPlayer(isl.get(), targetId),
                ban ? "admin.banned" : "admin.unbanned",
                Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("player", islandPlayer));
        return 1;
    }

    private static int adminRoleList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            var roles = isl.membership().roles();
            core.messages().send(sender, loc, "admin.role-list-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(roles.size())));
            for (IslandRole r : roles) {
                core.messages().send(sender, loc, "admin.role-list-entry",
                        Placeholder.unparsed("role", r.name()),
                        Placeholder.unparsed("priority", String.valueOf(r.priority())));
            }
        });
        return 1;
    }

    private static int adminRoleCreate(AetherSkyCore core, CommandSender sender, String playerName, String name, int priority) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().createRole(isl, name, priority),
                        "admin.role-created", Placeholder.unparsed("role", name), Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminRoleDelete(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(name);
        if (role.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Unknown role: " + name));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islands().deleteRole(isl.get(), role.get().id()),
                "admin.role-deleted", Placeholder.unparsed("role", name), Placeholder.unparsed("player", playerName));
        return 1;
    }

    private static int adminRoleAssign(AetherSkyCore core, CommandSender sender, String playerName, String targetName, String roleName) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        if (role.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Unknown role: " + roleName));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islands().assignRole(isl.get(), targetId, role.get().id()),
                "admin.role-assigned", Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("role", roleName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    private static int adminRoleSet(AetherSkyCore core, CommandSender sender, String playerName, String roleName,
                                    String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (role.isEmpty() || perm.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Unknown role or permission"));
            return 1;
        }
        TriState state = parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islands().setRolePermission(isl.get(), role.get().id(), perm.get(), state),
                "admin.role-perm-updated", Placeholder.unparsed("role", roleName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    private static int adminGuestSet(AetherSkyCore core, CommandSender sender, String playerName, String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || perm.isEmpty()) {
            if (isl.isPresent()) {
                core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Unknown permission"));
            }
            return 1;
        }
        TriState state = parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islands().setGuestPermission(isl.get(), perm.get(), state),
                "admin.guest-perm-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    private static int adminMemberSet(AetherSkyCore core, CommandSender sender, String playerName, String targetName,
                                      String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || targetId == null || perm.isEmpty()) return 1;
        TriState state = parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islands().setMemberOverride(isl.get(), targetId, perm.get(), state),
                "admin.member-perm-updated", Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    private static int adminCoopList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            var coops = isl.membership().coops();
            core.messages().send(sender, loc, "admin.coop-list-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(coops.size())));
            for (IslandCoop c : coops) {
                String tpl = c.templateId() != null
                        ? core.templates().getTemplate(c.templateId()).map(PermissionTemplate::key).orElse("-")
                        : "-";
                core.messages().send(sender, loc, "admin.coop-list-entry",
                        Placeholder.unparsed("target", core.players().resolveName(c.playerId())),
                        Placeholder.unparsed("tpl", tpl));
            }
        });
        return 1;
    }

    private static int adminCoopAdd(AetherSkyCore core, CommandSender sender, String playerName, String targetName,
                                    @Nullable Integer minutes) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        UUID granter = sender instanceof Player p ? p.getUniqueId() : isl.get().owner();
        CoopGrantOptions opts = new CoopGrantOptions(null, minutes != null ? Duration.ofMinutes(minutes) : null, null, null, null);
        runAsync(core, sender, localeOf(sender), core.islands().addCoop(isl.get(), targetId, granter, opts),
                "admin.coop-added", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    private static int adminCoopRemove(AetherSkyCore core, CommandSender sender, String playerName, String targetName) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        runAsync(core, sender, localeOf(sender), core.islands().removeCoop(isl.get(), targetId),
                "admin.coop-removed", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    private static int adminWarpList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            var warps = core.islands().getWarps(isl);
            core.messages().send(sender, loc, "admin.warp-list-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(warps.size())));
            for (IslandWarp w : warps) {
                core.messages().send(sender, loc, "admin.warp-list-entry",
                        Placeholder.unparsed("warp", w.name()),
                        Placeholder.unparsed("visibility", w.isPublic() ? "public" : "private"));
            }
        });
        return 1;
    }

    private static int adminWarpDelete(AetherSkyCore core, CommandSender sender, String playerName, String warpName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().deleteWarp(isl, warpName),
                        "admin.warp-deleted", Placeholder.unparsed("warp", warpName), Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminHomeList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            var homes = isl.geometry().homes();
            core.messages().send(sender, loc, "admin.home-list-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(homes.size())));
            for (var e : homes.entrySet()) {
                IslandPoint pt = e.getValue();
                core.messages().send(sender, loc, "admin.home-list-entry",
                        Placeholder.unparsed("home", e.getKey()),
                        Placeholder.unparsed("world", pt.worldName()),
                        Placeholder.unparsed("x", String.valueOf((int) Math.floor(pt.x()))),
                        Placeholder.unparsed("y", String.valueOf((int) Math.floor(pt.y()))),
                        Placeholder.unparsed("z", String.valueOf((int) Math.floor(pt.z()))));
            }
        });
        return 1;
    }

    private static int adminHomeSet(AetherSkyCore core, CommandSender sender, String playerName, String homeName) {
        Player p = requirePlayer(core, sender);
        Optional<Island> isl = p != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (p == null || isl.isEmpty()) return 1;
        runAsync(core, p, p.locale(), core.islands().setHome(isl.get(), homeName, IslandPoint.of(p.getLocation())),
                "admin.home-set", Placeholder.unparsed("home", homeName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    private static int adminHomeDelete(AetherSkyCore core, CommandSender sender, String playerName, String homeName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islands().deleteHome(isl, homeName),
                        "admin.home-deleted", Placeholder.unparsed("home", homeName), Placeholder.unparsed("player", playerName)));
        return 1;
    }

    private static int adminMetaList(AetherSkyCore core, CommandSender sender, String playerName) {
        Locale loc = localeOf(sender);
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            var keys = isl.meta().keys();
            core.messages().send(sender, loc, "admin.meta-list-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(keys.size())));
            for (NamespacedKey k : keys) {
                String val = isl.meta().get(IslandMetaKey.ofString(k)).map(String::valueOf)
                        .orElseGet(() -> isl.meta().get(IslandMetaKey.ofBoolean(k)).map(String::valueOf)
                                .orElseGet(() -> isl.meta().get(IslandMetaKey.ofLong(k)).map(String::valueOf).orElse("<raw>")));
                core.messages().send(sender, loc, "admin.meta-list-entry",
                        Placeholder.unparsed("key", k.asString()),
                        Placeholder.unparsed("value", val));
            }
        });
        return 1;
    }

    private static int adminMetaGet(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            String val = isl.meta().get(IslandMetaKey.ofString(key)).orElse("-");
            core.messages().send(sender, localeOf(sender), "admin.meta-get",
                    Placeholder.unparsed("key", key.asString()),
                    Placeholder.unparsed("value", val));
        });
        return 1;
    }

    private static int adminMetaSet(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key, String value) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            isl.meta().set(IslandMetaKey.ofString(key), value);
            core.messages().send(sender, localeOf(sender), "admin.meta-set",
                    Placeholder.unparsed("key", key.asString()),
                    Placeholder.unparsed("value", value));
        });
        return 1;
    }

    private static int adminMetaRemove(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            isl.meta().remove(IslandMetaKey.ofString(key));
            core.messages().send(sender, localeOf(sender), "admin.meta-removed", Placeholder.unparsed("key", key.asString()));
        });
        return 1;
    }

    private static int rulesList(AetherSkyCore core, CommandSender sender, String type, int page) {
        Locale loc = localeOf(sender);
        boolean isProj = "projectile".equalsIgnoreCase(type) || "proj".equalsIgnoreCase(type);
        Map<Material, IslandPermission> snap = isProj
                ? core.protectionRules().projectileSnapshot()
                : core.protectionRules().interactSnapshot();
        List<Map.Entry<Material, IslandPermission>> entries = new ArrayList<>(snap.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        int pageSize = 15;
        int totalPages = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        int p = Math.max(1, Math.min(page, totalPages));
        core.messages().send(sender, loc, "admin.rules-header",
                Placeholder.unparsed("type", isProj ? "projectile" : "interact"),
                Placeholder.unparsed("count", String.valueOf(entries.size())),
                Placeholder.unparsed("page", String.valueOf(p)),
                Placeholder.unparsed("pages", String.valueOf(totalPages)));
        int start = (p - 1) * pageSize;
        int end = Math.min(entries.size(), start + pageSize);
        for (int i = start; i < end; i++) {
            var e = entries.get(i);
            core.messages().send(sender, loc, "admin.rules-entry",
                    Placeholder.unparsed("material", e.getKey().name()),
                    Placeholder.unparsed("perm", e.getValue().key().asString()));
        }
        return 1;
    }

    private static int rulesCheck(AetherSkyCore core, CommandSender sender, String rawMat) {
        Locale loc = localeOf(sender);
        Material mat = Material.matchMaterial(rawMat.trim());
        if (mat == null) {
            core.messages().send(sender, loc, "admin.action-failed", Placeholder.unparsed("error", "Unknown material: " + rawMat));
            return 1;
        }
        IslandPermission inter = core.protectionRules().resolveInteract(mat);
        IslandPermission proj = core.protectionRules().resolveProjectileHit(mat);
        core.messages().send(sender, loc, "admin.rules-check",
                Placeholder.unparsed("material", mat.name()),
                Placeholder.unparsed("interact", inter != null ? inter.key().asString() : "none"),
                Placeholder.unparsed("projectile", proj != null ? proj.key().asString() : "none"));
        return 1;
    }

    private static int permsList(AetherSkyCore core, CommandSender sender, @Nullable String groupFilter) {
        Locale loc = localeOf(sender);
        List<IslandPermission> list = new ArrayList<>();
        for (IslandPermission p : core.permissions().allPermissions()) {
            if (groupFilter == null || p.group().id().getKey().equalsIgnoreCase(groupFilter)) {
                list.add(p);
            }
        }
        core.messages().send(sender, loc, "admin.perms-header",
                Placeholder.unparsed("group", groupFilter != null ? groupFilter : "ALL"),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandPermission p : list) {
            core.messages().send(sender, loc, "admin.perms-entry",
                    Placeholder.unparsed("key", p.key().asString()),
                    Placeholder.unparsed("parent", p.parent() != null ? p.parent().key().getKey() : "-"),
                    Placeholder.unparsed("guest", String.valueOf(p.defaultGuest())),
                    Placeholder.unparsed("member", String.valueOf(p.defaultMember())));
        }
        return 1;
    }

    private static int settingsList(AetherSkyCore core, CommandSender sender, @Nullable String groupFilter) {
        Locale loc = localeOf(sender);
        List<IslandSetting> list = new ArrayList<>();
        for (IslandSetting s : core.permissions().allSettings()) {
            if (groupFilter == null || s.group().id().getKey().equalsIgnoreCase(groupFilter)) {
                list.add(s);
            }
        }
        core.messages().send(sender, loc, "admin.settings-header",
                Placeholder.unparsed("group", groupFilter != null ? groupFilter : "ALL"),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandSetting s : list) {
            core.messages().send(sender, loc, "admin.settings-entry",
                    Placeholder.unparsed("key", s.key().asString()),
                    Placeholder.unparsed("parent", s.parent() != null ? s.parent().key().getKey() : "-"),
                    Placeholder.unparsed("default_val", String.valueOf(s.defaultValue())));
        }
        return 1;
    }

    private static int presetList(AetherSkyCore core, CommandSender sender) {
        Locale loc = localeOf(sender);
        var presets = core.templates().listPresets();
        core.messages().send(sender, loc, "admin.preset-list-header", Placeholder.unparsed("count", String.valueOf(presets.size())));
        for (PermissionTemplate t : presets) {
            core.messages().send(sender, loc, "admin.preset-list-entry",
                    Placeholder.unparsed("key", t.key()),
                    Placeholder.unparsed("scope", t.scope().name()),
                    Placeholder.unparsed("name", t.displayName()),
                    Placeholder.unparsed("linked", String.valueOf(core.templates().linkedIslands(t.id()).size())));
        }
        return 1;
    }

    private static int presetReload(AetherSkyCore core, CommandSender sender) {
        core.templates().reloadPresets().thenAccept(count ->
                core.messages().send(sender, localeOf(sender), "admin.preset-reloaded",
                        Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    private static int presetCreate(AetherSkyCore core, CommandSender sender, String key, String scopeStr, @Nullable String displayName) {
        TemplateScope scope;
        try {
            scope = TemplateScope.valueOf(scopeStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid scope"));
            return 1;
        }
        String name = (displayName != null && !displayName.isBlank()) ? displayName : key;
        runAsync(core, sender, localeOf(sender), core.mutableTemplates().saveServerPreset(key, name, scope, Map.of()),
                "admin.preset-created", Placeholder.unparsed("key", key), Placeholder.unparsed("scope", scope.name()));
        return 1;
    }

    private static int presetSet(AetherSkyCore core, CommandSender sender, String key, String flagRaw, String stateRaw) {
        Locale loc = localeOf(sender);
        Optional<PermissionTemplate> tplOpt = core.templates().findTemplate(key, null);
        if (tplOpt.isEmpty()) {
            core.messages().send(sender, loc, "admin.preset-not-found", Placeholder.unparsed("key", key));
            return 1;
        }
        PermissionTemplate tpl = tplOpt.get();
        NamespacedKey flagKey = tpl.scope() == TemplateScope.SETTING
                ? core.permissions().getSetting(flagRaw).map(IslandSetting::key).orElse(null)
                : core.permissions().getPermission(flagRaw).map(IslandPermission::key).orElse(null);
        if (flagKey == null) {
            core.messages().send(sender, loc, "admin.action-failed", Placeholder.unparsed("error", "Unknown flag: " + flagRaw));
            return 1;
        }
        TriState state = parseTriState(stateRaw);
        Map<NamespacedKey, TriState> entries = new LinkedHashMap<>(tpl.entries());
        if (state == TriState.INHERIT) {
            entries.remove(flagKey);
        } else {
            entries.put(flagKey, state);
        }
        runAsync(core, sender, loc, core.mutableTemplates().saveServerPreset(tpl.key(), tpl.displayName(), tpl.scope(), entries),
                "admin.preset-updated", Placeholder.unparsed("key", tpl.key()),
                Placeholder.unparsed("flag", flagKey.getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    private static int presetDelete(AetherSkyCore core, CommandSender sender, String key) {
        Locale loc = localeOf(sender);
        core.mutableTemplates().deleteServerPreset(key).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, loc, "admin.preset-deleted", Placeholder.unparsed("key", key));
            } else {
                core.messages().send(sender, loc, "admin.preset-not-found", Placeholder.unparsed("key", key));
            }
        });
        return 1;
    }

    private static int playerInfo(AetherSkyCore core, CommandSender sender, String playerName) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        PlayerProfile profile = core.players().getOrDefault(pid);
        core.messages().send(sender, localeOf(sender), "admin.player-info",
                Placeholder.unparsed("player", core.players().resolveName(pid)),
                Placeholder.unparsed("uuid", pid.toString()),
                Placeholder.unparsed("resets", String.valueOf(profile.resetCount())),
                Placeholder.unparsed("border", profile.effectiveBorderColor().name()),
                Placeholder.unparsed("border_enabled", String.valueOf(profile.borderEnabled())),
                Placeholder.unparsed("fly", String.valueOf(profile.flyEnabled())),
                Placeholder.unparsed("ui", profile.uiPreference().name()),
                Placeholder.unparsed("locale", profile.preferredLocale() != null ? profile.preferredLocale() : "auto"));
        return 1;
    }

    private static int playerBorder(AetherSkyCore core, CommandSender sender, String playerName, String colorStr) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        BorderColor color;
        try {
            color = BorderColor.valueOf(colorStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid color"));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.players().updateBorder(pid, color, color != BorderColor.OFF),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "border"), Placeholder.unparsed("value", color.name()));
        return 1;
    }

    private static int playerFly(AetherSkyCore core, CommandSender sender, String playerName, boolean enabled) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        runAsync(core, sender, localeOf(sender), core.players().updateFly(pid, enabled),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "fly"), Placeholder.unparsed("value", String.valueOf(enabled)));
        return 1;
    }

    private static int playerUi(AetherSkyCore core, CommandSender sender, String playerName, String modeStr) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        UiPreference pref;
        try {
            pref = UiPreference.valueOf(modeStr.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, localeOf(sender), "admin.action-failed", Placeholder.unparsed("error", "Invalid UI mode"));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.players().updateUiPreference(pid, pref),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "ui"), Placeholder.unparsed("value", pref.name()));
        return 1;
    }

    private static int playerLang(AetherSkyCore core, CommandSender sender, String playerName, String localeTag) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return 1;
        String val = "reset".equalsIgnoreCase(localeTag) || "auto".equalsIgnoreCase(localeTag) ? null : localeTag;
        runAsync(core, sender, localeOf(sender), core.players().updateLocale(pid, val),
                "admin.player-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("field", "locale"), Placeholder.unparsed("value", val != null ? val : "auto"));
        return 1;
    }

    private static TriState parseTriState(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "allow", "true", "on", "yes" -> TriState.ALLOW;
            case "deny", "false", "off", "no" -> TriState.DENY;
            default -> TriState.INHERIT;
        };
    }

    private static String extractKey(NamespacedKey key) {
        return "minecraft".equals(key.getNamespace()) ? key.getKey() : key.asString();
    }
}
