package com.aether.sky.core.command;

import com.aether.command.argument.Suggest;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.AetherSkyCore;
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

import static com.aether.sky.core.command.CoreAdminCommands.attach;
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
            IslandCommandRegistry registry,
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        SuggestionProvider<CommandSourceStack> permSuggestions = (c, b) -> Suggest.matchStrings(
                core.permissions().allPermissions().stream().map(p -> p.key().getKey()).toList(), b);
        SuggestionProvider<CommandSourceStack> stateSuggestions = (c, b) -> Suggest.matchStrings(
                List.of("allow", "deny", "inherit"), b);
        SuggestionProvider<CommandSourceStack> presetSuggestions = (c, b) -> Suggest.matchStrings(
                core.templates().listPresets().stream().map(PermissionTemplate::key).toList(), b);
        SuggestionProvider<CommandSourceStack> flagSuggestions = (c, b) -> {
            List<String> all = new ArrayList<>();
            for (IslandPermission p : core.permissions().allPermissions()) all.add(p.key().getKey());
            for (IslandSetting s : core.permissions().allSettings()) all.add(s.key().getKey());
            return Suggest.matchStrings(all, b);
        };

        attach(registry, "ban <player> <target>", () -> Commands.literal("ban")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminBan(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"),
                                        StringArgumentType.getString(ctx, "target"), true)))));
        attach(registry, "unban <player> <target>", () -> Commands.literal("unban")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> adminBan(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player"),
                                        StringArgumentType.getString(ctx, "target"), false)))));
        attach(registry, "role <player> <list|create|delete|assign|set>", () -> buildRoleBranch(core, onlinePlayers, permSuggestions, stateSuggestions));
        attach(registry, "guest <player> set <permission> <state>", () -> Commands.literal("guest")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("set")
                                .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSuggestions)
                                        .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                .executes(ctx -> adminGuestSet(core, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "permission"),
                                                        StringArgumentType.getString(ctx, "state"))))))));
        attach(registry, "member <player> set <target> <permission> <state>", () -> Commands.literal("member")
                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                        .then(Commands.literal("set")
                                .then(Commands.argument("target", StringArgumentType.word()).suggests(onlinePlayers)
                                        .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSuggestions)
                                                .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                        .executes(ctx -> adminMemberSet(core, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "target"),
                                                                StringArgumentType.getString(ctx, "permission"),
                                                                StringArgumentType.getString(ctx, "state")))))))));
        attach(registry, "coop <player> <list|add|remove>", () -> buildCoopBranch(core, onlinePlayers));
        attach(registry, "home <player> <list|set|delete>", () -> buildHomeBranch(core, onlinePlayers));
        attach(registry, "meta <player> <list|get|set|remove>", () -> buildMetaBranch(core, onlinePlayers));
        attach(registry, "rules <list|check>", () -> buildRulesBranch(core));
        attach(registry, "perms list", () -> buildPermsBranch(core));
        attach(registry, "settings list", () -> buildSettingsListBranch(core));
        attach(registry, "preset <list|reload|create|set|delete>", () -> buildPresetBranch(core, presetSuggestions, flagSuggestions, stateSuggestions));
        attach(registry, "player <info|border|lang> <player>", () -> buildPlayerBranch(core, onlinePlayers));
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildRoleBranch(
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

    static LiteralArgumentBuilder<CommandSourceStack> buildCoopBranch(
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

    static LiteralArgumentBuilder<CommandSourceStack> buildHomeBranch(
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

    static LiteralArgumentBuilder<CommandSourceStack> buildMetaBranch(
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

    static LiteralArgumentBuilder<CommandSourceStack> buildRulesBranch(AetherSkyCore core) {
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

    static LiteralArgumentBuilder<CommandSourceStack> buildPermsBranch(AetherSkyCore core) {
        return Commands.literal("perms")
                .executes(ctx -> CoreAdminExtendedHandlers.permsList(core, ctx.getSource().getSender(), null))
                .then(Commands.literal("list")
                        .executes(ctx -> CoreAdminExtendedHandlers.permsList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .executes(ctx -> CoreAdminExtendedHandlers.permsList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "group")))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildSettingsListBranch(AetherSkyCore core) {
        return Commands.literal("settings")
                .executes(ctx -> CoreAdminExtendedHandlers.settingsList(core, ctx.getSource().getSender(), null))
                .then(Commands.literal("list")
                        .executes(ctx -> CoreAdminExtendedHandlers.settingsList(core, ctx.getSource().getSender(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .executes(ctx -> CoreAdminExtendedHandlers.settingsList(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "group")))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildPresetBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> presetSuggestions,
            SuggestionProvider<CommandSourceStack> flagSuggestions,
            SuggestionProvider<CommandSourceStack> stateSuggestions
    ) {
        return Commands.literal("preset")
                .then(Commands.literal("list").executes(ctx -> CoreAdminExtendedHandlers.presetList(core, ctx.getSource().getSender())))
                .then(Commands.literal("reload").executes(ctx -> CoreAdminExtendedHandlers.presetReload(core, ctx.getSource().getSender())))
                .then(Commands.literal("create")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                .then(Commands.argument("scope", StringArgumentType.word())
                                        .executes(ctx -> CoreAdminExtendedHandlers.presetCreate(core, ctx.getSource().getSender(),
                                                CoreAdminExtendedHandlers.extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                StringArgumentType.getString(ctx, "scope"), null))
                                        .then(Commands.argument("displayName", StringArgumentType.greedyString())
                                                .executes(ctx -> CoreAdminExtendedHandlers.presetCreate(core, ctx.getSource().getSender(),
                                                        CoreAdminExtendedHandlers.extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                        StringArgumentType.getString(ctx, "scope"),
                                                        StringArgumentType.getString(ctx, "displayName")))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey()).suggests(presetSuggestions)
                                .then(Commands.argument("flag", StringArgumentType.word()).suggests(flagSuggestions)
                                        .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSuggestions)
                                                .executes(ctx -> CoreAdminExtendedHandlers.presetSet(core, ctx.getSource().getSender(),
                                                        CoreAdminExtendedHandlers.extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                        StringArgumentType.getString(ctx, "flag"),
                                                        StringArgumentType.getString(ctx, "state")))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey()).suggests(presetSuggestions)
                                .executes(ctx -> CoreAdminExtendedHandlers.presetDelete(core, ctx.getSource().getSender(),
                                        CoreAdminExtendedHandlers.extractKey(ctx.getArgument("key", NamespacedKey.class))))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> buildPlayerBranch(
            AetherSkyCore core,
            SuggestionProvider<CommandSourceStack> onlinePlayers
    ) {
        return Commands.literal("player")
                .then(Commands.literal("info")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .executes(ctx -> CoreAdminExtendedHandlers.playerInfo(core, ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("border")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("color", StringArgumentType.word())
                                        .executes(ctx -> CoreAdminExtendedHandlers.playerBorder(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "color"))))))
                .then(Commands.literal("lang")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(onlinePlayers)
                                .then(Commands.argument("locale", StringArgumentType.word())
                                        .executes(ctx -> CoreAdminExtendedHandlers.playerLang(core, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "locale"))))));
    }

    // ==================== Implementations ====================

    static int adminBan(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName, boolean ban) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        runAsync(core, sender, localeOf(sender),
                ban ? core.membership().banPlayer(isl.get(), targetId) : core.membership().unbanPlayer(isl.get(), targetId),
                ban ? "admin.banned" : "admin.unbanned",
                Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("player", islandPlayer));
        return 1;
    }

    static int adminRoleList(AetherSkyCore core, CommandSender sender, String playerName) {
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

    static int adminRoleCreate(AetherSkyCore core, CommandSender sender, String playerName, String name, int priority) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.islandPermissions().createRole(isl, name, priority),
                        "admin.role-created", Placeholder.unparsed("role", name), Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int adminRoleDelete(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(name);
        if (role.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.error-unknown-role", Placeholder.unparsed("role", name));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islandPermissions().deleteRole(isl.get(), role.get().id()),
                "admin.role-deleted", Placeholder.unparsed("role", name), Placeholder.unparsed("player", playerName));
        return 1;
    }

    static int adminRoleAssign(AetherSkyCore core, CommandSender sender, String playerName, String targetName, String roleName) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        if (role.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.error-unknown-role", Placeholder.unparsed("role", roleName));
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islandPermissions().assignRole(isl.get(), targetId, role.get().id()),
                "admin.role-assigned", Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("role", roleName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    static int adminRoleSet(AetherSkyCore core, CommandSender sender, String playerName, String roleName,
                                    String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        if (isl.isEmpty()) return 1;
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (role.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.error-unknown-role", Placeholder.unparsed("role", roleName));
            return 1;
        }
        if (perm.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.error-unknown-permission", Placeholder.unparsed("perm", permRaw));
            return 1;
        }
        TriState state = CoreAdminExtendedHandlers.parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islandPermissions().setRolePermission(isl.get(), role.get().id(), perm.get(), state),
                "admin.role-perm-updated", Placeholder.unparsed("role", roleName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int adminGuestSet(AetherSkyCore core, CommandSender sender, String playerName, String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || perm.isEmpty()) {
            if (isl.isPresent()) {
                core.messages().send(sender, localeOf(sender), "admin.error-unknown-permission", Placeholder.unparsed("perm", permRaw));
            }
            return 1;
        }
        TriState state = CoreAdminExtendedHandlers.parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islandPermissions().setGuestPermission(isl.get(), perm.get(), state),
                "admin.guest-perm-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int adminMemberSet(AetherSkyCore core, CommandSender sender, String playerName, String targetName,
                                      String permRaw, String stateRaw) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || targetId == null || perm.isEmpty()) return 1;
        TriState state = CoreAdminExtendedHandlers.parseTriState(stateRaw);
        runAsync(core, sender, localeOf(sender), core.islandPermissions().setMemberOverride(isl.get(), targetId, perm.get(), state),
                "admin.member-perm-updated", Placeholder.unparsed("target", targetName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int adminCoopList(AetherSkyCore core, CommandSender sender, String playerName) {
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

    static int adminCoopAdd(AetherSkyCore core, CommandSender sender, String playerName, String targetName,
                                    @Nullable Integer minutes) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        UUID granter = sender instanceof Player p ? p.getUniqueId() : isl.get().owner();
        CoopGrantOptions opts = new CoopGrantOptions(null, minutes != null ? Duration.ofMinutes(minutes) : null, null, null, null);
        runAsync(core, sender, localeOf(sender), core.coops().addCoop(isl.get(), targetId, granter, opts),
                "admin.coop-added", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    static int adminCoopRemove(AetherSkyCore core, CommandSender sender, String playerName, String targetName) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (isl.isEmpty() || targetId == null) return 1;
        runAsync(core, sender, localeOf(sender), core.coops().removeCoop(isl.get(), targetId),
                "admin.coop-removed", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    static int adminHomeList(AetherSkyCore core, CommandSender sender, String playerName) {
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

    static int adminHomeSet(AetherSkyCore core, CommandSender sender, String playerName, String homeName) {
        Player p = requirePlayer(core, sender);
        Optional<Island> isl = p != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (p == null || isl.isEmpty()) return 1;
        runAsync(core, p, p.locale(), core.geometry().setHome(isl.get(), homeName, IslandPoint.of(p.getLocation()), p.getUniqueId(), true),
                "admin.home-set", Placeholder.unparsed("home", homeName), Placeholder.unparsed("player", playerName));
        return 1;
    }

    static int adminHomeDelete(AetherSkyCore core, CommandSender sender, String playerName, String homeName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender), core.geometry().deleteHome(isl, homeName),
                        "admin.home-deleted", Placeholder.unparsed("home", homeName), Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int adminMetaList(AetherSkyCore core, CommandSender sender, String playerName) {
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

    static int adminMetaGet(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            String val = isl.meta().get(IslandMetaKey.ofString(key)).orElse("-");
            core.messages().send(sender, localeOf(sender), "admin.meta-get",
                    Placeholder.unparsed("key", key.asString()),
                    Placeholder.unparsed("value", val));
        });
        return 1;
    }

    static int adminMetaSet(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key, String value) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            isl.meta().set(IslandMetaKey.ofString(key), value);
            core.messages().send(sender, localeOf(sender), "admin.meta-set",
                    Placeholder.unparsed("key", key.asString()),
                    Placeholder.unparsed("value", value));
        });
        return 1;
    }

    static int adminMetaRemove(AetherSkyCore core, CommandSender sender, String playerName, NamespacedKey key) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> {
            isl.meta().remove(IslandMetaKey.ofString(key));
            core.messages().send(sender, localeOf(sender), "admin.meta-removed", Placeholder.unparsed("key", key.asString()));
        });
        return 1;
    }

    static int rulesList(AetherSkyCore core, CommandSender sender, String type, int page) {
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

    static int rulesCheck(AetherSkyCore core, CommandSender sender, String rawMat) {
        Locale loc = localeOf(sender);
        Material mat = Material.matchMaterial(rawMat.trim());
        if (mat == null) {
            core.messages().send(sender, loc, "admin.error-unknown-material", Placeholder.unparsed("material", rawMat));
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

}
