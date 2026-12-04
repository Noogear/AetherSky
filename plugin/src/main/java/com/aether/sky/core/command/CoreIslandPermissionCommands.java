package com.aether.sky.core.command;

import com.aether.command.argument.Suggest;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateBindingMode;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.aether.sky.core.command.CoreIslandPlayerCommands.send;

/**
 * Baseline role, guest, member override, template, and environment setting subcommands
 * installed on behalf of {@link GameModeAddon}s opting into core player commands.
 */
final class CoreIslandPermissionCommands {

    private CoreIslandPermissionCommands() {
    }

    static void installAll(
            IslandCommandRegistry registry,
            AetherSkyProvider api,
            List<AutoCloseable> handles
    ) {
        SuggestionProvider<CommandSourceStack> permSug = (c, b) -> Suggest.matchStrings(
                api.permissions().allPermissions().stream().map(p -> p.key().getKey()).toList(), b);
        SuggestionProvider<CommandSourceStack> settingSug = (c, b) -> Suggest.matchStrings(
                api.permissions().allSettings().stream().map(s -> s.key().getKey()).toList(), b);
        SuggestionProvider<CommandSourceStack> stateSug = (c, b) -> Suggest.matchStrings(
                List.of("allow", "deny", "inherit"), b);
        SuggestionProvider<CommandSourceStack> onlineSug = (c, b) -> Suggest.onlinePlayers(b);
        SuggestionProvider<CommandSourceStack> tplSug = (c, b) -> suggestTemplates(api, c.getSource().getSender(), b);

        handles.add(CoreIslandPlayerCommands.attach(registry, "settings", "settings", "cmd.settings",
                "aethersky.island.settings", "management", gm -> Commands.literal("settings")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.settings"))
                        .executes(ctx -> openSettingsUi(api, gm, ctx.getSource().getSender()))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "perms", "perms", "cmd.perms",
                "aethersky.island.role", "management", gm -> Commands.literal("perms")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.role"))
                        .executes(ctx -> openPermsUi(api, gm, ctx.getSource().getSender()))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "templates", "templates", "cmd.templates",
                "aethersky.island.template", "management", gm -> Commands.literal("templates")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.template"))
                        .executes(ctx -> listTemplates(api, gm, ctx.getSource().getSender(), true))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "role", "role <list|create|delete|assign|set>",
                "cmd.role", "aethersky.island.role", "management", gm -> Commands.literal("role")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.role"))
                        .executes(ctx -> showRoleList(api, gm, ctx.getSource().getSender()))
                        .then(Commands.literal("list").executes(ctx -> showRoleList(api, gm, ctx.getSource().getSender())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .executes(ctx -> showRoleInfo(api, gm, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "role")))))
                        .then(Commands.literal("create")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("priority", IntegerArgumentType.integer(0, 1000))
                                                .executes(ctx -> createRole(api, gm, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        IntegerArgumentType.getInteger(ctx, "priority"))))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> deleteRole(api, gm, ctx.getSource().getSender(),
                                                StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("assign")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                        .then(Commands.argument("role", StringArgumentType.word())
                                                .executes(ctx -> assignRole(api, gm, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "role"))))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSug)
                                                .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSug)
                                                        .executes(ctx -> setRolePerm(api, gm, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "role"),
                                                                StringArgumentType.getString(ctx, "permission"),
                                                                StringArgumentType.getString(ctx, "state")))))))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "guest", "guest <list|set>",
                "cmd.guest", "aethersky.island.role", "management", gm -> Commands.literal("guest")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.role"))
                        .then(Commands.literal("list")
                                .executes(ctx -> showGuestPerms(api, gm, ctx.getSource().getSender())))
                        .then(Commands.literal("set")
                                .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSug)
                                        .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSug)
                                                .executes(ctx -> setGuestPerm(api, gm, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "permission"),
                                                        StringArgumentType.getString(ctx, "state"))))))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "member", "member set <player> <perm> <state>",
                "cmd.member", "aethersky.island.role", "management", gm -> Commands.literal("member")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.role"))
                        .then(Commands.literal("set")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(onlineSug)
                                        .then(Commands.argument("permission", StringArgumentType.word()).suggests(permSug)
                                                .then(Commands.argument("state", StringArgumentType.word()).suggests(stateSug)
                                                        .executes(ctx -> setMemberPerm(api, gm, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "player"),
                                                                StringArgumentType.getString(ctx, "permission"),
                                                                StringArgumentType.getString(ctx, "state")))))))));

        handles.add(CoreIslandPlayerCommands.attach(registry, "template", "template <list|create|info|delete|apply>",
                "cmd.template", "aethersky.island.template", "management", gm -> buildTemplateCommand(api, gm, tplSug)));

        handles.add(CoreIslandPlayerCommands.attach(registry, "setting", "setting <list|set>",
                "cmd.setting", "aethersky.island.settings", "management", gm -> Commands.literal("setting")
                        .requires(CoreIslandPlayerCommands.perm("aethersky.island.settings"))
                        .executes(ctx -> openSettingsUi(api, gm, ctx.getSource().getSender()))
                        .then(Commands.literal("list")
                                .executes(ctx -> listSettings(api, gm, ctx.getSource().getSender())))
                        .then(Commands.literal("set")
                                .then(Commands.argument("setting", StringArgumentType.word()).suggests(settingSug)
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(ctx -> setSetting(api, gm, ctx.getSource().getSender(),
                                                        StringArgumentType.getString(ctx, "setting"),
                                                        BoolArgumentType.getBool(ctx, "value"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildTemplateCommand(
            AetherSkyProvider api,
            GameModeAddon gm,
            SuggestionProvider<CommandSourceStack> tplSug
    ) {
        SuggestionProvider<CommandSourceStack> scopeSug = (c, b) -> {
            for (TemplateScope s : TemplateScope.values()) {
                b.suggest(s.name().toLowerCase(Locale.ROOT));
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> modeSug = (c, b) ->
                Suggest.matchStrings(List.of("linked", "snapshot"), b);
        return Commands.literal("template")
                .requires(CoreIslandPlayerCommands.perm("aethersky.island.template"))
                .executes(ctx -> listTemplates(api, gm, ctx.getSource().getSender(), true))
                .then(Commands.literal("list")
                        .executes(ctx -> listTemplates(api, gm, ctx.getSource().getSender(), false)))
                .then(Commands.literal("create")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                .then(Commands.argument("scope", StringArgumentType.word()).suggests(scopeSug)
                                        .executes(ctx -> createTemplate(api, gm, ctx.getSource().getSender(),
                                                extractKey(ctx.getArgument("key", NamespacedKey.class)),
                                                StringArgumentType.getString(ctx, "scope"))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey()).suggests(tplSug)
                                .executes(ctx -> deleteTemplate(api, gm, ctx.getSource().getSender(),
                                        extractKey(ctx.getArgument("template", NamespacedKey.class))))))
                .then(Commands.literal("apply")
                        .then(Commands.argument("scope", StringArgumentType.word()).suggests(scopeSug)
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .then(Commands.argument("template", ArgumentTypes.namespacedKey()).suggests(tplSug)
                                                .then(Commands.argument("mode", StringArgumentType.word()).suggests(modeSug)
                                                        .executes(ctx -> applyTemplate(api, gm, ctx.getSource().getSender(),
                                                                StringArgumentType.getString(ctx, "scope"),
                                                                StringArgumentType.getString(ctx, "target"),
                                                                extractKey(ctx.getArgument("template", NamespacedKey.class)),
                                                                StringArgumentType.getString(ctx, "mode"))))))));
    }

    private static int openSettingsUi(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openSettingsMenu(p, isl.get());
            return 1;
        }
        return listSettings(api, gm, sender);
    }

    private static int openPermsUi(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openPermissionsMenu(p, isl.get(), null);
            return 1;
        }
        return showRoleList(api, gm, sender);
    }

    private static int showRoleList(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        List<IslandRole> roles = isl.get().membership().roles().stream()
                .sorted(Comparator.comparingInt(IslandRole::priority).reversed())
                .toList();
        send(api, p, "player-cmd.roles-header", "count", roles.size());
        for (IslandRole role : roles) {
            send(api, p, "player-cmd.roles-entry", "role", role.name(), "priority", role.priority());
        }
        return 1;
    }

    private static int showRoleInfo(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String roleName) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        Optional<IslandRole> role = findRole(isl.get(), roleName);
        if (role.isEmpty()) {
            send(api, p, "player-cmd.role-unknown", "role", roleName);
            return 0;
        }
        send(api, p, "player-cmd.role-permissions", "role", role.get().name());
        for (IslandPermission perm : api.permissions().allPermissions()) {
            TriState st = isl.get().permissions().getRolePermission(role.get().id(), perm);
            if (st != TriState.INHERIT) {
                send(api, p, "player-cmd.permission-entry", "permission", perm.key().getKey(),
                        "state", CoreIslandPlayerCommands.label(api, p, "permission-state", st));
            }
        }
        return 1;
    }

    private static int createRole(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String name, int prio) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        api.islandPermissions().createRole(isl.get(), name, prio)
                .thenRun(() -> send(api, p, "player-cmd.role-created", "role", name));
        return 1;
    }

    private static int deleteRole(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String name) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<IslandRole> role = findRole(isl.get(), name);
        if (role.isEmpty()) {
            send(api, p, "player-cmd.role-unknown", "role", name);
            return 0;
        }
        api.islandPermissions().deleteRole(isl.get(), role.get().id())
                .thenRun(() -> send(api, p, "player-cmd.role-deleted", "role", name));
        return 1;
    }

    private static int assignRole(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String target, String roleName) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(target);
        if (tid.isEmpty() || isl.get().membership().member(tid.get()).isEmpty()) {
            send(api, p, "player-cmd.member-not-found");
            return 0;
        }
        Optional<IslandRole> role = findRole(isl.get(), roleName);
        if (role.isEmpty()) {
            send(api, p, "player-cmd.role-unknown", "role", roleName);
            return 0;
        }
        api.islandPermissions().assignRole(isl.get(), tid.get(), role.get().id())
                .thenRun(() -> send(api, p, "player-cmd.role-assigned", "player", target, "role", role.get().name()));
        return 1;
    }

    private static int setRolePerm(
            AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String roleName, String permRaw, String stateRaw
    ) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<IslandRole> role = findRole(isl.get(), roleName);
        Optional<IslandPermission> perm = findPermission(api, permRaw);
        TriState state = parseTriState(stateRaw);
        if (role.isEmpty() || perm.isEmpty() || state == null) {
            send(api, p, "player-cmd.role-permission-invalid");
            return 0;
        }
        api.islandPermissions().setRolePermission(isl.get(), role.get().id(), perm.get(), state)
                .thenRun(() -> send(api, p, "player-cmd.role-permission-updated", "role", role.get().name(),
                        "permission", perm.get().key().getKey(),
                        "state", CoreIslandPlayerCommands.label(api, p, "permission-state", state)));
        return 1;
    }

    private static int showGuestPerms(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        send(api, p, "player-cmd.guest-permissions");
        var counts = new HashMap<NamespacedKey, Integer>();
        for (IslandPermission permission : api.permissions().allPermissions()) {
            counts.merge(permission.group().id(), 1, Integer::sum);
        }
        for (FlagGroup group : api.permissions().allGroups()) {
            int count = counts.getOrDefault(group.id(), 0);
            if (count > 0) {
                send(api, p, "player-cmd.permission-group", "group", group.id().getKey(), "count", count);
            }
        }
        return 1;
    }

    private static int setGuestPerm(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String permRaw, String stateRaw) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<IslandPermission> perm = findPermission(api, permRaw);
        TriState state = parseTriState(stateRaw);
        if (perm.isEmpty() || state == null) {
            send(api, p, "player-cmd.permission-invalid");
            return 0;
        }
        api.islandPermissions().setGuestPermission(isl.get(), perm.get(), state)
                .thenRun(() -> send(api, p, "player-cmd.guest-permission-updated", "permission", perm.get().key().getKey(),
                        "state", CoreIslandPlayerCommands.label(api, p, "permission-state", state)));
        return 1;
    }

    private static int setMemberPerm(
            AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String target, String permRaw, String stateRaw
    ) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(target);
        Optional<IslandPermission> perm = findPermission(api, permRaw);
        TriState state = parseTriState(stateRaw);
        if (tid.isEmpty() || isl.get().membership().member(tid.get()).isEmpty() || perm.isEmpty() || state == null) {
            send(api, p, "player-cmd.member-permission-invalid");
            return 0;
        }
        api.islandPermissions().setMemberOverride(isl.get(), tid.get(), perm.get(), state)
                .thenRun(() -> send(api, p, "player-cmd.member-permission-updated", "player", target,
                        "permission", perm.get().key().getKey(),
                        "state", CoreIslandPlayerCommands.label(api, p, "permission-state", state)));
        return 1;
    }

    private static int listTemplates(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, boolean preferUi) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (preferUi && api.ui().isAvailable()) {
            api.ui().openTemplatesMenu(p, isl.get());
            return 1;
        }
        var presets = api.templates().listPresets();
        var custom = api.templates().listOwnerTemplates(p.getUniqueId());
        send(api, p, "player-cmd.templates-header", "presets", presets.size(), "custom", custom.size());
        for (PermissionTemplate tpl : presets) {
            send(api, p, "player-cmd.template-preset", "template", tpl.key(),
                    "scope", CoreIslandPlayerCommands.label(api, p, "template-scope", tpl.scope()));
        }
        for (PermissionTemplate tpl : custom) {
            send(api, p, "player-cmd.template-custom", "template", tpl.key(),
                    "scope", CoreIslandPlayerCommands.label(api, p, "template-scope", tpl.scope()));
        }
        return 1;
    }

    private static int createTemplate(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String key, String scopeRaw) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        if (CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_TEMPLATES).isEmpty()) {
            return 0;
        }
        TemplateScope scope;
        try {
            scope = TemplateScope.valueOf(scopeRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            send(api, p, "player-cmd.template-scope-unknown", "scope", scopeRaw);
            return 0;
        }
        api.templates().createTemplate(key, key, scope, TemplateSource.PLAYER_CUSTOM, p.getUniqueId(), new LinkedHashMap<>())
                .thenRun(() -> send(api, p, "player-cmd.template-created", "template", key));
        return 1;
    }

    private static int deleteTemplate(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String key) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        if (CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_TEMPLATES).isEmpty()) {
            return 0;
        }
        Optional<PermissionTemplate> tpl = api.templates().findTemplate(key, p.getUniqueId());
        if (tpl.isEmpty() || !p.getUniqueId().equals(tpl.get().ownerId())) {
            send(api, p, "player-cmd.template-not-owned", "template", key);
            return 0;
        }
        api.templates().deleteTemplate(tpl.get().id())
                .thenRun(() -> send(api, p, "player-cmd.template-deleted", "template", key));
        return 1;
    }

    private static int applyTemplate(
            AetherSkyProvider api, GameModeAddon gm, CommandSender sender,
            String scopeRaw, String target, String tplKey, String modeRaw
    ) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_TEMPLATES);
        if (isl.isEmpty()) return 0;
        Optional<PermissionTemplate> tpl = api.templates().findTemplate(tplKey, p.getUniqueId());
        if (tpl.isEmpty()) {
            send(api, p, "player-cmd.template-unknown", "template", tplKey);
            return 0;
        }
        TemplateBindingMode mode = "linked".equalsIgnoreCase(modeRaw) ? TemplateBindingMode.LINKED : TemplateBindingMode.SNAPSHOT;
        String scope = scopeRaw.trim().toLowerCase(Locale.ROOT);
        CompletableFuture<Void> application;
        switch (scope) {
            case "guest" -> application = api.templates().applyToGuest(isl.get(), tpl.get().id(), mode);
            case "settings" -> application = api.templates().applyToSettings(isl.get(), tpl.get().id(), mode);
            case "role" -> {
                Optional<IslandRole> role = findRole(isl.get(), target);
                if (role.isEmpty()) {
                    send(api, p, "player-cmd.role-unknown", "role", target);
                    return 0;
                }
                application = api.templates().applyToRole(isl.get(), role.get().id(), tpl.get().id(), mode);
            }
            case "member" -> {
                Optional<UUID> tid = api.players().resolveUuid(target);
                if (tid.isEmpty()) {
                    send(api, p, "player-cmd.player-unknown", "player", target);
                    return 0;
                }
                application = api.templates().applyToMember(isl.get(), tid.get(), tpl.get().id(), mode);
            }
            default -> {
                send(api, p, "player-cmd.template-scope-unknown", "scope", scopeRaw);
                return 0;
            }
        }
        application.whenComplete((ignored, error) -> {
            if (error != null) {
                CoreIslandPlayerCommands.sendOperationFailure(api, p, "player-cmd.template-apply-failed", error);
                return;
            }
            send(api, p, "player-cmd.template-applied", "template", tpl.get().key(),
                    "mode", CoreIslandPlayerCommands.label(api, p, "template-mode", mode));
        });
        return 1;
    }

    private static int listSettings(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        send(api, p, "player-cmd.settings-header");
        for (IslandSetting setting : api.permissions().allSettings()) {
            boolean val = isl.get().permissions().getSetting(setting);
            send(api, p, (val ? "player-cmd.setting-enabled" : "player-cmd.setting-disabled"), "setting", setting.key().getKey());
        }
        return 1;
    }

    private static int setSetting(AetherSkyProvider api, GameModeAddon gm, CommandSender sender, String rawKey, boolean value) {
        Player p = CoreIslandPlayerCommands.requirePlayer(api, sender);
        if (p == null) return 0;
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) return 0;
        Optional<IslandSetting> setting = findSetting(api, rawKey);
        if (setting.isEmpty()) {
            send(api, p, "player-cmd.setting-unknown", "setting", rawKey);
            return 0;
        }
        api.islandPermissions().setSetting(isl.get(), setting.get(), value)
                .thenRun(() -> send(api, p, "player-cmd.setting-updated", "setting", setting.get().key().getKey(),
                        "state", api.messages().render(api.messages().resolveLocale(p),
                                value ? "player-cmd.enabled" : "player-cmd.disabled")));
        return 1;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestTemplates(
            AetherSkyProvider api, CommandSender sender, com.mojang.brigadier.suggestion.SuggestionsBuilder b
    ) {
        String rem = b.getRemainingLowerCase();
        for (PermissionTemplate tpl : api.templates().listPresets()) {
            if (tpl.key().toLowerCase(Locale.ROOT).startsWith(rem)) b.suggest(tpl.key());
        }
        if (sender instanceof Player p) {
            for (PermissionTemplate tpl : api.templates().listOwnerTemplates(p.getUniqueId())) {
                if (tpl.key().toLowerCase(Locale.ROOT).startsWith(rem)) b.suggest(tpl.key());
            }
        }
        return b.buildFuture();
    }

    private static Optional<IslandRole> findRole(Island isl, String name) {
        return isl.membership().roles().stream()
                .filter(r -> r.name().equalsIgnoreCase(name))
                .findFirst();
    }

    private static Optional<IslandPermission> findPermission(AetherSkyProvider api, String raw) {
        String n = raw.trim().toLowerCase(Locale.ROOT);
        for (IslandPermission p : api.permissions().allPermissions()) {
            if (p.key().getKey().equalsIgnoreCase(n) || p.key().asString().equalsIgnoreCase(n)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    private static Optional<IslandSetting> findSetting(AetherSkyProvider api, String raw) {
        String n = raw.trim().toLowerCase(Locale.ROOT);
        for (IslandSetting s : api.permissions().allSettings()) {
            if (s.key().getKey().equalsIgnoreCase(n) || s.key().asString().equalsIgnoreCase(n)) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    private static @Nullable TriState parseTriState(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "allow", "true", "on", "yes" -> TriState.ALLOW;
            case "deny", "false", "off", "no" -> TriState.DENY;
            case "inherit", "default", "reset" -> TriState.INHERIT;
            default -> null;
        };
    }

    private static String extractKey(NamespacedKey key) {
        return "minecraft".equals(key.getNamespace()) ? key.getKey() : key.asString();
    }
}
