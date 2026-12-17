package com.aether.sky.core.command;

import com.aether.extension.OperationResult;
import com.aether.runtime.PlayerVisibility;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.aether.sky.core.command.CoreIslandPlayerCommands.requirePermittedIsland;
import static com.aether.sky.core.command.CoreIslandPlayerCommands.resolveMemberIsland;
import static com.aether.sky.core.command.CoreIslandPlayerCommands.send;
import static com.aether.sky.core.command.CoreIslandPlayerCommands.sendOperationFailure;

/**
 * Team, invite, ban, coop, visitor, and info execution helpers extracted from {@link CoreIslandPlayerCommands}.
 */
final class CoreIslandSocialActions {

    private CoreIslandSocialActions() {}

    static int listMembers(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    static int invitePlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int acceptInvite(AetherSkyProvider api, GameModeAddon gm, Player p) {
        api.invites().acceptInvite(p.getUniqueId()).whenComplete((res, err) -> {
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

    static int declineInvite(AetherSkyProvider api, GameModeAddon gm, Player p) {
        boolean ok = api.invites().declineInvite(p.getUniqueId());
        send(api, p, (ok ? "player-cmd.invite-declined" : "player-cmd.invite-none"));
        return ok ? 1 : 0;
    }

    static int cancelInvite(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int leaveIsland(AetherSkyProvider api, GameModeAddon gm, Player p) {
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

    static int kickMember(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int transferOwner(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int banPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int unbanPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int listBans(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    static int expelAll(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.KICK_MEMBER);
        if (own.isEmpty()) return 0;
        api.membership().evacuateVisitors(own.get())
                .thenAccept(count -> send(api, p, "player-cmd.expelled-all", "count", count));
        return 1;
    }

    static int expelPlayer(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int visitIsland(AetherSkyProvider api, GameModeAddon gm, Player p, String ownerName) {
        Optional<UUID> tid = api.players().resolveUuid(ownerName);
        if (tid.isEmpty()) {
            api.messages().send(p, "error.player-not-found", Placeholder.unparsed("player", ownerName));
            return 0;
        }
        Optional<Island> target = api.spatial().getIslandByMember(tid.get());
        if (target.isEmpty()) {
            send(api, p, "player-cmd.visit-island-missing", "player", ownerName);
            return 0;
        }
        String homeKey = target.get().geometry().home("visit").isPresent() ? "visit" : "default";
        api.teleports().teleportToIsland(p, target.get(), homeKey);
        return 1;
    }

    static int showVisitors(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = resolveMemberIsland(api, gm, p);
        if (own.isEmpty()) return 0;
        if (api.ui().isAvailable()) {
            api.ui().openVisitorsMenu(p, own.get());
            return 1;
        }
        List<? extends Player> visitors = Bukkit.getOnlinePlayers().stream()
                .filter(op -> !own.get().membership().isTrusted(op.getUniqueId()))
                .filter(op -> !PlayerVisibility.isVanished(op) && PlayerVisibility.canSee(p, op))
                .filter(op -> api.spatial().getIslandAt(op.getLocation()).map(h -> h.id().equals(own.get().id())).orElse(false))
                .toList();
        send(api, p, "player-cmd.visitors-header", "count", visitors.size());
        for (Player v : visitors) {
            send(api, p, "player-cmd.player-entry", "player", v.getName());
        }
        return 1;
    }

    static int addCoop(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int removeCoop(AetherSkyProvider api, GameModeAddon gm, Player p, String targetName) {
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

    static int listCoops(AetherSkyProvider api, GameModeAddon gm, Player p, boolean preferUi) {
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

    static int setLocked(AetherSkyProvider api, GameModeAddon gm, Player p, boolean locked) {
        Optional<Island> own = requirePermittedIsland(api, gm, p, BuiltInPermissions.MANAGE_SETTINGS);
        if (own.isEmpty()) return 0;
        api.islandPermissions().setSetting(own.get(), BuiltInSettings.VISITOR_ALLOW, !locked)
                .thenRun(() -> send(api, p, (locked ? "player-cmd.locked" : "player-cmd.opened")));
        return 1;
    }

    static int showInfo(AetherSkyProvider api, GameModeAddon gm, Player p) {
        Optional<Island> own = api.spatial().getIslandAt(p.getLocation())
                .or(() -> api.contextResolver().resolveForPlayer(p));
        if (own.isEmpty()) {
            api.messages().send(p, "island.no-island");
            return 0;
        }
        Island isl = own.get();
        send(api, p, "player-cmd.island-info",
                "id", isl.id().toString().substring(0, 8),
                "mode", isl.gameModeId(),
                "owner", api.players().resolveName(isl.owner()),
                "members", isl.membership().members().size(),
                "coops", isl.membership().coops().size(),
                "size", isl.geometry().sizeChunks(),
                "max", isl.geometry().maxSizeChunks(),
                "blocks", isl.geometry().sizeBlocks());
        return 1;
    }
}
