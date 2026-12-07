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

    @Sub(value = "slots status <gameMode>", usage = "slots <status|drain|stop> ...", category = "admin", desc = "cmd.admin.slots")
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int slotStatusCommand(CommandSender sender, @Arg(suggest = "sky:gamemodes") String gameMode) {
        return withSlotGameMode(sender, gameMode, mode -> core.slotDrain().status(mode).whenComplete((status, error) -> {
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

    @Sub(value = "slots drain <gameMode> [maxSlots]", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int slotDrainCommand(CommandSender sender, @Arg(suggest = "sky:gamemodes") String gameMode,
                                 @Arg(min = 1, max = 500) @Nullable Integer maxSlots) {
        return withSlotGameMode(sender, gameMode, mode -> core.slotDrain().drain(mode, maxSlots == null ? 10 : maxSlots)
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

    private int withSlotGameMode(CommandSender sender, String id, java.util.function.Consumer<GameModeAddon> task) {
        var mode = core.addons().getGameMode(id);
        if (mode.isPresent()) {
            task.accept(mode.get());
        } else {
            core.messages().send(sender, localeOf(sender), "admin.gamemode-unknown", Placeholder.unparsed("gamemode", id));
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

    @Sub(value = "pregen start <gamemode> <slots>", hidden = true)
    @Perm(SkyPermissions.ADMIN_SYSTEM_MAINTENANCE)
    private int pregenStartCommand(
            CommandSender sender,
            @Arg(suggest = "sky:gamemodes") String gamemode,
            @Arg(min = 1, max = 500) int slots
    ) {
        return pregenStart(core, sender, gamemode, slots, 2);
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

    @Sub(value = "create <player> [gameMode] [schematic]", category = "admin", desc = "cmd.admin.create")
    @Perm(SkyPermissions.ADMIN_ISLAND_LIFECYCLE)
    private int createCommand(
            CommandSender sender,
            @Arg(suggest = "online_players") String player,
            @Arg(suggest = "sky:gamemodes") @Nullable String gameMode,
            @Nullable String schematic
    ) {
        return adminCreate(core, sender, player, gameMode, schematic);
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

    static int runDoctor(AetherSkyCore core, CommandSender sender) {
        String report = core.diagnostics().buildDoctorReport();
        for (String line : report.split("\n")) {
            sender.sendMessage(net.kyori.adventure.text.Component.text(line));
        }
        return 1;
    }

    static int reloadAll(AetherSkyCore core, CommandSender sender) {
        Locale locale = localeOf(sender);
        long start = System.nanoTime();
        core.reloadAll().whenComplete((v, err) -> {
            long ms = (System.nanoTime() - start) / 1_000_000L;
            if (err != null) {
                core.messages().send(sender, locale, "admin.reload-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.reloaded", Placeholder.unparsed("ms", String.valueOf(ms)));
            }
        });
        return 1;
    }

    static int listAddons(AetherSkyCore core, CommandSender sender) {
        Locale locale = localeOf(sender);
        var addons = core.addons().addons();
        if (addons.isEmpty()) {
            core.messages().send(sender, locale, "admin.addons-empty");
            return 1;
        }
        core.messages().send(sender, locale, "admin.addons-header", Placeholder.unparsed("count", String.valueOf(addons.size())));
        for (AetherAddon addon : addons) {
            var d = addon.context().description();
            Component gmTag = addon instanceof GameModeAddon g
                    ? core.messages().render(locale, "admin.addons-gamemode-tag", Placeholder.unparsed("id", g.gameModeId()))
                    : Component.empty();
            core.messages().send(sender, locale, "admin.addons-entry",
                    Placeholder.unparsed("name", d.name()),
                    Placeholder.unparsed("version", d.version()),
                    Placeholder.unparsed("state", addon.state().name()),
                    Placeholder.component("gamemode", gmTag));
        }
        return 1;
    }



    static int snapshotCreate(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String label) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        UUID actorId = sender instanceof Player p ? p.getUniqueId() : null;
        core.snapshots().createSnapshot(islandOpt.get(), label, actorId).whenComplete((info, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-created",
                        Placeholder.unparsed("name", info.name()),
                        Placeholder.unparsed("bytes", String.valueOf(info.sizeBytes())));
            }
        });
        return 1;
    }

    static int snapshotList(AetherSkyCore core, CommandSender sender, String playerName) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        List<IslandSnapshotService.SnapshotInfo> list = core.snapshots().listSnapshots(islandOpt.get().id());
        core.messages().send(sender, localeOf(sender), "admin.snapshot-list-header",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("count", String.valueOf(list.size())));
        for (IslandSnapshotService.SnapshotInfo info : list) {
            core.messages().send(sender, localeOf(sender), "admin.snapshot-list-entry",
                    Placeholder.unparsed("name", info.name()),
                    Placeholder.unparsed("bytes", String.valueOf(info.sizeBytes())),
                    Placeholder.unparsed("time", Instant.ofEpochMilli(info.createdAt()).toString()));
        }
        return 1;
    }

    static int snapshotRestore(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        UUID actorId = sender instanceof Player p ? p.getUniqueId() : null;
        core.snapshots().restoreSnapshot(islandOpt.get(), name, actorId).whenComplete((res, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-restore-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.snapshot-restored",
                        Placeholder.unparsed("name", name),
                        Placeholder.unparsed("player", playerName));
            }
        });
        return 1;
    }

    static int snapshotDelete(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        boolean ok = core.snapshots().deleteSnapshot(islandOpt.get().id(), name);
        core.messages().send(sender, localeOf(sender), ok ? "admin.snapshot-deleted" : "admin.snapshot-not-found",
                Placeholder.unparsed("name", name));
        return 1;
    }

    static int runHousekeeping(AetherSkyCore core, CommandSender sender) {
        core.housekeeping().runOnce().whenComplete((res, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.housekeeping-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.housekeeping-done",
                        Placeholder.unparsed("audit", String.valueOf(res.purgedAuditRows())),
                        Placeholder.unparsed("cooldowns", String.valueOf(res.purgedCooldownRows())),
                        Placeholder.unparsed("tp", String.valueOf(res.purgedStaleTpRows())));
            }
        });
        return 1;
    }

    static int pregenStart(AetherSkyCore core, CommandSender sender, String gmId, int slots, int chunkSize) {
        Optional<GameModeAddon> gm = core.addons().getGameMode(gmId);
        if (gm.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.gamemode-unknown", Placeholder.unparsed("gamemode", gmId));
            return 1;
        }
        core.messages().send(sender, localeOf(sender), "admin.pregen-started",
                Placeholder.unparsed("gamemode", gmId),
                Placeholder.unparsed("slots", String.valueOf(slots)));
        core.chunkPregen().pregenUpcomingSlots(gm.get(), core.islandState().allocatorFor(gmId), slots, chunkSize)
                .whenComplete((st, err) -> {
                    if (err != null) {
                        core.messages().send(sender, localeOf(sender), "admin.pregen-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                    } else {
                        core.messages().send(sender, localeOf(sender), "admin.pregen-done",
                                Placeholder.unparsed("completed", String.valueOf(st.completedChunks())),
                                Placeholder.unparsed("total", String.valueOf(st.totalChunks())));
                    }
                });
        return 1;
    }

    static int pregenStatus(AetherSkyCore core, CommandSender sender) {
        var st = core.chunkPregen().status();
        core.messages().send(sender, localeOf(sender), "admin.pregen-status",
                Placeholder.unparsed("running", String.valueOf(st.running())),
                Placeholder.unparsed("world", st.worldName()),
                Placeholder.unparsed("completed", String.valueOf(st.completedChunks())),
                Placeholder.unparsed("total", String.valueOf(st.totalChunks())));
        return 1;
    }

    static int pregenStop(AetherSkyCore core, CommandSender sender) {
        boolean stopped = core.chunkPregen().cancel();
        core.messages().send(sender, localeOf(sender), stopped ? "admin.pregen-stopped" : "admin.pregen-not-running");
        return 1;
    }

    static int dumpDiagnostics(AetherSkyCore core, CommandSender sender) {
        core.diagnostics().writeDump().whenComplete((path, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.dump-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, localeOf(sender), "admin.dump-done", Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    static int showAudit(AetherSkyCore core, CommandSender sender, String playerName, int limit) {
        Optional<Island> islandOpt = resolveIslandByPlayer(core, sender, playerName);
        if (islandOpt.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.island-not-found", Placeholder.unparsed("player", playerName));
            return 1;
        }
        Island island = islandOpt.get();
        core.auditLog().listRecent(island.id(), limit).whenComplete((entries, err) -> {
            if (err != null) {
                core.messages().send(sender, localeOf(sender), "admin.audit-failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                return;
            }
            core.messages().send(sender, localeOf(sender), "admin.audit-header",
                    Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(entries.size())));
            for (AuditEntry entry : entries) {
                String actor = entry.actorId() != null ? core.players().resolveName(entry.actorId()) : "SYSTEM";
                String target = entry.targetId() != null ? " -> " + core.players().resolveName(entry.targetId()) : "";
                String detail = entry.detail().isBlank() ? "" : " (" + entry.detail() + ")";
                core.messages().send(sender, localeOf(sender), "admin.audit-entry",
                        Placeholder.unparsed("time", Instant.ofEpochMilli(entry.createdAt()).toString()),
                        Placeholder.unparsed("action", entry.actionKey().asString()),
                        Placeholder.unparsed("actor", actor),
                        Placeholder.unparsed("target", target),
                        Placeholder.unparsed("detail", detail));
            }
        });
        return 1;
    }

    static int showSystemInfo(AetherSkyCore core, CommandSender sender) {
        core.messages().send(sender, localeOf(sender), "admin.info",
                Placeholder.unparsed("runtime", core.isFolia() ? "Folia" : "Paper"),
                Placeholder.unparsed("engine", core.worldEdit().engineId()),
                Placeholder.unparsed("folia_safe", String.valueOf(core.worldEdit().isFoliaSafe())),
                Placeholder.unparsed("islands", String.valueOf(core.spatial().allActiveIslands().size())));
        return 1;
    }

    static int toggleBypass(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player, core.toggleBypass(player) ? "admin.bypass-enabled" : "admin.bypass-disabled");
        }
        return 1;
    }

    static int toggleWhy(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player,
                    core.toggleDebug(player) ? "admin.why-enabled" : "admin.why-disabled",
                    Placeholder.unparsed("command", core.config().effectiveCommands().effectiveAdminCommand()));
        }
        return 1;
    }

    static int setServerSpawn(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player == null) {
            return 1;
        }
        IslandPoint pt = IslandPoint.of(player.getLocation());
        runAsync(core, player, player.locale(), core.teleports().setServerSpawn(pt), "admin.spawn-set",
                Placeholder.unparsed("world", pt.worldName()),
                Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", pt.x())),
                Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", pt.y())),
                Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", pt.z())));
        return 1;
    }

    static int spawnSelf(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player != null) {
            core.teleports().teleportToSpawn(player).thenAccept(ok ->
                    core.messages().send(player, ok ? "admin.spawn-teleported" : "teleport.unsafe-location"));
        }
        return 1;
    }

    static int spawnOther(AetherSkyCore core, CommandSender sender, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            core.messages().send(sender, localeOf(sender), "admin.unknown-player", Placeholder.unparsed("player", name));
            return 1;
        }
        core.teleports().teleportToSpawn(target).thenAccept(ok ->
                core.messages().send(sender, localeOf(sender),
                        ok ? "admin.spawn-teleported-other" : "teleport.unsafe-location",
                        Placeholder.unparsed("player", target.getName())));
        return 1;
    }

    static int inspectHere(AetherSkyCore core, CommandSender sender) {
        Player player = requirePlayer(core, sender);
        if (player == null) {
            return 1;
        }
        Optional<Island> isl = core.spatial().getIslandAt(player.getLocation());
        if (isl.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-island-here");
        } else {
            sendIslandDetail(core, sender, isl.get());
        }
        return 1;
    }

    static int inspectPlayerIsland(AetherSkyCore core, CommandSender sender, String playerName) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> sendIslandDetail(core, sender, isl));
        return 1;
    }

    static void sendIslandDetail(AetherSkyCore core, CommandSender sender, Island isl) {
        core.messages().send(sender, localeOf(sender), "admin.inspect-body",
                Placeholder.unparsed("id", isl.id().toString()),
                Placeholder.unparsed("gamemode", isl.gameModeId()),
                Placeholder.unparsed("owner", core.players().resolveName(isl.owner())),
                Placeholder.unparsed("world", isl.geometry().primaryWorld()),
                Placeholder.unparsed("gx", String.valueOf(isl.geometry().gridX())),
                Placeholder.unparsed("gz", String.valueOf(isl.geometry().gridZ())),
                Placeholder.unparsed("cx", String.valueOf(isl.geometry().centerX())),
                Placeholder.unparsed("cy", String.valueOf(isl.geometry().centerY())),
                Placeholder.unparsed("cz", String.valueOf(isl.geometry().centerZ())),
                Placeholder.unparsed("size", String.valueOf(isl.geometry().sizeChunks())),
                Placeholder.unparsed("min_size", String.valueOf(core.geometry().sizeBounds(isl).minChunks())),
                Placeholder.unparsed("max_size_chunks", String.valueOf(isl.geometry().maxSizeChunks())),
                Placeholder.unparsed("diameter", String.valueOf(isl.geometry().sizeBlocks())),
                Placeholder.unparsed("members", String.valueOf(isl.membership().members().size() + 1)),
                Placeholder.unparsed("coops", String.valueOf(isl.membership().coops().size())),
                Placeholder.unparsed("bans", String.valueOf(isl.membership().banned().size())),
                Placeholder.unparsed("homes", String.valueOf(isl.geometry().homes().size())));
    }

    static int adminTp(AetherSkyCore core, CommandSender sender, String playerName, String dimRaw) {
        Player admin = requirePlayer(core, sender);
        Optional<Island> islOpt = admin != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (admin == null || islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        World.Environment env = switch (dimRaw.toLowerCase(Locale.ROOT)) {
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        if (env == World.Environment.NORMAL) {
            core.teleports().teleportToIsland(admin, isl, "default").thenAccept(ok -> {
                if (!ok) {
                    core.messages().send(admin, "teleport.unsafe-location");
                }
            });
            return 1;
        }
        String worldName = core.worlds().worldForGameMode(isl.gameModeId(), env).orElse(null);
        World targetWorld = worldName != null ? Bukkit.getWorld(worldName) : null;
        if (targetWorld == null) {
            core.messages().send(admin, "admin.dimension-unavailable", Placeholder.unparsed("dimension", env.name()));
            return 1;
        }
        IslandPoint dest = IslandPoint.of(
                worldName,
                isl.geometry().centerX() + 0.5,
                Math.max(targetWorld.getMinHeight() + 16.0,
                        Math.min(targetWorld.getMaxHeight() - 32.0, isl.geometry().centerY() + 1.0)),
                isl.geometry().centerZ() + 0.5
        );
        core.geometry().ensureDimensionPasted(isl, env)
                .thenCompose(v -> core.teleports().teleportSafe(admin, dest))
                .thenAccept(ok -> {
                    if (!ok) {
                        core.messages().send(admin, "teleport.unsafe-location");
                    }
                });
        return 1;
    }

    static int adminCreate(AetherSkyCore core, CommandSender sender, String playerName,
                                   @Nullable String gameModeId, @Nullable String schematic) {
        UUID targetId = resolvePlayerUuid(core, sender, playerName);
        GameModeAddon gm = targetId != null ? resolveGameMode(core, sender, gameModeId) : null;
        if (targetId != null && gm != null) {
            runAsync(core, sender, localeOf(sender), core.lifecycle().createIsland(targetId, gm, schematic, true),
                    "admin.created", Placeholder.unparsed("player", playerName), Placeholder.unparsed("gamemode", gm.gameModeId()));
        }
        return 1;
    }

    static int adminDelete(AetherSkyCore core, CommandSender sender, String playerName, boolean hard) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender),
                        com.aether.sky.api.island.IslandLifecycleService.unwrap(
                                hard ? core.lifecycle().hardDeleteIsland(isl) : core.lifecycle().deleteIsland(isl)),
                        "admin.deleted", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int adminReset(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String schematic) {
        Player actor = sender instanceof Player p ? p : null;
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runAsync(core, sender, localeOf(sender),
                        com.aether.sky.api.island.IslandLifecycleService.unwrap(
                                core.lifecycle().resetIsland(
                                        com.aether.sky.api.island.IslandResetRequest.admin(isl, actor, schematic))),
                        "admin.reset", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int adminSetOwner(AetherSkyCore core, CommandSender sender, String islandPlayer, String newOwnerName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID newOwnerId = resolvePlayerUuid(core, sender, newOwnerName);
        if (islOpt.isPresent() && newOwnerId != null) {
            runAsync(core, sender, localeOf(sender), core.membership().transferOwner(islOpt.get(), newOwnerId),
                    "admin.owner-transferred", Placeholder.unparsed("player", newOwnerName));
        }
        return 1;
    }

    static int adminAddMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (islOpt.isPresent() && targetId != null) {
            runAsync(core, sender, localeOf(sender), core.membership().addMember(islOpt.get(), targetId, null),
                    "admin.member-added", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", islandPlayer));
        }
        return 1;
    }

    static int adminKickMember(AetherSkyCore core, CommandSender sender, String islandPlayer, String targetName) {
        Optional<Island> islOpt = resolveIslandByPlayer(core, sender, islandPlayer);
        UUID targetId = resolvePlayerUuid(core, sender, targetName);
        if (islOpt.isEmpty() || targetId == null) {
            return 1;
        }
        if (islOpt.get().owner().equals(targetId)) {
            core.messages().send(sender, localeOf(sender), "admin.cannot-kick-owner");
            return 1;
        }
        runAsync(core, sender, localeOf(sender), core.membership().removeMember(islOpt.get(), targetId, true),
                "admin.member-kicked", Placeholder.unparsed("target", targetName), Placeholder.unparsed("player", islandPlayer));
        return 1;
    }

    static int adminSetSize(AetherSkyCore core, CommandSender sender, String playerName, int size) {
        UUID adminId = sender instanceof Player p ? p.getUniqueId() : null;
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runSizeAsync(core, sender, core.geometry().setSizeChunks(isl, size, adminId, true), () ->
                        core.messages().send(sender, localeOf(sender), "admin.size-updated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("size", String.valueOf(isl.geometry().sizeChunks())),
                                Placeholder.unparsed("max_size_chunks", String.valueOf(isl.geometry().maxSizeChunks())),
                                Placeholder.unparsed("diameter", String.valueOf(isl.geometry().sizeBlocks())))));
        return 1;
    }

    static int adminSetMaxSize(AetherSkyCore core, CommandSender sender, String playerName, int maxSizeChunks) {
        resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                runSizeAsync(core, sender, core.geometry().setMaxSizeChunks(isl, maxSizeChunks), () ->
                        core.messages().send(sender, localeOf(sender), "admin.max-size-updated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("size", String.valueOf(isl.geometry().sizeChunks())),
                                Placeholder.unparsed("max_size_chunks", String.valueOf(isl.geometry().maxSizeChunks())))));
        return 1;
    }

    static void runSizeAsync(AetherSkyCore core, CommandSender sender, CompletableFuture<Void> future, Runnable onSuccess) {
        Locale locale = localeOf(sender);
        future.whenComplete((v, err) -> {
            if (err == null) {
                onSuccess.run();
                return;
            }
            Throwable root = err instanceof java.util.concurrent.CompletionException && err.getCause() != null ? err.getCause() : err;
            String msg = root.getMessage();
            if (msg != null && msg.startsWith("SIZE_OUT_OF_RANGE:")) {
                String[] parts = msg.substring("SIZE_OUT_OF_RANGE:".length()).split(":");
                String min = parts.length > 0 ? parts[0] : "1";
                String max = parts.length > 1 ? parts[1] : "?";
                core.messages().send(sender, locale, "admin.size-out-of-range",
                        Placeholder.unparsed("min", min),
                        Placeholder.unparsed("max", max));
            } else {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(msg)));
            }
        });
    }

    static void runAsync(AetherSkyCore core, CommandSender sender, @Nullable Locale locale,
                         CompletableFuture<?> future, String successKey, TagResolver... tags) {
        future.whenComplete((v, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, successKey, tags);
            }
        });
    }

    static @Nullable GameModeAddon resolveGameMode(AetherSkyCore core, CommandSender sender, @Nullable String gameModeId) {
        Collection<GameModeAddon> gms = core.addons().gameModes();
        if (gms.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-gamemodes");
            return null;
        }
        if (gameModeId != null && !gameModeId.isBlank()) {
            Optional<GameModeAddon> found = core.addons().getGameMode(gameModeId);
            if (found.isEmpty()) {
                core.messages().send(sender, localeOf(sender), "admin.unknown-gamemode", Placeholder.unparsed("gamemode", gameModeId));
                return null;
            }
            return found.get();
        }
        if (sender instanceof Player p) {
            Optional<GameModeAddon> resolved = core.contextResolver().resolveGameMode(p);
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        String def = core.config().islandDefaults().defaultGameMode();
        if (def != null && !def.isBlank()) {
            Optional<GameModeAddon> byDef = core.addons().getGameMode(def.trim());
            if (byDef.isPresent()) {
                return byDef.get();
            }
        }
        return gms.size() == 1 ? gms.iterator().next() : null;
    }

    static Optional<Island> resolveIslandByPlayer(AetherSkyCore core, CommandSender sender, String playerName) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) {
            return Optional.empty();
        }
        Player online = Bukkit.getServer() != null ? Bukkit.getPlayer(pid) : null;
        Optional<Island> resolved = online != null
                ? core.contextResolver().resolveForPlayer(online)
                : core.contextResolver().resolveForOffline(pid);
        if (resolved.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.player-no-island", Placeholder.unparsed("player", playerName));
        }
        return resolved;
    }

    static @Nullable UUID resolvePlayerUuid(AetherSkyCore core, CommandSender sender, String name) {
        Optional<UUID> resolved = core.players().resolveUuid(name);
        if (resolved.isPresent()) {
            return resolved.get();
        }
        core.messages().send(sender, localeOf(sender), "admin.unknown-player", Placeholder.unparsed("player", name));
        return null;
    }

    static @Nullable Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : null;
    }

    static @Nullable Player requirePlayer(AetherSkyCore core, CommandSender sender) {
        return CoreAdminHandlers.requirePlayer(core, sender);
    }
}
