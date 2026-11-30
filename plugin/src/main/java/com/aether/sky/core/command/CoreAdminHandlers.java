package com.aether.sky.core.command;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.CommandRegistrar;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.island.Island;
import java.time.Instant;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.IslandManagerImpl;
import com.mojang.brigadier.arguments.BoolArgumentType;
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
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Island maintenance, addon, cluster, and database admin command handlers extracted from {@link CoreAdminCommands}.
 */
final class CoreAdminHandlers {
    private CoreAdminHandlers() {}

    static int adminSetSetting(AetherSkyCore core, CommandSender sender, String playerName, String settingKey, boolean value) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        Optional<Island> islOpt = CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Optional<IslandSetting> setting = core.permissions().getSetting(settingKey);
        if (setting.isEmpty()) {
            core.messages().send(sender, locale, "admin.unknown-setting", Placeholder.unparsed("setting", settingKey));
            return 1;
        }
        CoreAdminCommands.runAsync(core, sender, locale, core.islands().setSetting(islOpt.get(), setting.get(), value),
                "admin.setting-updated", Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("setting", setting.get().key().getKey()), Placeholder.unparsed("value", String.valueOf(value)));
        return 1;
    }

    static int adminSetLock(AetherSkyCore core, CommandSender sender, String playerName, boolean lock) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.islands().setSetting(isl, BuiltInSettings.VISITOR_ALLOW, !lock),
                        lock ? "admin.island-locked" : "admin.island-opened", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int listSoftDeleted(AetherSkyCore core, CommandSender sender) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        var list = core.mutableIslands().softDeletedIslandsSnapshot();
        if (list.isEmpty()) {
            core.messages().send(sender, locale, "admin.undelete-empty");
            return 1;
        }
        for (IslandImpl isl : list) {
            core.messages().send(sender, locale, "admin.undelete-entry",
                    Placeholder.unparsed("id", isl.id().toString()),
                    Placeholder.unparsed("owner", core.players().resolveName(isl.owner())),
                    Placeholder.unparsed("gamemode", isl.gameModeId()));
        }
        return 1;
    }

    static int adminUndelete(AetherSkyCore core, CommandSender sender, String rawId) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        UUID id;
        try {
            id = UUID.fromString(rawId.trim());
        } catch (IllegalArgumentException ex) {
            core.messages().send(sender, locale, "admin.undelete-not-found", Placeholder.unparsed("id", rawId));
            return 1;
        }
        core.islands().undeleteIsland(id).whenComplete((ok, err) -> {
            if (err != null || !Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, locale, "admin.undelete-not-found", Placeholder.unparsed("id", id.toString()));
            } else {
                core.messages().send(sender, locale, "admin.undelete-done", Placeholder.unparsed("id", id.toString()));
            }
        });
        return 1;
    }

    static int adminPurge(AetherSkyCore core, CommandSender sender, int days) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        core.islands().purgeInactiveIslands(Duration.ofDays(days)).whenComplete((count, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.purge-done",
                        Placeholder.unparsed("count", String.valueOf(count)));
            }
        });
        return 1;
    }

    static int togglePurgeProtectHere(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) {
            return 1;
        }
        Optional<Island> isl = core.spatial().getIslandAt(p.getLocation());
        if (isl.isEmpty()) {
            core.messages().send(sender, CoreAdminCommands.localeOf(sender), "admin.no-island-here");
            return 1;
        }
        return applyPurgeProtect(core, sender, isl.get(), core.players().resolveName(isl.get().owner()));
    }

    static int togglePurgeProtectPlayer(AetherSkyCore core, CommandSender sender, String playerName) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl -> applyPurgeProtect(core, sender, isl, playerName));
        return 1;
    }

    static int applyPurgeProtect(AetherSkyCore core, CommandSender sender, Island isl, String ownerLabel) {
        boolean next = !Boolean.TRUE.equals(isl.meta().get(IslandManagerImpl.KEY_PURGE_PROTECTED).orElse(false));
        isl.meta().set(IslandManagerImpl.KEY_PURGE_PROTECTED, next);
        core.messages().send(sender, CoreAdminCommands.localeOf(sender), "admin.purge-protect-toggled",
                Placeholder.unparsed("player", ownerLabel),
                Placeholder.unparsed("state", String.valueOf(next)));
        return 1;
    }

    static int adminSetResets(AetherSkyCore core, CommandSender sender, String playerName, int count) {
        UUID pid = CoreAdminCommands.resolvePlayerUuid(core, sender, playerName);
        if (pid != null) {
            CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.players().setResetCount(pid, count),
                    "admin.setresets-done", Placeholder.unparsed("player", playerName),
                    Placeholder.unparsed("count", String.valueOf(count)));
        }
        return 1;
    }

    static int toggleSpy(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p != null) {
            core.messages().send(p, core.teamChat().toggleSpy(p.getUniqueId()) ? "admin.spy-enabled" : "admin.spy-disabled");
        }
        return 1;
    }

    static int clearServerSpawn(AetherSkyCore core, CommandSender sender) {
        CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.teleports().setServerSpawn(null), "admin.spawn-cleared");
        return 1;
    }

    static int checkSafeLocation(AetherSkyCore core, CommandSender sender) {
        Player p = requirePlayer(core, sender);
        if (p == null) return 1;
        core.teleports().findSafeLocation(IslandPoint.of(p.getLocation())).thenAccept(opt -> {
            if (opt.isPresent()) {
                IslandPoint pt = opt.get();
                core.messages().send(p, "admin.safeloc-found",
                        Placeholder.unparsed("world", pt.worldName()),
                        Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", pt.x())),
                        Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", pt.y())),
                        Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", pt.z())));
            } else {
                core.messages().send(p, "admin.safeloc-none");
            }
        });
        return 1;
    }

    static int adminEvacuate(AetherSkyCore core, CommandSender sender, String playerName) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                core.islands().evacuateVisitors(isl).thenAccept(count ->
                        core.messages().send(sender, CoreAdminCommands.localeOf(sender), "admin.evacuated",
                                Placeholder.unparsed("player", playerName),
                                Placeholder.unparsed("count", String.valueOf(count)))));
        return 1;
    }

    static int adminResetHomes(AetherSkyCore core, CommandSender sender, String playerName) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.islands().resetHomesToDefault(isl),
                        "admin.homes-reset", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int adminSetName(AetherSkyCore core, CommandSender sender, String playerName, String name) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.islands().setName(isl, name),
                        "admin.name-updated", Placeholder.unparsed("player", playerName),
                        Placeholder.unparsed("name", name)));
        return 1;
    }

    static int adminSetDesc(AetherSkyCore core, CommandSender sender, String playerName, String desc) {
        CoreAdminCommands.resolveIslandByPlayer(core, sender, playerName).ifPresent(isl ->
                CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.islands().setDescription(isl, desc),
                        "admin.desc-updated", Placeholder.unparsed("player", playerName)));
        return 1;
    }

    static int addonInfo(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        Optional<AetherAddon> opt = core.addons().getAddon(id);
        if (opt.isEmpty()) {
            core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
            return 1;
        }
        var d = opt.get().context().description();
        core.messages().send(sender, loc, "admin.addon-info",
                Placeholder.unparsed("id", d.id()),
                Placeholder.unparsed("name", d.name()),
                Placeholder.unparsed("version", d.version()),
                Placeholder.unparsed("state", opt.get().state().name()),
                Placeholder.unparsed("authors", String.join(", ", d.authors())));
        return 1;
    }

    static int addonReload(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        core.addons().reloadAddonAsync(id).thenCompose(ok -> {
            if (!Boolean.TRUE.equals(ok)) {
                return java.util.concurrent.CompletableFuture.completedFuture(false);
            }
            return core.blueprints().reloadBundles().thenApply(c -> true);
        }).whenComplete((ok, err) -> {
            if (err != null) {
                core.messages().send(sender, loc, "admin.reload-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else if (Boolean.TRUE.equals(ok)) {
                core.messages().send(sender, loc, "admin.addon-reloaded", Placeholder.unparsed("id", id));
            } else {
                core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
            }
        });
        return 1;
    }

    static int addonUnload(AetherSkyCore core, CommandSender sender, String id) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        if (core.addons().unloadAddon(id)) {
            core.mutableBlueprints().syncFromAddons();
            core.messages().send(sender, loc, "admin.addon-unloaded", Placeholder.unparsed("id", id));
        } else {
            core.messages().send(sender, loc, "admin.addon-not-found", Placeholder.unparsed("id", id));
        }
        return 1;
    }

    static int clusterStatus(AetherSkyCore core, CommandSender sender) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        long seq = core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql ? sql.lastSeenSeqId() : 0L;
        int subs = core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql ? sql.subscriberCount() : 0;
        core.messages().send(sender, loc, "admin.cluster-status",
                Placeholder.unparsed("distributed", String.valueOf(core.syncBus().isDistributed())),
                Placeholder.unparsed("node", core.syncBus().nodeId()),
                Placeholder.unparsed("seq", String.valueOf(seq)),
                Placeholder.unparsed("subscribers", String.valueOf(subs)));
        return 1;
    }

    static int clusterPoll(AetherSkyCore core, CommandSender sender) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        if (!(core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql)) {
            core.messages().send(sender, loc, "admin.cluster-local-only");
            return 1;
        }
        sql.pollOnce().thenAccept(count ->
                core.messages().send(sender, loc, "admin.cluster-polled", Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    static int clusterPrune(AetherSkyCore core, CommandSender sender) {
        Locale loc = CoreAdminCommands.localeOf(sender);
        if (!(core.syncBus() instanceof com.aether.sky.core.sync.SqlClusterSyncBus sql)) {
            core.messages().send(sender, loc, "admin.cluster-local-only");
            return 1;
        }
        sql.pruneExpired().thenAccept(count ->
                core.messages().send(sender, loc, "admin.cluster-pruned", Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    static int dbStatus(AetherSkyCore core, CommandSender sender) {
        var st = core.mutableStorage().poolStats();
        core.messages().send(sender, CoreAdminCommands.localeOf(sender), "admin.db-status",
                Placeholder.unparsed("dialect", st.dialect()),
                Placeholder.unparsed("prefix", st.tablePrefix()),
                Placeholder.unparsed("active", String.valueOf(st.activeConnections())),
                Placeholder.unparsed("idle", String.valueOf(st.idleConnections())),
                Placeholder.unparsed("total", String.valueOf(st.totalConnections())),
                Placeholder.unparsed("awaiting", String.valueOf(st.threadsAwaitingConnection())),
                Placeholder.unparsed("flags", String.valueOf(st.pendingFlagWrites())),
                Placeholder.unparsed("chunks", String.valueOf(st.pendingChunkWrites())),
                Placeholder.unparsed("roles", String.valueOf(st.pendingRoleWrites())),
                Placeholder.unparsed("meta", String.valueOf(st.pendingMetaWrites())));
        return 1;
    }

    static int dbFlush(AetherSkyCore core, CommandSender sender) {
        CoreAdminCommands.runAsync(core, sender, CoreAdminCommands.localeOf(sender), core.mutableStorage().flushWriteBehindAsync(), "admin.db-flushed");
        return 1;
    }

    static int dbExport(AetherSkyCore core, CommandSender sender, @Nullable String file) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        core.backups().exportSnapshot(file).whenComplete((path, err) -> {
            if (err != null) {
                core.messages().send(sender, locale, "admin.action-failed",
                        Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                core.messages().send(sender, locale, "admin.db-exported",
                        Placeholder.unparsed("file", path.getFileName().toString()));
            }
        });
        return 1;
    }

    static int dbImport(AetherSkyCore core, CommandSender sender, String file) {
        Locale locale = CoreAdminCommands.localeOf(sender);
        core.backups().importSnapshot(file).whenComplete((count, err) -> {
            if (err != null) {
                if (String.valueOf(err.getMessage()).contains("BACKUP_NOT_FOUND")) {
                    core.messages().send(sender, locale, "admin.db-not-found", Placeholder.unparsed("file", file));
                } else {
                    core.messages().send(sender, locale, "admin.action-failed",
                            Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                core.messages().send(sender, locale, "admin.db-imported",
                        Placeholder.unparsed("count", String.valueOf(count)),
                        Placeholder.unparsed("file", file));
            }
        });
        return 1;
    }

    static @Nullable Player requirePlayer(AetherSkyCore core, CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        core.messages().send(sender, null, "admin.player-only");
        return null;
    }

}
