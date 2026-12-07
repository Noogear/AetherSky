package com.aether.sky.core.command;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.player.PlayerMetaKeys.IslandEntry;
import com.aether.command.CommandContext;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Confirm;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.text.TagArgs;
import com.aether.extension.OperationResult;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import com.aether.command.RegistrationHandle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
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
import com.aether.sky.api.island.SizeBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.visual.BorderColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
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

    private final AetherSkyProvider api;

    private CoreIslandPlayerCommands(AetherSkyProvider api) {
        this.api = api;
    }

    public static RegistrationHandle installBaselineSubcommands(IslandCommandRegistry registry, AetherSkyProvider api) {
        return registry.attachGameMode(null, "core", new CoreIslandPlayerCommands(api))
                .and(registry.attachGameMode(null, "core", new CoreIslandPermissionCommands(api)));
    }

    private record RootHandler(AetherSkyProvider api) {
        @Sub(value = "", hidden = true)
        private int root(CommandSender sender, GameModeAddon gameMode) {
            return handleRootExecution(api, gameMode, sender);
        }
    }

    @Sub(value = "island create", usage = "island create [gui|<blueprint>]", category = "island", desc = "cmd.create")
    @Perm(value = SkyPermissions.PLAYER_CREATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int createCommand(Player actor, GameModeAddon gm) {
        return createIsland(api, gm, actor, null);
    }

    @Sub(value = "island create gui", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_CREATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int createGuiCommand(Player actor, GameModeAddon gm) {
        return openCreateMenu(api, gm, actor);
    }

    @Sub(value = "island create <blueprint>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_CREATE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int createWithBlueprint(Player actor, GameModeAddon gm, String blueprint) {
        return createIsland(api, gm, actor, blueprint);
    }

    @Sub(value = "go [name]", category = "island", desc = "cmd.home")
    @Perm(value = SkyPermissions.PLAYER_HOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int homeCommand(Player actor, GameModeAddon gm, @Arg(def = "default") String name) {
        return goHome(api, gm, actor, name);
    }

    @Sub(value = "home set [name]", category = "island", desc = "cmd.sethome")
    @Perm(value = SkyPermissions.PLAYER_SETHOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int sethomeCommand(Player actor, GameModeAddon gm, @Arg(def = "default") String name) {
        return setHome(api, gm, actor, name);
    }

    @Sub(value = "home del <name>", category = "island", desc = "cmd.delhome")
    @Perm(value = SkyPermissions.PLAYER_SETHOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int delhomeCommand(Player actor, GameModeAddon gm, String name) {
        return delHome(api, gm, actor, name);
    }

    @Sub(value = "home rename <oldName> <newName>", usage = "home rename <old> <new>", category = "island", desc = "cmd.renamehome")
    @Perm(value = SkyPermissions.PLAYER_SETHOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int renamehomeCommand(Player actor, GameModeAddon gm, String oldName, String newName) {
        return renameHome(api, gm, actor, oldName, newName);
    }

    @Sub(value = "home list", usage = "home list [gui]", category = "island", desc = "cmd.homes")
    @Perm(value = SkyPermissions.PLAYER_HOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int homesCommand(Player actor, GameModeAddon gm) {
        return listHomes(api, gm, actor, false);
    }

    @Sub(value = "home list gui", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_HOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int homesGuiCommand(Player actor, GameModeAddon gm) {
        return listHomes(api, gm, actor, true);
    }

    @Sub(value = "home reset", category = "island", desc = "cmd.resethomes")
    @Perm(value = SkyPermissions.PLAYER_SETHOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int resethomesCommand(Player actor, GameModeAddon gm) {
        return resetHomes(api, gm, actor);
    }

    @Sub(value = "island spawn", category = "island", desc = "cmd.spawn")
    @Perm(value = SkyPermissions.PLAYER_SPAWN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int spawnCommand(Player actor) {
        return teleportSpawn(api, actor);
    }

    @Sub(value = "island reset", usage = "island reset [gui|<blueprint>]", category = "island", desc = "cmd.reset")
    @Perm(value = SkyPermissions.PLAYER_RESET, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    @Confirm(timeoutSeconds = 15, messageKey = "command.confirm-reset")
    private int resetCommand(Player actor, GameModeAddon gm) {
        return resetIsland(api, gm, actor, null);
    }

    @Sub(value = "island reset gui", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_RESET, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int resetGuiCommand(Player actor, GameModeAddon gm, CommandContext ctx) {
        return openResetMenu(api, gm, actor, ctx);
    }

    @Sub(value = "island reset <blueprint>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_RESET, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int resetWithBlueprint(Player actor, GameModeAddon gm, CommandContext ctx, String blueprint) {
        if (!gm.allowBlueprintChoiceOnReset() && !api.isBypassing(actor)) {
            send(api, actor, "error.reset-blueprint-choice-disabled");
            return 0;
        }
        ctx.confirm(15, "command.confirm-reset", () -> resetIsland(api, gm, actor, blueprint));
        return 1;
    }

    @Sub(value = "island delete", category = "island", desc = "cmd.delete")
    @Perm(value = SkyPermissions.PLAYER_DELETE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    @Confirm(timeoutSeconds = 15, messageKey = "command.confirm-delete")
    private int deleteCommand(Player actor, GameModeAddon gm) {
        return deleteIsland(api, gm, actor);
    }

    @Sub(value = "island name <name...>", usage = "island name <name>", category = "island", desc = "cmd.name")
    @Perm(value = SkyPermissions.PERK_RENAME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int nameCommand(Player actor, GameModeAddon gm, String name) {
        return setIslandName(api, gm, actor, name);
    }

    @Sub(value = "island desc <description...>", usage = "island desc <description>", category = "island", desc = "cmd.desc")
    @Perm(value = SkyPermissions.PERK_RENAME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int descCommand(Player actor, GameModeAddon gm, String description) {
        return setIslandDesc(api, gm, actor, description);
    }

    @Sub(value = "island size", usage = "island size [gui|info|<size>]", category = "island", desc = "cmd.size")
    @Perm(value = SkyPermissions.PERK_SIZE_CHUNKS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int sizeCommand(Player actor, GameModeAddon gm) {
        return openOrShowSize(api, gm, actor);
    }

    @Sub(value = "island size gui", hidden = true)
    @Perm(value = SkyPermissions.PERK_SIZE_CHUNKS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int sizeGuiCommand(Player actor, GameModeAddon gm) {
        return openSizeMenu(api, gm, actor);
    }

    @Sub(value = "island size info", hidden = true)
    @Perm(value = SkyPermissions.PERK_SIZE_CHUNKS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int sizeInfoCommand(Player actor, GameModeAddon gm) {
        return showSizeInfo(api, gm, actor);
    }

    @Sub(value = "island size <size>", hidden = true)
    @Perm(value = SkyPermissions.PERK_SIZE_CHUNKS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int sizeWithValue(Player actor, GameModeAddon gm, @Arg(min = 1) int size) {
        return setSize(api, gm, actor, size);
    }

    @Sub(value = "island border", usage = "island border [color]", category = "island", desc = "cmd.border")
    @Perm(value = SkyPermissions.PERK_BORDER, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int borderCommand(Player actor, GameModeAddon gm) {
        return openBorderMenu(api, gm, actor);
    }

    @Sub(value = "island border <color>", hidden = true)
    @Perm(value = SkyPermissions.PERK_BORDER, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PERKS, hideWithoutPerm = false)
    private int borderWithColor(Player actor, BorderColor color) {
        return setBorder(api, actor, color);
    }

    @Sub(value = "prefs lang <locale>", category = "general", desc = "cmd.lang")
    @Perm(value = SkyPermissions.PLAYER_LANG, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int langCommand(Player actor, String locale) {
        return setLocale(api, actor, locale);
    }

    @Sub(value = "prefs entry <mode>", category = "general", desc = "cmd.entry")
    @Perm(value = SkyPermissions.PLAYER_HOME, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int entryPreference(Player actor, IslandEntry mode) {
        api.players().meta(actor.getUniqueId()).set(PlayerMetaKeys.HOME_ENTRY, mode == IslandEntry.HOME);
        send(api, actor, "player-cmd.entry-updated", "mode", mode.name().toLowerCase(java.util.Locale.ROOT));
        return 1;
    }

    @Sub(value = "team list", usage = "team list [gui]", category = "team", desc = "cmd.members")
    @Perm(value = SkyPermissions.PLAYER_TEAM_VIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int membersCommand(Player actor, GameModeAddon gm) {
        return listMembers(api, gm, actor, true);
    }

    @Sub(value = "team list gui", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_TEAM_VIEW, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int membersGuiCommand(Player actor, GameModeAddon gm) {
        return listMembers(api, gm, actor, true);
    }

    @Sub(value = "team invite <player>", category = "team", desc = "cmd.invite")
    @Perm(value = SkyPermissions.PLAYER_TEAM_INVITE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int inviteCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return invitePlayer(api, gm, actor, player);
    }

    @Sub(value = "team accept", category = "team", desc = "cmd.accept")
    @Perm(value = SkyPermissions.PLAYER_TEAM_JOIN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int acceptCommand(Player actor, GameModeAddon gm) {
        return acceptInvite(api, gm, actor);
    }

    @Sub(value = "team decline", category = "team", desc = "cmd.decline")
    @Perm(value = SkyPermissions.PLAYER_TEAM_JOIN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int declineCommand(Player actor, GameModeAddon gm) {
        return declineInvite(api, gm, actor);
    }

    @Sub(value = "team cancel <player>", category = "team", desc = "cmd.uninvite")
    @Perm(value = SkyPermissions.PLAYER_TEAM_INVITE, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int uninviteCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return cancelInvite(api, gm, actor, player);
    }

    @Sub(value = "team leave", category = "team", desc = "cmd.leave")
    @Perm(value = SkyPermissions.PLAYER_TEAM_JOIN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int leaveCommand(Player actor, GameModeAddon gm) {
        return leaveIsland(api, gm, actor);
    }

    @Sub(value = "team kick <player>", category = "team", desc = "cmd.kick")
    @Perm(value = SkyPermissions.PLAYER_TEAM_KICK, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int kickCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return kickMember(api, gm, actor, player);
    }

    @Sub(value = "team transfer <player>", category = "team", desc = "cmd.transfer")
    @Perm(value = SkyPermissions.PLAYER_TEAM_TRANSFER, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int transferCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return transferOwner(api, gm, actor, player);
    }

    @Sub(value = "access ban <player>", category = "safety", desc = "cmd.ban")
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int banCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return banPlayer(api, gm, actor, player);
    }

    @Sub(value = "access unban <player>", category = "safety", desc = "cmd.unban")
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int unbanCommand(Player actor, GameModeAddon gm, String player) {
        return unbanPlayer(api, gm, actor, player);
    }

    @Sub(value = "access bans", usage = "access bans [gui]", category = "safety", desc = "cmd.banlist")
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int banlistCommand(Player actor, GameModeAddon gm) {
        return listBans(api, gm, actor, false);
    }

    @Sub(value = "access bans gui", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int banlistGuiCommand(Player actor, GameModeAddon gm) {
        return listBans(api, gm, actor, true);
    }

    @Sub(value = "access expel all", usage = "access expel [all|<player>]", category = "safety", desc = "cmd.expel")
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int expelAllCommand(Player actor, GameModeAddon gm) {
        return expelAll(api, gm, actor);
    }

    @Sub(value = "access expel <player>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_BAN, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int expelCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return expelPlayer(api, gm, actor, player);
    }

    @Sub(value = "visit <player>", category = "social", desc = "cmd.visit")
    @Perm(value = SkyPermissions.PLAYER_VISIT, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int visitCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return visitIsland(api, gm, actor, player);
    }

    @Sub(value = "home setvisit", category = "social", desc = "cmd.setvisit")
    @Perm(value = SkyPermissions.PLAYER_VISITORS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int setvisitCommand(Player actor, GameModeAddon gm) {
        return setHome(api, gm, actor, "visit");
    }

    @Sub(value = "access visitors", category = "safety", desc = "cmd.visitors")
    @Perm(value = SkyPermissions.PLAYER_VISITORS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int visitorsCommand(Player actor, GameModeAddon gm) {
        return showVisitors(api, gm, actor);
    }

    @Sub(value = "coop list", usage = "coop <list|add|remove>", category = "team", desc = "cmd.coop")
    @Perm(value = SkyPermissions.PLAYER_COOP, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int coopListCommand(Player actor, GameModeAddon gm) {
        return listCoops(api, gm, actor, false);
    }

    @Sub(value = "coop add <player>", hidden = true)
    @Perm(value = SkyPermissions.PLAYER_COOP, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int coopAddCommand(Player actor, GameModeAddon gm, @Arg(suggest = "online_players") String player) {
        return addCoop(api, gm, actor, player);
    }

    @Sub(value = "coop remove <player>", category = "team", desc = "cmd.uncoop")
    @Perm(value = SkyPermissions.PLAYER_COOP, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int uncoopCommand(Player actor, GameModeAddon gm, String player) {
        return removeCoop(api, gm, actor, player);
    }

    @Sub(value = "access lock", category = "safety", desc = "cmd.lock")
    @Perm(value = SkyPermissions.PLAYER_VISITORS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int lockCommand(Player actor, GameModeAddon gm) {
        return setLocked(api, gm, actor, true);
    }

    @Sub(value = "access open", category = "safety", desc = "cmd.open")
    @Perm(value = SkyPermissions.PLAYER_VISITORS, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int openCommand(Player actor, GameModeAddon gm) {
        return setLocked(api, gm, actor, false);
    }

    @Sub(value = "island info", category = "general", desc = "cmd.info")
    @Perm(value = SkyPermissions.PLAYER_INFO, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
    private int infoCommand(Player actor, GameModeAddon gm) {
        return showInfo(api, gm, actor);
    }

    public static @Nullable RegistrationHandle registerGameModeRoot(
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
        String desc = gameMode.commandDescription();
        if (desc == null || desc.isBlank()) {
            desc = "AetherSky " + gameMode.gameModeId() + " island command";
        }
        return registry.defineGameModeRoot(
                gameMode,
                new RootHandler(api),
                desc,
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

    private static int handleRootExecution(AetherSkyProvider api, GameModeAddon gm, CommandSender sender) {
        if (!(sender instanceof Player p)) {
            return renderHelp(api, gm, sender, 1, null);
        }
        Optional<Island> own = api.contextResolver().resolveForPlayer(p, gm.gameModeId());
        boolean uiAvailable = api.ui() != null && api.ui().isAvailable();
        if (own.isPresent()) {
            var meta = api.players().meta(p.getUniqueId());
            if (Boolean.TRUE.equals(meta.getOrDefault(PlayerMetaKeys.HOME_ENTRY, false)) && p.hasPermission(SkyPermissions.PLAYER_HOME)) {
                api.teleports().teleportToIsland(p, own.get(), "default");
                return 1;
            }
            if (uiAvailable && p.hasPermission(SkyPermissions.PLAYER_PANEL)) {
                api.ui().openMainPanel(p, own.get(), gm);
                return 1;
            }
            if (p.hasPermission(SkyPermissions.PLAYER_HOME)) {
                api.teleports().teleportToIsland(p, own.get(), "default");
                return 1;
            }
            String required = uiAvailable ? SkyPermissions.PLAYER_PANEL : SkyPermissions.PLAYER_HOME;
            send(api, p, "error.server-no-permission", "permission", required);
            return 0;
        }
        if (!p.hasPermission(SkyPermissions.PLAYER_CREATE)) {
            send(api, p, "error.server-no-permission", "permission", SkyPermissions.PLAYER_CREATE);
            return 0;
        }
        if (uiAvailable) {
            api.ui().openCreateMenu(p, gm);
            return 1;
        }
        return createIsland(api, gm, p, null);
    }

    private static int openCreateMenu(AetherSkyProvider api, GameModeAddon gm, Player p) {
        if (api.spatial().getIslandByMember(p.getUniqueId(), gm.gameModeId()).isPresent()) {
            send(api, p, "island.already-has-island");
            return 0;
        }
        if (api.ui().isAvailable()) {
            api.ui().openCreateMenu(p, gm);
            return 1;
        }
        return createIsland(api, gm, p, null);
    }

    private static int openResetMenu(AetherSkyProvider api, GameModeAddon gm, Player p, CommandContext ctx) {
        Optional<Island> isl = resolveMemberIsland(api, gm, p);
        if (isl.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openResetMenu(p, isl.get(), gm);
            return 1;
        }
        ctx.confirm(15, "command.confirm-reset", () -> resetIsland(api, gm, p, null));
        return 1;
    }

    private static int createIsland(AetherSkyProvider api, GameModeAddon gm, Player p, @Nullable String blueprint) {
        IslandCreateRequest req = IslandCreateRequest.of(p.getUniqueId(), gm, blueprint);
        api.lifecycle().createIsland(req)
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
                    send(api, p, "player-cmd.created");
                    if (created != null && gm.teleportOnCreate()) {
                        api.teleports().teleportToIsland(p, created, "default");
                    }
                });
        return 1;
    }

    private static int goHome(AetherSkyProvider api, GameModeAddon gm, Player p, String homeName) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        api.teleports().teleportToIsland(p, own.get(), homeName);
        return 1;
    }

    private static int setHome(AetherSkyProvider api, GameModeAddon gm, Player p, String homeName) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        Island island = own.get();
        if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            send(api, p, "player-cmd.home-outside");
            return 0;
        }
        api.geometry().setHome(island, homeName, IslandPoint.of(p.getLocation()), p.getUniqueId(), api.isBypassing(p))
                .whenComplete((v, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.home-set-failed", err);
                    } else {
                        send(api, p, "player-cmd.home-updated", "home", homeName);
                    }
                });
        return 1;
    }

    private static int delHome(AetherSkyProvider api, GameModeAddon gm, Player p, String homeName) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().deleteHome(own.get(), homeName).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.home-deleted" : "player-cmd.home-delete-failed"), "home", homeName));
        return 1;
    }

    private static int renameHome(AetherSkyProvider api, GameModeAddon gm, Player p, String oldName, String newName) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().renameHome(own.get(), oldName, newName).thenAccept(ok ->
                send(api, p, (ok ? "player-cmd.home-renamed" : "player-cmd.home-rename-failed"), "old", oldName, "new", newName));
        return 1;
    }

    private static int listHomes(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    private static int resetHomes(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.geometry().resetHomesToDefault(own.get())
                .thenRun(() -> send(api, p, "player-cmd.homes-reset"));
        return 1;
    }

    private static int teleportSpawn(AetherSkyProvider api, Player p) {
        api.teleports().teleportToSpawn(p).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                send(api, p, "player-cmd.spawn-teleported");
            }
        });
        return 1;
    }

    private static int resetIsland(AetherSkyProvider api, GameModeAddon gm, Player p, @Nullable String blueprint) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (!own.get().owner().equals(p.getUniqueId()) && !api.isBypassing(p)) {
            send(api, p, "player-cmd.reset-owner-only");
            return 0;
        }
        IslandResetRequest req = IslandResetRequest.of(own.get(), p, blueprint);
        api.lifecycle().resetIsland(req)
                .whenComplete((res, err) -> {
                    if (err != null) {
                        sendOperationFailure(api, p, "player-cmd.reset-failed", err);
                    } else if (res.isFailure()) {
                        sendOperationFailure(api, p, res);
                    } else {
                        send(api, p, "player-cmd.reset-done");
                        if (gm.teleportOnReset()) {
                            api.teleports().teleportToIsland(p, own.get(), "default");
                        }
                    }
                });
        return 1;
    }

    private static int deleteIsland(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    private static int setIslandName(AetherSkyProvider api, GameModeAddon gm, Player p, String name) {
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

    private static int setIslandDesc(AetherSkyProvider api, GameModeAddon gm, Player p, String desc) {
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

    private static int openOrShowSize(AetherSkyProvider api, GameModeAddon gm, Player p) {
        return api.ui().isAvailable() ? openSizeMenu(api, gm, p) : showSizeInfo(api, gm, p);
    }

    private static int openSizeMenu(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openSizeMenu(p, own.get());
            return 1;
        }
        return showSizeInfo(api, gm, p);
    }

    private static int showSizeInfo(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        SizeBounds b = api.geometry().sizeBounds(own.get());
        int cur = own.get().geometry().sizeChunks();
        send(api, p, "player-cmd.size-info", "size", cur, "blocks", cur << 4, "min", b.minChunks(), "max", b.maxChunks());
        return 1;
    }

    private static int setSize(AetherSkyProvider api, GameModeAddon gm, Player p, int size) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_BORDER);
        if (own.isEmpty()) return 0;
        SizeBounds b = api.geometry().sizeBounds(own.get());
        if (!b.contains(size)) {
            send(api, p, "player-cmd.size-invalid", "min", b.minChunks(), "max", b.maxChunks());
            return 0;
        }
        api.geometry().setSizeChunks(own.get(), size, p.getUniqueId())
                .thenRun(() -> {
                    var geometry = own.get().geometry();
                    send(api, p, "player-cmd.size-updated", "size", geometry.sizeChunks(), "blocks", geometry.sizeBlocks());
                });
        return 1;
    }

    private static int openBorderMenu(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openBorderMenu(p, own.get());
        } else {
            send(api, p, "player-cmd.border-usage", "root", gm.primaryCommand());
        }
        return 1;
    }

    private static int setBorder(AetherSkyProvider api, Player p, BorderColor color) {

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

    private static int setLocale(AetherSkyProvider api, Player p, String rawLocale) {
        String target = "reset".equalsIgnoreCase(rawLocale) || "auto".equalsIgnoreCase(rawLocale) ? null : rawLocale;
        if (target != null && Locale.forLanguageTag(target.replace('_', '-')).getLanguage().isEmpty()) {
            send(api, p, "player-cmd.locale-invalid", "locale", target);
            return 0;
        }
        api.players().updateLocale(p.getUniqueId(), target)
                .thenRun(() -> send(api, p, (target == null ? "player-cmd.locale-auto" : "player-cmd.locale-updated"), "locale", target));
        return 1;
    }

    private static int listMembers(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    private static int invitePlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.INVITE_MEMBER);
        if (own.isEmpty()) return 0;
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", targetName));
            return 0;
        }
        OperationResult<IslandInvite> res = api.invites().sendInvite(
                own.get(), p.getUniqueId(), target.getUniqueId(),
                Duration.ofSeconds(Math.max(1, gm.inviteExpireSeconds())));
        if (res.isFailure()) {
            sendOperationFailure(api, p, res);
            return 0;
        }
        send(api, p, "player-cmd.invite-sent", "player", target.getName());
        send(api, target, "player-cmd.invite-received", "player", p.getName(), "root", gm.primaryCommand());
        return 1;
    }

    private static int acceptInvite(AetherSkyProvider api, GameModeAddon gm, Player p) {
        api.invites().acceptInvite(p.getUniqueId(), gm.gameModeId()).whenComplete((res, err) -> {
            if (err != null) {
                sendOperationFailure(api, p, "player-cmd.invite-accept-failed", err);
            } else if (res.isFailure()) {
                sendOperationFailure(api, p, res);
            } else if (res.value() != null) {
                send(api, p, "player-cmd.invite-accepted");
                if (gm.teleportOnAccept()) {
                    api.teleports().teleportToIsland(p, res.value(), "default");
                }
            }
        });
        return 1;
    }

    private static int declineInvite(AetherSkyProvider api, GameModeAddon gm, Player p) {
        boolean ok = api.invites().declineInvite(p.getUniqueId(), gm.gameModeId());
        send(api, p, (ok ? "player-cmd.invite-declined" : "player-cmd.invite-none"));
        return ok ? 1 : 0;
    }

    private static int cancelInvite(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int leaveIsland(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    private static int kickMember(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int transferOwner(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int banPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int unbanPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int listBans(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    private static int expelAll(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        api.membership().evacuateVisitors(own.get())
                .thenAccept(count -> send(api, p, "player-cmd.expelled-all", "count", count));
        return 1;
    }

    private static int expelPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int visitIsland(AetherSkyProvider api, GameModeAddon gm, Player p, String ownerName) {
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

    private static int showVisitors(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    private static int addCoop(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int removeCoop(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    private static int listCoops(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    private static int setLocked(AetherSkyProvider api, GameModeAddon gm, Player p, boolean locked) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.islandPermissions().setSetting(own.get(), BuiltInSettings.VISITOR_ALLOW, !locked)
                .thenRun(() -> send(api, p, (locked ? "player-cmd.locked" : "player-cmd.opened")));
        return 1;
    }

    private static int showInfo(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = api.spatial().getIslandAt(p.getLocation())
                .or(() -> api.contextResolver().resolveForPlayer(p, gm.gameModeId()));
        if (own.isEmpty()) {
            api.messages().send(p, "island.no-island");
            return 0;
        }
        Island isl = own.get();
        send(api, p, "player-cmd.island-info", "id", isl.id().toString().substring(0, 8), "mode", isl.gameModeId(), "owner", api.players().resolveName(isl.owner()), "members", isl.membership().members().size(), "coops", isl.membership().coops().size(), "size", isl.geometry().sizeChunks(), "max", isl.geometry().maxSizeChunks(), "blocks", isl.geometry().sizeBlocks());
        return 1;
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
