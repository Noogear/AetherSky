package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoopPolicy;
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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Permission roles, guest flags, member overrides, custom templates, and environment setting subcommands.
 */
final class ClassicPermissionSubcommands {

    private final CommandHelpers h;
    private final AetherSkyProvider api;
    private final MessageBundle messages;

    ClassicPermissionSubcommands(CommandHelpers h) {
        this.h = h;
        this.api = h.api;
        this.messages = h.messages;
    }

    LiteralArgumentBuilder<CommandSourceStack> buildRoleSubcommand() {
        SuggestionProvider<CommandSourceStack> permSug = h.permissionSuggestions();
        SuggestionProvider<CommandSourceStack> stateSug = h.stateSuggestions();
        SuggestionProvider<CommandSourceStack> grpSug = h.groupSuggestions(false);
        return Commands.literal("role")
                .executes(c -> showRoleList(c.getSource()))
                .then(Commands.literal("list").executes(c -> showRoleList(c.getSource())))
                .then(Commands.literal("info")
                        .then(Commands.argument("role", StringArgumentType.word())
                                .executes(c -> showRoleInfo(c.getSource(), StringArgumentType.getString(c, "role"), null))
                                .then(Commands.argument("group", StringArgumentType.word())
                                        .suggests(grpSug)
                                        .executes(c -> showRoleInfo(c.getSource(),
                                                StringArgumentType.getString(c, "role"),
                                                StringArgumentType.getString(c, "group"))))))
                .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(Commands.argument("priority", IntegerArgumentType.integer(0, 1000))
                                        .executes(c -> createRole(c.getSource(),
                                                StringArgumentType.getString(c, "name"),
                                                IntegerArgumentType.getInteger(c, "priority"))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> deleteRole(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("assign")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(h.onlinePlayers())
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .executes(c -> assignRole(c.getSource(),
                                                StringArgumentType.getString(c, "player"),
                                                StringArgumentType.getString(c, "role"))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("role", StringArgumentType.word())
                                .then(Commands.argument("permission", StringArgumentType.word())
                                        .suggests(permSug)
                                        .then(Commands.argument("state", StringArgumentType.word())
                                                .suggests(stateSug)
                                                .executes(c -> setRolePerm(c.getSource(),
                                                        StringArgumentType.getString(c, "role"),
                                                        StringArgumentType.getString(c, "permission"),
                                                        StringArgumentType.getString(c, "state")))))));
    }

    LiteralArgumentBuilder<CommandSourceStack> buildGuestSubcommand() {
        return Commands.literal("guest")
                .then(Commands.literal("list")
                        .executes(c -> showGuestPerms(c.getSource(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .suggests(h.groupSuggestions(false))
                                .executes(c -> showGuestPerms(c.getSource(), StringArgumentType.getString(c, "group")))))
                .then(Commands.literal("set")
                        .then(Commands.argument("permission", StringArgumentType.word())
                                .suggests(h.permissionSuggestions())
                                .then(Commands.argument("state", StringArgumentType.word())
                                        .suggests(h.stateSuggestions())
                                        .executes(c -> setGuestPerm(c.getSource(),
                                                StringArgumentType.getString(c, "permission"),
                                                StringArgumentType.getString(c, "state"))))));
    }

    LiteralArgumentBuilder<CommandSourceStack> buildMemberSubcommand() {
        return Commands.literal("member")
                .then(Commands.literal("perm")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(h.onlinePlayers())
                                .executes(c -> showMemberPerms(c.getSource(), StringArgumentType.getString(c, "player"), null))
                                .then(Commands.argument("group", StringArgumentType.word())
                                        .suggests(h.groupSuggestions(false))
                                        .executes(c -> showMemberPerms(c.getSource(),
                                                StringArgumentType.getString(c, "player"),
                                                StringArgumentType.getString(c, "group"))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(h.onlinePlayers())
                                .then(Commands.argument("permission", StringArgumentType.word())
                                        .suggests(h.permissionSuggestions())
                                        .then(Commands.argument("state", StringArgumentType.word())
                                                .suggests(h.stateSuggestions())
                                                .executes(c -> setMemberPerm(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        StringArgumentType.getString(c, "permission"),
                                                        StringArgumentType.getString(c, "state")))))));
    }

    LiteralArgumentBuilder<CommandSourceStack> buildTemplateSubcommand() {
        SuggestionProvider<CommandSourceStack> scopeSug = (c, b) -> {
            for (TemplateScope s : TemplateScope.values()) {
                b.suggest(s.name().toLowerCase(Locale.ROOT));
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> modeSug = (c, b) -> {
            b.suggest("linked").suggest("snapshot");
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> tplSug = h.templateSuggestions();
        SuggestionProvider<CommandSourceStack> flagSug = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (IslandPermission perm : api.permissions().allPermissions()) {
                if (perm.key().getKey().startsWith(rem)) {
                    b.suggest(perm.key().getKey());
                }
            }
            for (IslandSetting s : api.permissions().allSettings()) {
                if (s.key().getKey().startsWith(rem)) {
                    b.suggest(s.key().getKey());
                }
            }
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> anyGrpSug = (c, b) -> {
            String rem = b.getRemainingLowerCase();
            for (FlagGroup g : api.permissions().allGroups()) {
                if (g.id().getKey().startsWith(rem)) {
                    b.suggest(g.id().getKey());
                }
            }
            return b.buildFuture();
        };

        return Commands.literal("template")
                .executes(c -> listTemplates(c.getSource()))
                .then(Commands.literal("list").executes(c -> listTemplates(c.getSource())))
                .then(Commands.literal("create")
                        .then(Commands.argument("key", ArgumentTypes.namespacedKey())
                                .then(Commands.argument("scope", StringArgumentType.word())
                                        .suggests(scopeSug)
                                        .executes(c -> createTemplate(c.getSource(),
                                                CommandHelpers.extractTemplateKey(c.getArgument("key", NamespacedKey.class)),
                                                StringArgumentType.getString(c, "scope"), null))
                                        .then(Commands.argument("from", ArgumentTypes.namespacedKey())
                                                .suggests(tplSug)
                                                .executes(c -> createTemplate(c.getSource(),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("key", NamespacedKey.class)),
                                                        StringArgumentType.getString(c, "scope"),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("from", NamespacedKey.class))))))))
                .then(Commands.literal("info")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                .suggests(tplSug)
                                .executes(c -> showTemplateInfo(c.getSource(),
                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)), null))
                                .then(Commands.argument("group", StringArgumentType.word())
                                        .suggests(anyGrpSug)
                                        .executes(c -> showTemplateInfo(c.getSource(),
                                                CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                StringArgumentType.getString(c, "group"))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                .suggests(tplSug)
                                .then(Commands.argument("flag", StringArgumentType.word())
                                        .suggests(flagSug)
                                        .then(Commands.argument("state", StringArgumentType.word())
                                                .suggests(h.stateSuggestions())
                                                .executes(c -> setTemplateFlag(c.getSource(),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                        StringArgumentType.getString(c, "flag"),
                                                        StringArgumentType.getString(c, "state")))))))
                .then(Commands.literal("rename")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                .suggests(tplSug)
                                .then(Commands.argument("newKey", ArgumentTypes.namespacedKey())
                                        .executes(c -> {
                                            String nk = CommandHelpers.extractTemplateKey(c.getArgument("newKey", NamespacedKey.class));
                                            return renameTemplate(c.getSource(),
                                                    CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)), nk, nk);
                                        })
                                        .then(Commands.argument("displayName", StringArgumentType.greedyString())
                                                .executes(c -> renameTemplate(c.getSource(),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("newKey", NamespacedKey.class)),
                                                        StringArgumentType.getString(c, "displayName")))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                .suggests(tplSug)
                                .executes(c -> deleteTemplate(c.getSource(),
                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class))))))
                .then(Commands.literal("apply")
                        .then(Commands.argument("scope", StringArgumentType.word())
                                .suggests(scopeSug)
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                                .suggests(tplSug)
                                                .then(Commands.argument("mode", StringArgumentType.word())
                                                        .suggests(modeSug)
                                                        .executes(c -> applyTemplate(c.getSource(),
                                                                StringArgumentType.getString(c, "scope"),
                                                                StringArgumentType.getString(c, "target"),
                                                                CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                                StringArgumentType.getString(c, "mode"))))))));
    }

    LiteralArgumentBuilder<CommandSourceStack> buildSettingSubcommand() {
        return Commands.literal("setting")
                .executes(c -> openSettingsOrList(c.getSource(), null))
                .then(Commands.literal("list")
                        .executes(c -> listSettings(c.getSource(), null))
                        .then(Commands.argument("group", StringArgumentType.word())
                                .suggests(h.groupSuggestions(true))
                                .executes(c -> listSettings(c.getSource(), StringArgumentType.getString(c, "group")))))
                .then(Commands.literal("set")
                        .then(Commands.argument("setting", StringArgumentType.word())
                                .suggests(h.settingSuggestions())
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(c -> setSetting(c.getSource(),
                                                StringArgumentType.getString(c, "setting"),
                                                BoolArgumentType.getBool(c, "value"))))));
    }

    private int openSettingsOrList(CommandSourceStack src, @Nullable String group) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        if (group == null && api.ui().isAvailable()) {
            api.ui().openSettingsMenu(p, isl.get());
            return 1;
        }
        return listSettings(src, group);
    }

    private int createRole(CommandSourceStack src, String name, int priority) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES).ifPresent(isl ->
                api.islands().createRole(isl, name, priority).thenAccept(role ->
                        messages.send(p, "role.created", Placeholder.unparsed("role", role.name()))));
        return 1;
    }

    private int deleteRole(CommandSourceStack src, String name) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) {
            return 1;
        }
        Optional<IslandRole> role = isl.get().membership().roleByName(name);
        if (role.isEmpty()) {
            messages.send(p, "role.unknown-role", Placeholder.unparsed("role", name));
            return 1;
        }
        api.islands().deleteRole(isl.get(), role.get().id()).thenRun(() ->
                messages.send(p, "role.deleted", Placeholder.unparsed("role", name)));
        return 1;
    }

    private int assignRole(CommandSourceStack src, String targetName, String roleName) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        if (role.isEmpty()) {
            messages.send(p, "role.unknown-role", Placeholder.unparsed("role", roleName));
            return 1;
        }
        api.islands().assignRole(isl.get(), targetId, role.get().id())
                .thenRun(() -> messages.send(p, "role.assigned",
                        Placeholder.unparsed("player", targetName),
                        Placeholder.unparsed("role", roleName)));
        return 1;
    }

    private int setRolePerm(CommandSourceStack src, String roleName, String permRaw, String stateRaw) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) {
            return 1;
        }
        Optional<IslandRole> role = isl.get().membership().roleByName(roleName);
        if (role.isEmpty()) {
            messages.send(p, "role.unknown-role", Placeholder.unparsed("role", roleName));
            return 1;
        }
        Optional<IslandPermission> perm = api.permissions().getPermission(permRaw);
        if (perm.isEmpty()) {
            messages.send(p, "role.unknown-permission");
            return 1;
        }
        TriState state = CommandHelpers.parseTriState(stateRaw);
        api.islands().setRolePermission(isl.get(), role.get().id(), perm.get(), state);
        messages.send(p, "role.perm-updated",
                Placeholder.unparsed("role", roleName),
                Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm.get())),
                Placeholder.component("state", h.triStateComponent(p.locale(), state)));
        return 1;
    }

    private int showRoleList(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        String cmd = "/" + h.addon.primaryCommand();
        messages.send(p, "role.list-header");
        messages.send(p, "role.owner-entry",
                Placeholder.unparsed("owner", h.resolveDisplayName(isl.owner())),
                Placeholder.component("members", messages.render(p.locale(), "role.members-button")
                        .clickEvent(ClickEvent.runCommand(cmd + " members"))));
        isl.membership().roles().stream()
                .sorted(Comparator.comparingInt(IslandRole::priority).reversed())
                .forEach(role -> messages.send(p, "role.list-entry",
                        Placeholder.unparsed("role", role.name()),
                        Placeholder.unparsed("priority", String.valueOf(role.priority())),
                        Placeholder.component("template", resolveTemplateLabel(p.locale(), role.linkedTemplateId(), "common.role-custom")),
                        Placeholder.component("inspect", messages.render(p.locale(), "role.inspect-button")
                                .clickEvent(ClickEvent.runCommand(cmd + " role info " + role.name())))));
        IslandCoopPolicy policy = api.islands().getEffectiveCoopPolicy(isl);
        messages.send(p, "role.coop-entry",
                Placeholder.unparsed("template", policy.defaultTemplateKey() != null ? policy.defaultTemplateKey() : "roles/coop"),
                Placeholder.component("duration", h.formatMinutesComponent(p.locale(), policy.defaultDurationMinutes())),
                Placeholder.component("owner_offline", h.boolComponent(p.locale(), Boolean.TRUE.equals(policy.revokeOnOwnerOffline()))),
                Placeholder.component("team_offline", h.boolComponent(p.locale(), Boolean.TRUE.equals(policy.revokeOnAllMembersOffline()))),
                Placeholder.component("manage", messages.render(p.locale(), "role.manage-button").clickEvent(ClickEvent.runCommand(cmd + " coop list"))),
                Placeholder.component("policy", messages.render(p.locale(), "role.policy-button").clickEvent(ClickEvent.runCommand(cmd + " coop policy"))));
        messages.send(p, "role.guest-entry",
                Placeholder.component("template", resolveTemplateLabel(p.locale(), isl.guestLinkedTemplateId(), "common.role-custom")),
                Placeholder.component("inspect", messages.render(p.locale(), "role.inspect-button").clickEvent(ClickEvent.runCommand(cmd + " guest list"))));
        return 1;
    }

    private Component resolveTemplateLabel(Locale locale, @Nullable UUID templateId, String customFallbackKey) {
        if (templateId == null) {
            return messages.render(locale, customFallbackKey);
        }
        return api.templates().getTemplate(templateId)
                .<Component>map(t -> Component.text(t.key()))
                .orElseGet(() -> messages.render(locale, "common.role-linked"));
    }

    private int showRoleInfo(CommandSourceStack src, String roleName, @Nullable String groupKey) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Optional<IslandRole> roleOpt = islOpt.get().membership().roleByName(roleName);
        if (roleOpt.isEmpty()) {
            messages.send(p, "role.unknown-role", Placeholder.unparsed("role", roleName));
            return 1;
        }
        IslandRole role = roleOpt.get();
        FlagGroup group = h.resolveGroup(groupKey, false);
        messages.send(p, "role.info-header",
                Placeholder.unparsed("role", role.name()),
                Placeholder.component("group", h.localizedGroupName(p.locale(), group)));
        String cmd = "/" + h.addon.primaryCommand();
        p.sendMessage(h.renderGroupTabs(p, cmd + " role info " + role.name(), group, false));
        for (IslandPermission perm : api.permissions().allPermissions()) {
            if (perm.group().equals(group)) {
                TriState state = islOpt.get().permissions().getRolePermission(role.id(), perm);
                messages.send(p, "role.info-entry",
                        Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm)),
                        Placeholder.component("state", h.triStateComponent(p.locale(), state)),
                        Placeholder.component("buttons", h.triStateButtons(p.locale(), cmd + " role set " + role.name() + " " + perm.key().getKey(), state)));
            }
        }
        return 1;
    }

    private int showGuestPerms(CommandSourceStack src, @Nullable String groupKey) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        FlagGroup group = h.resolveGroup(groupKey, false);
        messages.send(p, "guest.list-header", Placeholder.component("group", h.localizedGroupName(p.locale(), group)));
        String cmd = "/" + h.addon.primaryCommand();
        p.sendMessage(h.renderGroupTabs(p, cmd + " guest list", group, false));
        for (IslandPermission perm : api.permissions().allPermissions()) {
            if (perm.group().equals(group)) {
                TriState state = islOpt.get().permissions().getGuestPermission(perm);
                messages.send(p, "guest.list-entry",
                        Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm)),
                        Placeholder.component("state", h.triStateComponent(p.locale(), state)),
                        Placeholder.component("default", messages.render(p.locale(), perm.defaultGuest() ? "common.state-allow" : "common.state-deny")),
                        Placeholder.component("buttons", h.triStateButtons(p.locale(), cmd + " guest set " + perm.key().getKey(), state)));
            }
        }
        return 1;
    }

    private int setGuestPerm(CommandSourceStack src, String permRaw, String stateRaw) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) {
            return 1;
        }
        Optional<IslandPermission> perm = api.permissions().getPermission(permRaw);
        if (perm.isEmpty()) {
            messages.send(p, "guest.unknown-permission");
            return 1;
        }
        TriState state = CommandHelpers.parseTriState(stateRaw);
        api.islands().setGuestPermission(isl.get(), perm.get(), state);
        messages.send(p, "guest.perm-updated",
                Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm.get())),
                Placeholder.component("state", h.triStateComponent(p.locale(), state)));
        return 1;
    }

    private int showMemberPerms(CommandSourceStack src, String targetName, @Nullable String groupKey) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        Island isl = islOpt.get();
        if (isl.membership().member(targetId).isEmpty()) {
            messages.send(p, "member.not-member", Placeholder.unparsed("player", targetName));
            return 1;
        }
        FlagGroup group = h.resolveGroup(groupKey, false);
        messages.send(p, "member.perm-header",
                Placeholder.unparsed("player", h.resolveDisplayName(targetId)),
                Placeholder.component("group", h.localizedGroupName(p.locale(), group)));
        String cmd = "/" + h.addon.primaryCommand();
        p.sendMessage(h.renderGroupTabs(p, cmd + " member perm " + targetName, group, false));
        for (IslandPermission perm : api.permissions().allPermissions()) {
            if (perm.group().equals(group)) {
                TriState override = isl.permissions().getMemberOverride(targetId, perm);
                boolean eff = isl.permissions().hasPermission(targetId, perm);
                messages.send(p, "member.perm-entry",
                        Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm)),
                        Placeholder.component("state", h.triStateComponent(p.locale(), override)),
                        Placeholder.component("effective", messages.render(p.locale(), eff ? "common.state-allow" : "common.state-deny")),
                        Placeholder.component("buttons", h.triStateButtons(p.locale(), cmd + " member set " + targetName + " " + perm.key().getKey(), override)));
            }
        }
        return 1;
    }

    private int setMemberPerm(CommandSourceStack src, String targetName, String permRaw, String stateRaw) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        if (isl.get().membership().member(targetId).isEmpty()) {
            messages.send(p, "member.not-member", Placeholder.unparsed("player", targetName));
            return 1;
        }
        Optional<IslandPermission> perm = api.permissions().getPermission(permRaw);
        if (perm.isEmpty()) {
            messages.send(p, "role.unknown-permission");
            return 1;
        }
        TriState state = CommandHelpers.parseTriState(stateRaw);
        api.islands().setMemberOverride(isl.get(), targetId, perm.get(), state);
        messages.send(p, "member.perm-updated",
                Placeholder.unparsed("player", h.resolveDisplayName(targetId)),
                Placeholder.component("perm", h.localizedPermissionName(p.locale(), perm.get())),
                Placeholder.component("state", h.triStateComponent(p.locale(), state)));
        return 1;
    }

    private int listTemplates(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        messages.send(p, "template.presets-header");
        for (PermissionTemplate tpl : api.templates().listPresets()) {
            sendTemplateListEntry(p, tpl, "template.preset-entry");
        }
        var own = api.templates().listOwnerTemplates(p.getUniqueId());
        if (!own.isEmpty()) {
            messages.send(p, "template.own-header");
            for (PermissionTemplate tpl : own) {
                sendTemplateListEntry(p, tpl, "template.own-entry");
            }
        }
        return 1;
    }

    private void sendTemplateListEntry(Player p, PermissionTemplate tpl, String key) {
        Component viewBtn = messages.render(p.locale(), "template.view-button")
                .clickEvent(ClickEvent.runCommand("/" + h.addon.primaryCommand() + " template info " + tpl.key()));
        messages.send(p, key,
                Placeholder.unparsed("key", tpl.key()),
                Placeholder.unparsed("scope", tpl.scope().name()),
                Placeholder.unparsed("name", tpl.displayName()),
                Placeholder.component("view", viewBtn));
    }

    private @Nullable PermissionTemplate requireEditableTemplate(Player p, String key) {
        Optional<PermissionTemplate> tplOpt = api.templates().findTemplate(key, p.getUniqueId());
        if (tplOpt.isEmpty()) {
            messages.send(p, "template.unknown", Placeholder.unparsed("template", key));
            return null;
        }
        PermissionTemplate tpl = tplOpt.get();
        if (tpl.source() == TemplateSource.SERVER_PRESET) {
            messages.send(p, "template.preset-protected", Placeholder.unparsed("command", h.addon.primaryCommand()));
            return null;
        }
        if (!p.getUniqueId().equals(tpl.ownerId())) {
            messages.send(p, "template.not-owner");
            return null;
        }
        return tpl;
    }

    private int createTemplate(CommandSourceStack src, String key, String scopeStr, @Nullable String fromKey) {
        Player p = (Player) src.getSender();
        TemplateScope scope = CommandHelpers.parseEnum(TemplateScope.class, scopeStr);
        if (scope == null) {
            messages.send(p, "template.invalid-scope");
            return 1;
        }
        if (api.templates().listOwnerTemplates(p.getUniqueId()).stream().anyMatch(t -> t.key().equalsIgnoreCase(key))) {
            messages.send(p, "template.already-exists", Placeholder.unparsed("key", key));
            return 1;
        }
        Map<NamespacedKey, TriState> entries = Map.of();
        if (fromKey != null) {
            Optional<PermissionTemplate> srcTpl = api.templates().findTemplate(fromKey, p.getUniqueId());
            if (srcTpl.isEmpty()) {
                messages.send(p, "template.unknown", Placeholder.unparsed("template", fromKey));
                return 1;
            }
            if (srcTpl.get().scope() != scope) {
                messages.send(p, "template.scope-mismatch",
                        Placeholder.unparsed("source_scope", srcTpl.get().scope().name()),
                        Placeholder.unparsed("scope", scope.name()));
                return 1;
            }
            entries = Map.copyOf(srcTpl.get().entries());
        }
        api.templates().createTemplate(key, key, scope, TemplateSource.PLAYER_CUSTOM, p.getUniqueId(), entries)
                .thenAccept(tpl -> messages.send(p, "template.created",
                        Placeholder.unparsed("key", tpl.key()),
                        Placeholder.unparsed("scope", tpl.scope().name())));
        return 1;
    }

    private int showTemplateInfo(CommandSourceStack src, String templateKey, @Nullable String groupKey) {
        Player p = (Player) src.getSender();
        Optional<PermissionTemplate> tplOpt = api.templates().findTemplate(templateKey, p.getUniqueId());
        if (tplOpt.isEmpty()) {
            messages.send(p, "template.unknown", Placeholder.unparsed("template", templateKey));
            return 1;
        }
        PermissionTemplate tpl = tplOpt.get();
        boolean forSettings = tpl.scope() == TemplateScope.SETTING;
        FlagGroup group = h.resolveGroup(groupKey, forSettings);
        boolean editable = tpl.source() == TemplateSource.PLAYER_CUSTOM && p.getUniqueId().equals(tpl.ownerId());
        String cmd = "/" + h.addon.primaryCommand();
        Component actions = Component.empty();
        if (!editable) {
            String shortName = tpl.key().contains("/") ? tpl.key().substring(tpl.key().lastIndexOf('/') + 1) : tpl.key();
            actions = messages.render(p.locale(), "template.clone-button")
                    .clickEvent(ClickEvent.runCommand(cmd + " template create custom_" + shortName + " "
                            + tpl.scope().name().toLowerCase(Locale.ROOT) + " " + tpl.key()));
        }
        messages.send(p, "template.info-header",
                Placeholder.unparsed("key", tpl.key()),
                Placeholder.unparsed("scope", tpl.scope().name()),
                Placeholder.unparsed("source", tpl.source().name()),
                Placeholder.component("group", h.localizedGroupName(p.locale(), group)),
                Placeholder.component("actions", actions));
        p.sendMessage(h.renderGroupTabs(p, cmd + " template info " + tpl.key(), group, forSettings));

        if (forSettings) {
            for (IslandSetting s : api.permissions().allSettings()) {
                if (s.group().equals(group)) {
                    sendTemplateFlagLine(p, tpl, s.key(), h.localizedSettingName(p.locale(), s), editable);
                }
            }
        } else {
            for (IslandPermission perm : api.permissions().allPermissions()) {
                if (perm.group().equals(group)) {
                    sendTemplateFlagLine(p, tpl, perm.key(), h.localizedPermissionName(p.locale(), perm), editable);
                }
            }
        }
        return 1;
    }

    private void sendTemplateFlagLine(Player p, PermissionTemplate tpl, NamespacedKey key, Component label, boolean editable) {
        TriState state = tpl.entries().getOrDefault(key, TriState.INHERIT);
        if (editable) {
            Component buttons = h.triStateButtons(p.locale(), "/" + h.addon.primaryCommand() + " template set " + tpl.key() + " " + key.getKey(), state);
            messages.send(p, "template.info-entry",
                    Placeholder.component("flag", label),
                    Placeholder.component("state", h.triStateComponent(p.locale(), state)),
                    Placeholder.component("buttons", buttons));
        } else {
            messages.send(p, "template.info-entry-readonly",
                    Placeholder.component("flag", label),
                    Placeholder.component("state", h.triStateComponent(p.locale(), state)));
        }
    }

    private int setTemplateFlag(CommandSourceStack src, String templateKey, String flagRaw, String stateRaw) {
        Player p = (Player) src.getSender();
        PermissionTemplate tpl = requireEditableTemplate(p, templateKey);
        if (tpl == null) {
            return 1;
        }
        NamespacedKey flagKey;
        Component flagLabel;
        if (tpl.scope() == TemplateScope.SETTING) {
            Optional<IslandSetting> setting = api.permissions().getSetting(flagRaw);
            if (setting.isEmpty()) {
                messages.send(p, "template.unknown-flag");
                return 1;
            }
            flagKey = setting.get().key();
            flagLabel = h.localizedSettingName(p.locale(), setting.get());
        } else {
            Optional<IslandPermission> perm = api.permissions().getPermission(flagRaw);
            if (perm.isEmpty()) {
                messages.send(p, "template.unknown-flag");
                return 1;
            }
            flagKey = perm.get().key();
            flagLabel = h.localizedPermissionName(p.locale(), perm.get());
        }
        TriState state = CommandHelpers.parseTriState(stateRaw);
        Map<NamespacedKey, TriState> updated = new LinkedHashMap<>(tpl.entries());
        if (state == TriState.INHERIT) {
            updated.remove(flagKey);
        } else {
            updated.put(flagKey, state);
        }
        api.templates().updateTemplate(tpl.id(), updated).thenRun(() ->
                messages.send(p, "template.updated",
                        Placeholder.unparsed("key", tpl.key()),
                        Placeholder.component("flag", flagLabel),
                        Placeholder.component("state", h.triStateComponent(p.locale(), state))));
        return 1;
    }

    private int renameTemplate(CommandSourceStack src, String oldKey, String newKey, String displayName) {
        Player p = (Player) src.getSender();
        PermissionTemplate tpl = requireEditableTemplate(p, oldKey);
        if (tpl == null) {
            return 1;
        }
        String previousKey = tpl.key();
        api.templates().renameTemplate(tpl.id(), newKey, displayName).whenComplete((renamed, err) -> {
            if (err != null) {
                messages.send(p, "template.already-exists", Placeholder.unparsed("key", newKey));
                return;
            }
            messages.send(p, "template.renamed",
                    Placeholder.unparsed("old", previousKey),
                    Placeholder.unparsed("key", renamed.key()),
                    Placeholder.unparsed("name", renamed.displayName()));
        });
        return 1;
    }

    private int deleteTemplate(CommandSourceStack src, String templateKey) {
        Player p = (Player) src.getSender();
        PermissionTemplate tpl = requireEditableTemplate(p, templateKey);
        if (tpl == null) {
            return 1;
        }
        api.templates().deleteTemplate(tpl.id()).thenRun(() ->
                messages.send(p, "template.deleted", Placeholder.unparsed("key", tpl.key())));
        return 1;
    }

    private int applyTemplate(CommandSourceStack src, String scopeStr, String target, String templateKey, String modeStr) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_TEMPLATES);
        if (isl.isEmpty()) {
            return 1;
        }
        Optional<PermissionTemplate> tpl = api.templates().findTemplate(templateKey, p.getUniqueId());
        if (tpl.isEmpty()) {
            messages.send(p, "template.unknown", Placeholder.unparsed("template", templateKey));
            return 1;
        }
        TemplateScope scope = CommandHelpers.parseEnum(TemplateScope.class, scopeStr);
        if (scope == null) {
            messages.send(p, "template.invalid-scope");
            return 1;
        }
        TemplateBindingMode mode = CommandHelpers.parseEnum(TemplateBindingMode.class, modeStr);
        if (mode == null) {
            messages.send(p, "template.invalid-mode");
            return 1;
        }
        Island island = isl.get();
        switch (scope) {
            case ROLE -> {
                Optional<IslandRole> role = island.membership().roleByName(target);
                if (role.isEmpty()) {
                    messages.send(p, "role.unknown-role", Placeholder.unparsed("role", target));
                    return 1;
                }
                api.templates().applyToRole(island, role.get().id(), tpl.get().id(), mode);
            }
            case MEMBER -> {
                UUID memberId = h.resolveKnownPlayer(p, target);
                if (memberId == null) {
                    return 1;
                }
                api.templates().applyToMember(island, memberId, tpl.get().id(), mode);
            }
            case GUEST -> api.templates().applyToGuest(island, tpl.get().id(), mode);
            case SETTING -> api.templates().applyToSettings(island, tpl.get().id(), mode);
        }
        messages.send(p, "template.applied",
                Placeholder.unparsed("template", tpl.get().key()),
                Placeholder.unparsed("mode", mode.name()),
                Placeholder.unparsed("scope", scope.name()),
                Placeholder.unparsed("target", target));
        return 1;
    }

    private int listSettings(CommandSourceStack src, @Nullable String groupKey) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        FlagGroup group = h.resolveGroup(groupKey, true);
        String cmd = "/" + h.addon.primaryCommand();
        messages.send(p, "setting.list-header", Placeholder.component("group", h.localizedGroupName(p.locale(), group)));
        p.sendMessage(h.renderGroupTabs(p, cmd + " setting list", group, true));
        for (IslandSetting setting : api.permissions().allSettings()) {
            if (!setting.group().equals(group)) {
                continue;
            }
            boolean val = islOpt.get().permissions().getSetting(setting);
            messages.send(p, "setting.list-entry",
                    Placeholder.component("setting", h.localizedSettingName(p.locale(), setting)),
                    Placeholder.component("state", messages.render(p.locale(), val ? "setting.state-on" : "setting.state-off")),
                    Placeholder.component("toggle", messages.render(p.locale(), "setting.toggle-button")
                            .clickEvent(ClickEvent.runCommand(cmd + " setting set " + setting.key().getKey() + " " + (!val)))));
        }
        return 1;
    }

    private int setSetting(CommandSourceStack src, String key, boolean val) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        Optional<IslandSetting> setting = api.permissions().getSetting(key);
        if (setting.isEmpty()) {
            messages.send(p, "setting.unknown");
            return 1;
        }
        api.islands().setSetting(isl.get(), setting.get(), val);
        messages.send(p, "setting.updated",
                Placeholder.component("setting", h.localizedSettingName(p.locale(), setting.get())),
                Placeholder.unparsed("value", String.valueOf(val)));
        return 1;
    }
}
