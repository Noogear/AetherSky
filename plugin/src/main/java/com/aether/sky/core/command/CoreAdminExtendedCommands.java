package com.aether.sky.core.command;

import com.aether.runtime.PaperMaterials;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.core.AetherSkyCore;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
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

    private final AetherSkyCore core;

    CoreAdminExtendedCommands(AetherSkyCore core) {
        this.core = core;
    }

    @Sub(value = "ban <player> <target>", category = "admin", desc = "cmd.admin.ban")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int banCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminBan(core, sender, player, target, true);
    }

    @Sub(value = "unban <player> <target>", category = "admin", desc = "cmd.admin.unban")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int unbanCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminBan(core, sender, player, target, false);
    }

    @Sub(value = "role <player> list", usage = "role <player> <list|create|delete|assign|set>", category = "admin", desc = "cmd.admin.role")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int roleListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminRoleList(core, sender, player);
    }

    @Sub(value = "role <player> create <name> <priority>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int roleCreateCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String name,
            @Arg(min = 0, max = 1000) int priority
    ) {
        return adminRoleCreate(core, sender, player, name, priority);
    }

    @Sub(value = "role <player> delete <name>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int roleDeleteCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String name) {
        return adminRoleDelete(core, sender, player, name);
    }

    @Sub(value = "role <player> assign <target> <role>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int roleAssignCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target,
            String role
    ) {
        return adminRoleAssign(core, sender, player, target, role);
    }

    @Sub(value = "role <player> set <role> <permission> <state>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int roleSetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String role,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return adminRoleSet(core, sender, player, role, permission, state);
    }

    @Sub(value = "guest <player> set <permission> <state>", category = "admin", desc = "cmd.admin.guest")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int guestSetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return adminGuestSet(core, sender, player, permission, state);
    }

    @Sub(value = "member <player> set <target> <permission> <state>", category = "admin", desc = "cmd.admin.member")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int memberSetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target,
            @Arg(suggest = "sky:permissions") String permission,
            TriState state
    ) {
        return adminMemberSet(core, sender, player, target, permission, state);
    }

    @Sub(value = "coop <player> list", usage = "coop <player> <list|add|remove>", category = "admin", desc = "cmd.admin.coop")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int coopListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminCoopList(core, sender, player);
    }

    @Sub(value = "coop <player> add <target>", hidden = true)
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int coopAddCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminCoopAdd(core, sender, player, target, null);
    }

    @Sub(value = "coop <player> add <target> <minutes>", hidden = true)
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int coopAddWithPlayerTargetMinutes(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target,
            @Arg(min = 0, max = 43200) int minutes
    ) {
        return adminCoopAdd(core, sender, player, target, minutes);
    }

    @Sub(value = "coop <player> remove <target>", hidden = true)
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int coopRemoveCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminCoopRemove(core, sender, player, target);
    }

    @Sub(value = "home <player> list", usage = "home <player> <list|set|delete>", category = "admin", desc = "cmd.admin.home")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int homeListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminHomeList(core, sender, player);
    }

    @Sub(value = "home <player> set <name>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int homeSetCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String name) {
        return adminHomeSet(core, sender, player, name);
    }

    @Sub(value = "home <player> delete <name>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int homeDeleteCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String name) {
        return adminHomeDelete(core, sender, player, name);
    }

    @Sub(value = "meta <player> list", usage = "meta <player> <list|get|set|remove>", category = "admin", desc = "cmd.admin.meta")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int metaListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminMetaList(core, sender, player);
    }

    @Sub(value = "meta <player> get <key>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int metaGetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            NamespacedKey key
    ) {
        return adminMetaGet(core, sender, player, key);
    }

    @Sub(value = "meta <player> set <key> <value...>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int metaSetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            NamespacedKey key,
            String value
    ) {
        return adminMetaSet(core, sender, player, key, value);
    }

    @Sub(value = "meta <player> remove <key>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int metaRemoveCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            NamespacedKey key
    ) {
        return adminMetaRemove(core, sender, player, key);
    }

    @Sub(value = "rules list", usage = "rules <list|check>", category = "admin", desc = "cmd.admin.rules")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int rulesListCommand(CommandSender sender) {
        return rulesList(core, sender, "interact", 1);
    }

    @Sub(value = "rules list <type>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int rulesListWithType(CommandSender sender, String type) {
        return rulesList(core, sender, type, 1);
    }

    @Sub(value = "rules list <type> <page>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int rulesListWithTypePage(CommandSender sender, String type, @Arg(min = 1, max = 500) int page) {
        return rulesList(core, sender, type, page);
    }

    @Sub(value = "rules check <material>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int rulesCheckCommand(CommandSender sender, String material) {
        return rulesCheck(core, sender, material);
    }

    @Sub(value = "perms", usage = "perms list", category = "admin", desc = "cmd.admin.perms")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int permsCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.permsList(core, sender, null);
    }

    @Sub(value = "perms list", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int permsListCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.permsList(core, sender, null);
    }

    @Sub(value = "perms list <group>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int permsListWithGroup(CommandSender sender, String group) {
        return CoreAdminExtendedHandlers.permsList(core, sender, group);
    }

    @Sub(value = "settings", usage = "settings list", category = "admin", desc = "cmd.admin.settings")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int settingsCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.settingsList(core, sender, null);
    }

    @Sub(value = "settings list", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int settingsListCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.settingsList(core, sender, null);
    }

    @Sub(value = "settings list <group>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int settingsListWithGroup(CommandSender sender, String group) {
        return CoreAdminExtendedHandlers.settingsList(core, sender, group);
    }

    @Sub(value = "preset list", usage = "preset <list|reload|create|set|delete>", category = "admin", desc = "cmd.admin.preset")
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int presetListCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.presetList(core, sender);
    }

    @Sub(value = "preset reload", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int presetReloadCommand(CommandSender sender) {
        return CoreAdminExtendedHandlers.presetReload(core, sender);
    }

    @Sub(value = "preset create <key> <scope> [displayName...]", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int presetCreateCommand(
            CommandSender sender,
            NamespacedKey key,
            TemplateScope scope,
            @Nullable String displayName
    ) {
        return CoreAdminExtendedHandlers.presetCreate(core,
                sender, CoreAdminExtendedHandlers.extractKey(key), scope, displayName);
    }

    @Sub(value = "preset set <key> <flag> <state>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int presetSetCommand(
            CommandSender sender,
            @Arg(suggest = "sky:presets") NamespacedKey key,
            @Arg(suggest = "sky:flags") String flag,
            TriState state
    ) {
        return CoreAdminExtendedHandlers.presetSet(core, sender, CoreAdminExtendedHandlers.extractKey(key), flag, state);
    }

    @Sub(value = "preset delete <key>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int presetDeleteCommand(CommandSender sender, @Arg(suggest = "sky:presets") NamespacedKey key) {
        return CoreAdminExtendedHandlers.presetDelete(core, sender, CoreAdminExtendedHandlers.extractKey(key));
    }

    @Sub(value = "player info <player>", usage = "player <info|border|lang> <player>", category = "admin", desc = "cmd.admin.player")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int playerInfoCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminExtendedHandlers.playerInfo(core, sender, player);
    }

    @Sub(value = "player border <player> <color>", hidden = true)
    @Perm(SkyPermissions.ADMIN_PLAYER)
    private int playerBorderCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            BorderColor color
    ) {
        return CoreAdminExtendedHandlers.playerBorder(core, sender, player, color);
    }

    @Sub(value = "player lang <player> <locale>", hidden = true)
    @Perm(SkyPermissions.ADMIN_PLAYER)
    private int playerLangCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String locale
    ) {
        return CoreAdminExtendedHandlers.playerLang(core, sender, player, locale);
    }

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
                                    String permRaw, TriState state) {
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
        runAsync(core, sender, localeOf(sender), core.islandPermissions().setRolePermission(isl.get(), role.get().id(), perm.get(), state),
                "admin.role-perm-updated", Placeholder.unparsed("role", roleName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int adminGuestSet(AetherSkyCore core, CommandSender sender, String playerName, String permRaw, TriState state) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || perm.isEmpty()) {
            if (isl.isPresent()) {
                core.messages().send(sender, localeOf(sender), "admin.error-unknown-permission", Placeholder.unparsed("perm", permRaw));
            }
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.islandPermissions().setGuestPermission(isl.get(), perm.get(), state),
                "admin.guest-perm-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("perm", perm.get().key().getKey()), Placeholder.unparsed("state", state.name()));
        return 1;
    }

    static int adminMemberSet(AetherSkyCore core, CommandSender sender, String playerName, String targetName,
                                      String permRaw, TriState state) {
        Optional<Island> isl = resolveIslandByPlayer(core, sender, playerName);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        Optional<IslandPermission> perm = core.permissions().getPermission(permRaw);
        if (isl.isEmpty() || targetId == null || perm.isEmpty()) return 1;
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
        Material mat = PaperMaterials.find(rawMat.trim());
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
