package com.aether.sky.core.command;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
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
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.aether.sky.core.command.CoreIslandPlayerCommands.send;

/**
 * Baseline role, guest, member override, template, and environment setting subcommands
 * installed on behalf of {@link GameModeAddon}s opting into core player commands.
 */
final class CoreIslandPermissionCommands {

    private final AetherSkyProvider api;

    CoreIslandPermissionCommands(AetherSkyProvider api) {
        this.api = api;
    }

    @Sub(value = "island settings", category = "management", desc = "cmd.settings")
    @Perm(value = SkyPermissions.PLAYER_SETTINGS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int settingsCommand(Player actor, GameModeAddon gm) {
        return openSettingsUi(api, gm, actor);
    }

    @Sub(value = "access perm", category = "management", desc = "cmd.perms")
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int permsCommand(Player actor, GameModeAddon gm) {
        return openPermsUi(api, gm, actor);
    }

    @Sub(value = "access templates", category = "management", desc = "cmd.templates")
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templatesCommand(Player actor, GameModeAddon gm) {
        return listTemplates(api, gm, actor, true);
    }

    @Sub(value = "access role", usage = "access role <list|info|create|delete|assign|set>", category = "management", desc = "cmd.role")
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleCommand(Player actor, GameModeAddon gm) {
        return showRoleList(api, gm, actor);
    }

    @Sub(value = "access role list", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleListCommand(Player actor, GameModeAddon gm) {
        return showRoleList(api, gm, actor);
    }

    @Sub(value = "access role info <role>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleInfoCommand(Player actor, GameModeAddon gm, String role) {
        return showRoleInfo(api, gm, actor, role);
    }

    @Sub(value = "access role create <name> <priority>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleCreateCommand(
            Player actor,
            GameModeAddon gm,
            String name,
            @Arg(min = 0, max = 1000) int priority
    ) {
        return createRole(api, gm, actor, name, priority);
    }

    @Sub(value = "access role delete <name>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleDeleteCommand(Player actor, GameModeAddon gm, String name) {
        return deleteRole(api, gm, actor, name);
    }

    @Sub(value = "access role assign <player> <role>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleAssignCommand(
            Player actor,
            GameModeAddon gm,
            @Arg(suggest = "online_players") String player,
            String role
    ) {
        return assignRole(api, gm, actor, player, role);
    }

    @Sub(value = "access role set <role> <permission> <state>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int roleSetCommand(
            Player actor,
            GameModeAddon gm,
            String role,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return setRolePerm(api, gm, actor, role, permission, state);
    }

    @Sub(value = "access guest list", usage = "access guest <list|set>", category = "management", desc = "cmd.guest")
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int guestListCommand(Player actor, GameModeAddon gm) {
        return showGuestPerms(api, gm, actor);
    }

    @Sub(value = "access guest set <permission> <state>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int guestSetCommand(
            Player actor,
            GameModeAddon gm,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return setGuestPerm(api, gm, actor, permission, state);
    }

    @Sub(value = "access perm set <player> <permission> <state>", usage = "access perm set <player> <perm> <state>", category = "management", desc = "cmd.member")
    @Perm(value = SkyPermissions.PLAYER_ROLE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int memberSetCommand(
            Player actor,
            GameModeAddon gm,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return setMemberPerm(api, gm, actor, player, permission, state);
    }

    @Sub(value = "access template", usage = "access template <list|create|info|delete|apply>", category = "management", desc = "cmd.template")
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateCommand(Player actor, GameModeAddon gm) {
        return listTemplates(api, gm, actor, true);
    }

    @Sub(value = "access template list", hidden = true)
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateListCommand(Player actor, GameModeAddon gm) {
        return listTemplates(api, gm, actor, false);
    }

    @Sub(value = "access template create <key> <scope>", hidden = true)
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateCreateCommand(
            Player actor,
            GameModeAddon gm,
            NamespacedKey key,
            TemplateScope scope
    ) {
        return createTemplate(api, gm, actor, extractKey(key), scope);
    }

    @Sub(value = "access template info <template>", hidden = true)
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateInfoCommand(Player player, @Arg(suggest = "sky:templates") NamespacedKey template) {
        String key = extractKey(template);
        var found = api.templates().findTemplate(key, player.getUniqueId());
        if (found.isEmpty()) {
            send(api, player, "player-cmd.template-unknown", "template", key);
            return 0;
        }
        var info = found.get();
        send(api, player, "player-cmd.template-info", "template", info.key(), "name", info.displayName(),
                "scope", CoreIslandPlayerCommands.label(api, player, "template-scope", info.scope()),
                "entries", info.entries().size());
        return 1;
    }

    @Sub(value = "access template delete <template>", hidden = true)
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateDeleteCommand(
            Player actor,
            GameModeAddon gm,
            @Arg(suggest = "sky:templates") NamespacedKey template
    ) {
        return deleteTemplate(api, gm, actor, extractKey(template));
    }

    @Sub(value = "access template apply <scope> <target> <template> <mode>", hidden = true)
    @Perm(value = SkyPermissions.PERK_TEMPLATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int templateApplyCommand(
            Player actor,
            GameModeAddon gm,
            TemplateScope scope,
            String target,
            @Arg(suggest = "sky:templates") NamespacedKey template,
            TemplateBindingMode mode
    ) {
        return applyTemplate(api, gm, actor, scope, target, extractKey(template), mode);
    }

    @Sub(value = "island setting", usage = "island setting <list|set>", category = "management", desc = "cmd.setting")
    @Perm(value = SkyPermissions.PLAYER_SETTINGS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int settingCommand(Player actor, GameModeAddon gm) {
        return openSettingsUi(api, gm, actor);
    }

    @Sub(value = "island setting list", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_SETTINGS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int settingListCommand(Player actor, GameModeAddon gm) {
        return listSettings(api, gm, actor);
    }

    @Sub(value = "island setting set <setting> <value>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_SETTINGS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int settingSetCommand(
            Player actor,
            GameModeAddon gm,
            @Arg(suggest = "sky:settings") String setting,
            boolean value
    ) {
        return setSetting(api, gm, actor, setting, value);
    }

    private static int openSettingsUi(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openSettingsMenu(p, isl.get());
            return 1;
        }
        return listSettings(api, gm, p);
    }

    private static int openPermsUi(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openPermissionsMenu(p, isl.get(), null);
            return 1;
        }
        return showRoleList(api, gm, p);
    }

    private static int showRoleList(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    private static int showRoleInfo(AetherSkyProvider api, GameModeAddon gm, Player p, String roleName) {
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

    private static int createRole(AetherSkyProvider api, GameModeAddon gm, Player p, String name, int prio) {
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        api.islandPermissions().createRole(isl.get(), name, prio)
                .thenRun(() -> send(api, p, "player-cmd.role-created", "role", name));
        return 1;
    }

    private static int deleteRole(AetherSkyProvider api, GameModeAddon gm, Player p, String name) {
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

    private static int assignRole(AetherSkyProvider api, GameModeAddon gm, Player p, String target, String roleName) {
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
            AetherSkyProvider api, GameModeAddon gm, Player p, String roleName, String permRaw, TriState state
    ) {
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<IslandRole> role = findRole(isl.get(), roleName);
        Optional<IslandPermission> perm = findPermission(api, permRaw);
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

    private static int showGuestPerms(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    private static int setGuestPerm(AetherSkyProvider api, GameModeAddon gm, Player p, String permRaw, TriState state) {
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<IslandPermission> perm = findPermission(api, permRaw);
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
            AetherSkyProvider api, GameModeAddon gm, Player p, String target, String permRaw, TriState state
    ) {
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_ROLES);
        if (isl.isEmpty()) return 0;
        Optional<UUID> tid = api.players().resolveUuid(target);
        Optional<IslandPermission> perm = findPermission(api, permRaw);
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

    private static int listTemplates(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    private static int createTemplate(AetherSkyProvider api, GameModeAddon gm, Player p, String key, TemplateScope scope) {
        if (CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_TEMPLATES).isEmpty()) {
            return 0;
        }
        api.templates().createTemplate(key, key, scope, TemplateSource.PLAYER_CUSTOM, p.getUniqueId(), new LinkedHashMap<>())
                .thenRun(() -> send(api, p, "player-cmd.template-created", "template", key));
        return 1;
    }

    private static int deleteTemplate(AetherSkyProvider api, GameModeAddon gm, Player p, String key) {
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
            AetherSkyProvider api, GameModeAddon gm, Player p,
            TemplateScope scope, String target, String tplKey, TemplateBindingMode mode
    ) {
        Optional<Island> isl = CoreIslandPlayerCommands.requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_TEMPLATES);
        if (isl.isEmpty()) return 0;
        Optional<PermissionTemplate> tpl = api.templates().findTemplate(tplKey, p.getUniqueId());
        if (tpl.isEmpty()) {
            send(api, p, "player-cmd.template-unknown", "template", tplKey);
            return 0;
        }
        CompletableFuture<Void> application;
        switch (scope) {
            case GUEST -> application = api.templates().applyToGuest(isl.get(), tpl.get().id(), mode);
            case SETTING -> application = api.templates().applyToSettings(isl.get(), tpl.get().id(), mode);
            case ROLE -> {
                Optional<IslandRole> role = findRole(isl.get(), target);
                if (role.isEmpty()) {
                    send(api, p, "player-cmd.role-unknown", "role", target);
                    return 0;
                }
                application = api.templates().applyToRole(isl.get(), role.get().id(), tpl.get().id(), mode);
            }
            case MEMBER -> {
                Optional<UUID> tid = api.players().resolveUuid(target);
                if (tid.isEmpty()) {
                    send(api, p, "player-cmd.player-unknown", "player", target);
                    return 0;
                }
                application = api.templates().applyToMember(isl.get(), tid.get(), tpl.get().id(), mode);
            }
            default -> throw new IllegalStateException("Unexpected scope " + scope);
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

    private static int listSettings(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> isl = CoreIslandPlayerCommands.resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        send(api, p, "player-cmd.settings-header");
        for (IslandSetting setting : api.permissions().allSettings()) {
            boolean val = isl.get().permissions().getSetting(setting);
            send(api, p, (val ? "player-cmd.setting-enabled" : "player-cmd.setting-disabled"), "setting", setting.key().getKey());
        }
        return 1;
    }

    private static int setSetting(AetherSkyProvider api, GameModeAddon gm, Player p, String rawKey, boolean value) {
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

    private static String extractKey(NamespacedKey key) {
        return "minecraft".equals(key.getNamespace()) ? key.getKey() : key.asString();
    }
}
