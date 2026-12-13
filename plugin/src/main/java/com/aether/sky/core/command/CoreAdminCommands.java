package com.aether.sky.core.command;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.island.Island;
import java.time.Instant;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.core.AetherSkyCore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Core {@code /aethersky} administrative commands.
 */
public final class CoreAdminCommands {

    private final AetherSkyCore core;

    private CoreAdminCommands(AetherSkyCore core) {
        this.core = core;
    }

    public static void register(AetherSkyCore core) {
        var config = core.config().effectiveCommands();
        var registry = core.commandRegistryImpl();
        registry.defineAdminRoot(config.effectiveAdminCommand(), config.effectiveAdminDescription(),
                config.effectiveAdminAliases());
        registry.attachAdmin("core", new CoreAdminCommands(core));
        registry.attachAdmin("core", new CoreAdminExtendedCommands(core));
    }

    @Sub(value = "reload", category = "admin", desc = "cmd.admin.reload")
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int reloadCommand(CommandSender sender) {
        return reloadAll(core, sender);
    }

    @Sub(value = "save", category = "admin", desc = "cmd.admin.save")
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int saveCommand(CommandSender sender) {
        return CoreAdminHandlers.dbFlush(core, sender);
    }

    @Sub(value = "doctor", category = "admin", desc = "cmd.admin.doctor")
    @Perm(SkyPermissions.ADMIN_SYSTEM_DIAGNOSTICS)
    private int doctorCommand(CommandSender sender) {
        return runDoctor(core, sender);
    }

    @Sub(value = "dump", category = "admin", desc = "cmd.admin.dump")
    @Perm(SkyPermissions.ADMIN_SYSTEM_DIAGNOSTICS)
    private int dumpCommand(CommandSender sender) {
        return dumpDiagnostics(core, sender);
    }

    @Sub(value = "housekeeping run", category = "admin", desc = "cmd.admin.housekeeping")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int housekeepingRunCommand(CommandSender sender) {
        return runHousekeeping(core, sender);
    }

    @Sub(value = "slots status", usage = "slots <status|drain|stop>", category = "admin", desc = "cmd.admin.slots")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int slotStatusCommand(CommandSender sender) {
        return withActiveGameMode(sender, mode -> core.slotDrain().status(mode).whenComplete((status, error) -> {
            if (error != null) {
                sendSlotFailure(sender, error);
                return;
            }
            core.messages().send(sender, localeOf(sender), "admin.slots-status",
                    Placeholder.unparsed("backend", status.backend()),
                    Placeholder.unparsed("capabilities", status.capabilities().toString()),
                    Placeholder.unparsed("next", Long.toString(status.nextIndex())),
                    Placeholder.unparsed("recycled", Integer.toString(status.recycled())),
                    Placeholder.unparsed("pending", Integer.toString(status.pending())),
                    Placeholder.unparsed("chunks", Long.toString(status.dirtyChunks())),
                    Placeholder.unparsed("blocked", Integer.toString(status.blocked())));
        }));
    }

    @Sub(value = "slots drain [maxSlots]", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int slotDrainCommand(CommandSender sender, @Arg(min = 1, max = 500) @Nullable Integer maxSlots) {
        return withActiveGameMode(sender, mode -> core.slotDrain().drain(mode, maxSlots == null ? 10 : maxSlots)
                .whenComplete((count, error) -> {
                    if (error != null) {
                        sendSlotFailure(sender, error);
                    } else {
                        core.messages().send(sender, localeOf(sender), "admin.slots-drained",
                                Placeholder.unparsed("count", Integer.toString(count)));
                    }
                }));
    }

    @Sub(value = "slots stop", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int slotStopCommand(CommandSender sender) {
        core.messages().send(sender, localeOf(sender),
                core.slotDrain().stop() ? "admin.slots-stopping" : "admin.slots-idle");
        return 1;
    }

    private int withActiveGameMode(CommandSender sender, java.util.function.Consumer<GameModeAddon> task) {
        GameModeAddon mode = resolveGameMode(core, sender);
        if (mode != null) {
            task.accept(mode);
        }
        return 1;
    }

    private void sendSlotFailure(CommandSender sender, Throwable error) {
        core.messages().send(sender, localeOf(sender), "admin.slots-failed",
                Placeholder.unparsed("error", String.valueOf(error.getMessage())));
    }

    @Sub(value = "pregen status", usage = "pregen <start|status|stop>", category = "admin", desc = "cmd.admin.pregen")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int pregenStatusCommand(CommandSender sender) {
        return pregenStatus(core, sender);
    }

    @Sub(value = "pregen stop", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int pregenStopCommand(CommandSender sender) {
        return pregenStop(core, sender);
    }

    @Sub(value = "pregen start <slots>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int pregenStartCommand(
            CommandSender sender,
            @Arg(min = 1, max = 500) int slots
    ) {
        return pregenStart(core, sender, slots, 2);
    }

    @Sub(value = "snapshot create <player> [label]", usage = "snapshot <create|list|restore|delete> <player> ...", category = "admin", desc = "cmd.admin.snapshot")
    @Perm(SkyPermissions.ADMIN_SNAPSHOT)
    private int snapshotCreateCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Nullable String label
    ) {
        return snapshotCreate(core, sender, player, label);
    }

    @Sub(value = "snapshot list <player>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SNAPSHOT)
    private int snapshotListCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return snapshotList(core, sender, player);
    }

    @Sub(value = "snapshot restore <player> <name>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SNAPSHOT)
    private int snapshotRestoreCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String name
    ) {
        return snapshotRestore(core, sender, player, name);
    }

    @Sub(value = "snapshot delete <player> <name>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SNAPSHOT)
    private int snapshotDeleteCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String name
    ) {
        return snapshotDelete(core, sender, player, name);
    }

    @Sub(value = "audit <player> [limit]", category = "admin", desc = "cmd.admin.audit")
    @Perm(SkyPermissions.ADMIN_AUDIT)
    private int auditCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(def = "10", min = 1, max = 50) int limit
    ) {
        return showAudit(core, sender, player, limit);
    }

    @Sub(value = "addons", category = "admin", desc = "cmd.admin.addons")
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int addonsCommand(CommandSender sender) {
        return listAddons(core, sender);
    }

    @Sub(value = "addon list", usage = "addon <list|info|reload|unload>", category = "admin", desc = "cmd.admin.addon")
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int addonListCommand(CommandSender sender) {
        return listAddons(core, sender);
    }

    @Sub(value = "addon info <id>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int addonInfoCommand(CommandSender sender, @Arg(suggest = "sky:addons") String id) {
        return CoreAdminHandlers.addonInfo(core, sender, id);
    }

    @Sub(value = "addon reload <id>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int addonReloadCommand(CommandSender sender, @Arg(suggest = "sky:addons") String id) {
        return CoreAdminHandlers.addonReload(core, sender, id);
    }

    @Sub(value = "addon unload <id>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_RELOAD)
    private int addonUnloadCommand(CommandSender sender, @Arg(suggest = "sky:addons") String id) {
        return CoreAdminHandlers.addonUnload(core, sender, id);
    }

    @Sub(value = "info", usage = "info [player]", category = "admin", desc = "cmd.admin.info")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int infoCommand(CommandSender sender) {
        return showSystemInfo(core, sender);
    }

    @Sub(value = "info <player>", hidden = true)
    @Perm(SkyPermissions.ADMIN_INFO)
    private int infoWithPlayer(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return inspectPlayerIsland(core, sender, player);
    }

    @Sub(value = "inspect", category = "admin", desc = "cmd.admin.inspect")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int inspectCommand(CommandSender sender) {
        return inspectHere(core, sender);
    }

    @Sub(value = "bypass", category = "admin", desc = "cmd.admin.bypass")
    @Perm(SkyPermissions.ADMIN_BYPASS_TOGGLE)
    private int bypassCommand(CommandSender sender) {
        return toggleBypass(core, sender);
    }

    @Sub(value = "why", category = "admin", desc = "cmd.admin.why")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int whyCommand(CommandSender sender) {
        return toggleWhy(core, sender);
    }

    @Sub(value = "setspawn", category = "admin", desc = "cmd.admin.setspawn")
    @Perm(SkyPermissions.ADMIN_SPAWN)
    private int setspawnCommand(CommandSender sender) {
        return setServerSpawn(core, sender);
    }

    @Sub(value = "clearspawn", category = "admin", desc = "cmd.admin.clearspawn")
    @Perm(SkyPermissions.ADMIN_SPAWN)
    private int clearspawnCommand(CommandSender sender) {
        return CoreAdminHandlers.clearServerSpawn(core, sender);
    }

    @Sub(value = "safeloc", category = "admin", desc = "cmd.admin.safeloc")
    @Perm(SkyPermissions.ADMIN_INFO)
    private int safelocCommand(CommandSender sender) {
        return CoreAdminHandlers.checkSafeLocation(core, sender);
    }

    @Sub(value = "spawn", usage = "spawn [player]", category = "admin", desc = "cmd.admin.spawn")
    @Perm(SkyPermissions.ADMIN_TP)
    private int spawnCommand(CommandSender sender) {
        return spawnSelf(core, sender);
    }

    @Sub(value = "spawn <player>", hidden = true)
    @Perm(SkyPermissions.ADMIN_TP)
    private int spawnWithPlayer(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return spawnOther(core, sender, player);
    }

    @Sub(value = "tp <player> [dimension]", category = "admin", desc = "cmd.admin.tp")
    @Perm(SkyPermissions.ADMIN_TP)
    private int tpCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "sky:dimensions", def = "overworld") String dimension
    ) {
        return adminTp(core, sender, player, dimension);
    }

    @Sub(value = "create <player> [schematic]", category = "admin", desc = "cmd.admin.create")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int createCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Nullable String schematic
    ) {
        return adminCreate(core, sender, player, schematic);
    }

    @Sub(value = "delete <player>", usage = "delete <player> [hard]", category = "admin", desc = "cmd.admin.delete")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int deleteCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminDelete(core, sender, player, false);
    }

    @Sub(value = "delete <player> hard", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int deleteHardCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return adminDelete(core, sender, player, true);
    }

    @Sub(value = "reset <player> [schematic]", category = "admin", desc = "cmd.admin.reset")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int resetCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Nullable String schematic
    ) {
        return adminReset(core, sender, player, schematic);
    }

    @Sub(value = "evacuate <player>", category = "admin", desc = "cmd.admin.evacuate")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int evacuateCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminHandlers.adminEvacuate(core, sender, player);
    }

    @Sub(value = "resethomes <player>", category = "admin", desc = "cmd.admin.resethomes")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int resethomesCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminHandlers.adminResetHomes(core, sender, player);
    }

    @Sub(value = "setname <player> <name...>", usage = "setname <player> <name>", category = "admin", desc = "cmd.admin.setname")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int setnameCommand(CommandSender sender, @Arg(suggest = "online_players") String player, String name) {
        return CoreAdminHandlers.adminSetName(core, sender, player, name);
    }

    @Sub(value = "setdesc <player> <description...>", usage = "setdesc <player> <description>", category = "admin", desc = "cmd.admin.setdesc")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int setdescCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            String description
    ) {
        return CoreAdminHandlers.adminSetDesc(core, sender, player, description);
    }

    @Sub(value = "setowner <player> <newOwner>", category = "admin", desc = "cmd.admin.setowner")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int setownerCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String newOwner
    ) {
        return adminSetOwner(core, sender, player, newOwner);
    }

    @Sub(value = "addmember <player> <target>", category = "admin", desc = "cmd.admin.addmember")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int addmemberCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminAddMember(core, sender, player, target);
    }

    @Sub(value = "kick <player> <target>", category = "admin", desc = "cmd.admin.kick")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int kickCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "online_players") String target
    ) {
        return adminKickMember(core, sender, player, target);
    }

    @Sub(value = "setsize <player> <size>", category = "admin", desc = "cmd.admin.setsize")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int setsizeCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(min = 1) int size
    ) {
        return adminSetSize(core, sender, player, size);
    }

    @Sub(value = "setmaxsize <player> <maxSizeChunks>", category = "admin", desc = "cmd.admin.setmaxsize")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int setmaxsizeCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(min = 1) int maxSizeChunks
    ) {
        return adminSetMaxSize(core, sender, player, maxSizeChunks);
    }

    @Sub(value = "setting <player> <setting> <value>", category = "admin", desc = "cmd.admin.setting")
    @Perm(SkyPermissions.ADMIN_ISLAND_EDIT)
    private int settingCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "sky:settings") String setting,
            boolean value
    ) {
        return CoreAdminHandlers.adminSetSetting(core, sender, player, setting, value);
    }

    @Sub(value = "lock <player>", category = "admin", desc = "cmd.admin.lock")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int lockCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminHandlers.adminSetLock(core, sender, player, true);
    }

    @Sub(value = "open <player>", category = "admin", desc = "cmd.admin.open")
    @Perm(SkyPermissions.ADMIN_MODERATE)
    private int openCommand(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminHandlers.adminSetLock(core, sender, player, false);
    }

    @Sub(value = "undelete", usage = "undelete [islandId]", category = "admin", desc = "cmd.admin.undelete")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int undeleteCommand(CommandSender sender) {
        return CoreAdminHandlers.listSoftDeleted(core, sender);
    }

    @Sub(value = "undelete <islandId>", hidden = true)
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int undeleteWithIslandId(CommandSender sender, String islandId) {
        return CoreAdminHandlers.adminUndelete(core, sender, islandId);
    }

    @Sub(value = "purge protect", usage = "purge <days|protect>", category = "admin", desc = "cmd.admin.purge")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int purgeProtectCommand(CommandSender sender) {
        return CoreAdminHandlers.togglePurgeProtectHere(core, sender);
    }

    @Sub(value = "purge protect <player>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int purgeProtectWithPlayer(CommandSender sender, @Arg(suggest = "online_players") String player) {
        return CoreAdminHandlers.togglePurgeProtectPlayer(core, sender, player);
    }

    @Sub(value = "purge <days>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int purgeCommand(CommandSender sender, @Arg(min = 1, max = 3650) int days) {
        return CoreAdminHandlers.adminPurge(core, sender, days);
    }

    @Sub(value = "cluster status", usage = "cluster <status|poll|prune>", category = "admin", desc = "cmd.admin.cluster")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int clusterStatusCommand(CommandSender sender) {
        return CoreAdminHandlers.clusterStatus(core, sender);
    }

    @Sub(value = "cluster poll", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int clusterPollCommand(CommandSender sender) {
        return CoreAdminHandlers.clusterPoll(core, sender);
    }

    @Sub(value = "cluster prune", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int clusterPruneCommand(CommandSender sender) {
        return CoreAdminHandlers.clusterPrune(core, sender);
    }

    @Sub(value = "db status", usage = "db <status|flush|export|import>", category = "admin", desc = "cmd.admin.db")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int dbStatusCommand(CommandSender sender) {
        return CoreAdminHandlers.dbStatus(core, sender);
    }

    @Sub(value = "db flush", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int dbFlushCommand(CommandSender sender) {
        return CoreAdminHandlers.dbFlush(core, sender);
    }

    @Sub(value = "db export [file]", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int dbExportCommand(CommandSender sender, @Nullable String file) {
        return CoreAdminHandlers.dbExport(core, sender, file);
    }

    @Sub(value = "db import <file>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int dbImportCommand(CommandSender sender, String file) {
        return CoreAdminHandlers.dbImport(core, sender, file);
    }

    static int runDoctor(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.runDoctor(core, sender); }
    static int reloadAll(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.reloadAll(core, sender); }
    static int listAddons(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.listAddons(core, sender); }
    static int snapshotCreate(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String label) { return CoreAdminActions.snapshotCreate(core, sender, playerName, label); }
    static int snapshotList(AetherSkyCore core, CommandSender sender, String playerName) { return CoreAdminActions.snapshotList(core, sender, playerName); }
    static int snapshotRestore(AetherSkyCore core, CommandSender sender, String playerName, String name) { return CoreAdminActions.snapshotRestore(core, sender, playerName, name); }
    static int snapshotDelete(AetherSkyCore core, CommandSender sender, String playerName, String name) { return CoreAdminActions.snapshotDelete(core, sender, playerName, name); }
    static int runHousekeeping(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.runHousekeeping(core, sender); }
    static int pregenStart(AetherSkyCore core, CommandSender sender, int slots, int chunkSize) { return CoreAdminActions.pregenStart(core, sender, slots, chunkSize); }
    static int pregenStatus(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.pregenStatus(core, sender); }
    static int pregenStop(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.pregenStop(core, sender); }
    static int dumpDiagnostics(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.dumpDiagnostics(core, sender); }
    static int showAudit(AetherSkyCore core, CommandSender sender, String playerName, int limit) { return CoreAdminActions.showAudit(core, sender, playerName, limit); }
    static int showSystemInfo(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.showSystemInfo(core, sender); }
    static int toggleBypass(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.toggleBypass(core, sender); }
    static int toggleWhy(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.toggleWhy(core, sender); }
    static int setServerSpawn(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.setServerSpawn(core, sender); }
    static int spawnSelf(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.spawnSelf(core, sender); }
    static int spawnOther(AetherSkyCore core, CommandSender sender, String name) { return CoreAdminActions.spawnOther(core, sender, name); }
    static int inspectHere(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.inspectHere(core, sender); }
    static int inspectPlayerIsland(AetherSkyCore core, CommandSender sender, String playerName) { return CoreAdminActions.inspectPlayerIsland(core, sender, playerName); }
    static void sendIslandDetail(AetherSkyCore core, CommandSender sender, Island isl) { CoreAdminActions.sendIslandDetail(core, sender, isl); }
    static int adminTp(AetherSkyCore core, CommandSender sender, String playerName, String dimRaw) { return CoreAdminActions.adminTp(core, sender, playerName, dimRaw); }
    static int adminCreate(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String schematic) { return CoreAdminActions.adminCreate(core, sender, playerName, schematic); }
    static int adminDelete(AetherSkyCore core, CommandSender sender, String playerName, boolean hard) { return CoreAdminActions.adminDelete(core, sender, playerName, hard); }
    static int adminReset(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String schematic) { return CoreAdminActions.adminReset(core, sender, playerName, schematic); }
    static int adminSetOwner(AetherSkyCore core, CommandSender sender, String islandPlayer, String newOwnerName) { return CoreAdminActions.adminSetOwner(core, sender, islandPlayer, newOwnerName); }
    static int adminAddMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) { return CoreAdminActions.adminAddMember(core, sender, islandPlayer, targetName); }
    static int adminKickMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) { return CoreAdminActions.adminKickMember(core, sender, islandPlayer, targetName); }
    static int adminSetSize(AetherSkyCore core, CommandSender sender, String playerName, int size) { return CoreAdminActions.adminSetSize(core, sender, playerName, size); }
    static int adminSetMaxSize(AetherSkyCore core, CommandSender sender, String playerName, int maxSizeChunks) { return CoreAdminActions.adminSetMaxSize(core, sender, playerName, maxSizeChunks); }
    static void runAsync(AetherSkyCore core, CommandSender sender, @Nullable Locale locale, CompletableFuture<?> future, String successKey, TagResolver... tags) { CoreAdminActions.runAsync(core, sender, locale, future, successKey, tags); }
    static @Nullable GameModeAddon resolveGameMode(AetherSkyCore core, CommandSender sender) { return CoreAdminActions.resolveGameMode(core, sender); }
    static Optional<Island> resolveIslandByPlayer(AetherSkyCore core, CommandSender sender, String playerName) { return CoreAdminActions.resolveIslandByPlayer(core, sender, playerName); }
    static @Nullable UUID resolvePlayerUuid(AetherSkyCore core, CommandSender sender, String name) { return CoreAdminActions.resolvePlayerUuid(core, sender, name); }
    static @Nullable Locale localeOf(CommandSender sender) { return CoreAdminActions.localeOf(sender); }
    static @Nullable Player requirePlayer(AetherSkyCore core, CommandSender sender) { return CoreAdminHandlers.requirePlayer(core, sender); }
}
