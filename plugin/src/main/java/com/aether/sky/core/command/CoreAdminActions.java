package com.aether.sky.core.command;

import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.island.Island;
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

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Execution handlers extracted from {@link CoreAdminCommands} for system ops,
 * snapshots, diagnostics, and administrative island mutations.
 */
final class CoreAdminActions {

    private CoreAdminActions() {}

    static int runDoctor(AetherSkyCore core, CommandSender sender) {
        String report = core.diagnostics().buildDoctorReport();
        for (String line : report.split("\n")) {
            sender.sendMessage(Component.text(line));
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

    static int pregenStart(AetherSkyCore core, CommandSender sender, int slots, int chunkSize) {
        GameModeAddon gm = resolveGameMode(core, sender);
        if (gm == null) return 1;
        String gmId = gm.gameModeId();
        core.messages().send(sender, localeOf(sender), "admin.pregen-started",
                Placeholder.unparsed("gamemode", gmId),
                Placeholder.unparsed("slots", String.valueOf(slots)));
        core.chunkPregen().pregenUpcomingSlots(gm, core.islandState().allocatorFor(gmId), slots, chunkSize)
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
        Player player = CoreAdminHandlers.requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player, core.toggleBypass(player) ? "admin.bypass-enabled" : "admin.bypass-disabled");
        }
        return 1;
    }

    static int toggleWhy(AetherSkyCore core, CommandSender sender) {
        Player player = CoreAdminHandlers.requirePlayer(core, sender);
        if (player != null) {
            core.messages().send(player,
                    core.toggleDebug(player) ? "admin.why-enabled" : "admin.why-disabled",
                    Placeholder.unparsed("command", core.config().effectiveCommands().effectiveAdminCommand()));
        }
        return 1;
    }

    static int setServerSpawn(AetherSkyCore core, CommandSender sender) {
        Player player = CoreAdminHandlers.requirePlayer(core, sender);
        if (player == null) return 1;
        IslandPoint pt = IslandPoint.of(player.getLocation());
        runAsync(core, player, player.locale(), core.teleports().setServerSpawn(pt), "admin.spawn-set",
                Placeholder.unparsed("world", pt.worldName()),
                Placeholder.unparsed("x", String.format(Locale.ROOT, "%.1f", pt.x())),
                Placeholder.unparsed("y", String.format(Locale.ROOT, "%.1f", pt.y())),
                Placeholder.unparsed("z", String.format(Locale.ROOT, "%.1f", pt.z())));
        return 1;
    }

    static int spawnSelf(AetherSkyCore core, CommandSender sender) {
        Player player = CoreAdminHandlers.requirePlayer(core, sender);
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
        Player player = CoreAdminHandlers.requirePlayer(core, sender);
        if (player == null) return 1;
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
        Player admin = CoreAdminHandlers.requirePlayer(core, sender);
        Optional<Island> islOpt = admin != null ? resolveIslandByPlayer(core, sender, playerName) : Optional.empty();
        if (admin == null || islOpt.isEmpty()) return 1;
        Island isl = islOpt.get();
        World.Environment env = switch (dimRaw.toLowerCase(Locale.ROOT)) {
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        if (env == World.Environment.NORMAL) {
            core.teleports().teleportToIsland(admin, isl, "default").thenAccept(ok -> {
                if (!ok) core.messages().send(admin, "teleport.unsafe-location");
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
                    if (!ok) core.messages().send(admin, "teleport.unsafe-location");
                });
        return 1;
    }

    static int adminCreate(AetherSkyCore core, CommandSender sender, String playerName, @Nullable String schematic) {
        UUID targetId = resolvePlayerUuid(core, sender, playerName);
        GameModeAddon gm = targetId != null ? resolveGameMode(core, sender) : null;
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
        if (islOpt.isEmpty() || targetId == null) return 1;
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

    static @Nullable GameModeAddon resolveGameMode(AetherSkyCore core, CommandSender sender) {
        Optional<GameModeAddon> gm = core.addons().activeGameMode();
        if (gm.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.no-gamemodes");
            return null;
        }
        return gm.get();
    }

    static Optional<Island> resolveIslandByPlayer(AetherSkyCore core, CommandSender sender, String playerName) {
        UUID pid = resolvePlayerUuid(core, sender, playerName);
        if (pid == null) return Optional.empty();
        Optional<Island> resolved = core.spatial().getIslandByMember(pid);
        if (resolved.isEmpty()) {
            core.messages().send(sender, localeOf(sender), "admin.player-no-island", Placeholder.unparsed("player", playerName));
        }
        return resolved;
    }

    static @Nullable UUID resolvePlayerUuid(AetherSkyCore core, CommandSender sender, String name) {
        Optional<UUID> resolved = core.players().resolveUuid(name);
        if (resolved.isPresent()) return resolved.get();
        core.messages().send(sender, localeOf(sender), "admin.unknown-player", Placeholder.unparsed("player", name));
        return null;
    }

    static @Nullable Locale localeOf(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : null;
    }
}
