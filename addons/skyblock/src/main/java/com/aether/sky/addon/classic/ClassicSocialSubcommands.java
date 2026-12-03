package com.aether.sky.addon.classic;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCoopPolicy;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.PermissionTemplate;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Team invites, bans, expel, temporary coops, warps, visitor management, lock/open, and team chat subcommands.
 */
final class ClassicSocialSubcommands {

    private record PendingInvite(UUID islandId, UUID inviterId, long expiresAtMillis) {
    }

    private final CommandHelpers h;
    private final ClassicSkyblockAddon addon;
    private final AetherSkyProvider api;
    private final MessageBundle messages;
    private final Map<UUID, PendingInvite> invites = new ConcurrentHashMap<>();

    ClassicSocialSubcommands(CommandHelpers h) {
        this.h = h;
        this.addon = h.addon;
        this.api = h.api;
        this.messages = h.messages;
    }

    void attachAll(LiteralArgumentBuilder<CommandSourceStack> root) {
        SuggestionProvider<CommandSourceStack> players = h.onlinePlayers();
        root
                .then(Commands.literal("members")
                        .executes(c -> listMembers(c.getSource()))
                        .then(Commands.literal("gui").executes(c -> openMembersGui(c.getSource()))))
                .then(Commands.literal("team").executes(c -> listMembers(c.getSource())))
                .then(Commands.literal("invite")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> invitePlayer(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("accept").executes(c -> acceptInvite(c.getSource())))
                .then(Commands.literal("decline").executes(c -> declineInvite(c.getSource())))
                .then(Commands.literal("uninvite")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> uninvitePlayer(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("kick")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> kickMember(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("leave").executes(c -> leaveIsland(c.getSource())))
                .then(Commands.literal("transfer")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> transferOwner(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("ban")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> setBan(c.getSource(), StringArgumentType.getString(c, "player"), true))))
                .then(Commands.literal("unban")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> setBan(c.getSource(), StringArgumentType.getString(c, "player"), false))))
                .then(Commands.literal("banlist")
                        .executes(c -> listBans(c.getSource()))
                        .then(Commands.literal("gui").executes(c -> listBans(c.getSource()))))
                .then(Commands.literal("bans").executes(c -> listBans(c.getSource())))
                .then(Commands.literal("expel")
                        .then(Commands.literal("all").executes(c -> expelAllVisitors(c.getSource())))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> expelVisitor(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("visit")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> visitIsland(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(Commands.literal("setvisit").executes(c -> setVisitLocation(c.getSource())))
                .then(Commands.literal("visitors").executes(c -> showVisitors(c.getSource())))
                .then(Commands.literal("lock").executes(c -> setVisitorLock(c.getSource(), true)))
                .then(Commands.literal("open").executes(c -> setVisitorLock(c.getSource(), false)))
                .then(Commands.literal("warp")
                        .executes(c -> openOrListWarps(c.getSource(), false))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> teleportToWarp(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("setwarp")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> setWarp(c.getSource(), StringArgumentType.getString(c, "name"), true))
                                .then(Commands.argument("public", BoolArgumentType.bool())
                                        .executes(c -> setWarp(c.getSource(),
                                                StringArgumentType.getString(c, "name"),
                                                BoolArgumentType.getBool(c, "public"))))))
                .then(Commands.literal("delwarp")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> deleteWarp(c.getSource(), StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("warps")
                        .executes(c -> openOrListWarps(c.getSource(), false))
                        .then(Commands.literal("public").executes(c -> openOrListWarps(c.getSource(), true))))
                .then(Commands.literal("chat")
                        .executes(c -> toggleTeamChat(c.getSource()))
                        .then(Commands.argument("message", StringArgumentType.greedyString())
                                .executes(c -> sendOneShotChat(c.getSource(), StringArgumentType.getString(c, "message")))))
                .then(Commands.literal("uncoop")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(players)
                                .executes(c -> removeCoop(c.getSource(), StringArgumentType.getString(c, "player")))))
                .then(buildCoopSubcommand(players));
    }

    private int openMembersGui(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        h.requireContextIsland(p).ifPresent(isl -> {
            if (api.ui().isAvailable()) {
                api.ui().openMembersMenu(p, isl);
            } else {
                listMembers(src);
            }
        });
        return 1;
    }

    private int listMembers(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireContextIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        int total = 1 + isl.membership().members().size();
        messages.send(p, "members.header",
                Placeholder.unparsed("total", String.valueOf(total)),
                Placeholder.unparsed("max", String.valueOf(api.quotas().resolveQuota(p, isl, "members", addon.config().maxMembers()))));
        messages.send(p, "members.owner-line", Placeholder.unparsed("owner", h.resolveDisplayName(isl.owner())));
        for (IslandMember member : isl.membership().members()) {
            String roleName = member.roleId() != null
                    ? isl.membership().role(member.roleId()).map(IslandRole::name).orElse("member")
                    : "default";
            messages.send(p, "members.member-line",
                    Placeholder.unparsed("player", h.resolveDisplayName(member.playerId())),
                    Placeholder.unparsed("role", roleName));
        }
        return 1;
    }

    private int invitePlayer(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.INVITE_MEMBER);
        if (isl.isEmpty()) {
            return 1;
        }
        int teamSize = 1 + isl.get().membership().members().size();
        int maxMembers = api.quotas().resolveQuota(p, isl.get(), "members", addon.config().maxMembers());
        if (teamSize >= maxMembers && !p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            messages.send(p, "invite.team-full", Placeholder.unparsed("max", String.valueOf(maxMembers)));
            return 1;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            messages.send(p, "common.player-offline", Placeholder.unparsed("player", targetName));
            return 1;
        }
        if (target.getUniqueId().equals(p.getUniqueId())) {
            messages.send(p, "invite.self");
            return 1;
        }
        long expiresAt = System.currentTimeMillis() + addon.config().inviteExpireSeconds() * 1000L;
        invites.put(target.getUniqueId(), new PendingInvite(isl.get().id(), p.getUniqueId(), expiresAt));
        messages.send(p, "invite.sent", Placeholder.unparsed("player", target.getName()));
        messages.send(target, "invite.received",
                Placeholder.unparsed("player", p.getName()),
                Placeholder.unparsed("command", addon.primaryCommand()));
        return 1;
    }

    private int acceptInvite(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId()).isPresent()) {
            messages.send(p, "invite.already-has-island");
            return 1;
        }
        PendingInvite inv = invites.remove(p.getUniqueId());
        if (inv == null || inv.expiresAtMillis() < System.currentTimeMillis()) {
            messages.send(p, "invite.no-pending");
            return 1;
        }
        Optional<Island> islOpt = api.spatial().getIslandById(inv.islandId());
        if (islOpt.isEmpty()) {
            messages.send(p, "invite.island-missing");
            return 1;
        }
        Island isl = islOpt.get();
        int teamSize = 1 + isl.membership().members().size();
        int maxMembers = api.quotas().resolveQuota(Bukkit.getPlayer(isl.owner()), isl, "members", addon.config().maxMembers());
        if (teamSize >= maxMembers && !p.hasPermission(CommandHelpers.BYPASS_PERMISSION)) {
            messages.send(p, "invite.team-full", Placeholder.unparsed("max", String.valueOf(maxMembers)));
            return 1;
        }
        api.islands().addMember(isl, p.getUniqueId(), null);
        if (addon.config().teleportOnAccept()) {
            api.teleports().teleportToIsland(p, isl, "default");
        }
        messages.send(p, "invite.accepted");
        return 1;
    }

    private int declineInvite(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        PendingInvite inv = invites.remove(p.getUniqueId());
        if (inv == null || inv.expiresAtMillis() < System.currentTimeMillis()) {
            messages.send(p, "invite.no-pending");
            return 1;
        }
        messages.send(p, "invite.declined");
        Player inviter = Bukkit.getPlayer(inv.inviterId());
        if (inviter != null && inviter.isOnline()) {
            messages.send(inviter, "invite.declined-notify", Placeholder.unparsed("player", p.getName()));
        }
        return 1;
    }

    private int uninvitePlayer(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.INVITE_MEMBER);
        if (isl.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        PendingInvite inv = invites.get(targetId);
        if (inv == null || !inv.islandId().equals(isl.get().id())) {
            messages.send(p, "invite.not-invited", Placeholder.unparsed("player", targetName));
            return 1;
        }
        invites.remove(targetId);
        messages.send(p, "invite.cancelled", Placeholder.unparsed("player", targetName));
        return 1;
    }

    private int kickMember(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.KICK_MEMBER);
        if (isl.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        if (isl.get().owner().equals(targetId)) {
            messages.send(p, "kick.cannot-owner");
            return 1;
        }
        api.islands().removeMember(isl.get(), targetId, true);
        messages.send(p, "kick.done", Placeholder.unparsed("player", targetName));
        return 1;
    }

    private int leaveIsland(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        if (isl.get().owner().equals(p.getUniqueId())) {
            messages.send(p, "leave.owner-cannot-leave", Placeholder.unparsed("command", addon.primaryCommand()));
            return 1;
        }
        api.islands().removeMember(isl.get(), p.getUniqueId(), false);
        messages.send(p, "leave.done");
        return 1;
    }

    private int transferOwner(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireOwnerIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        Island isl = islOpt.get();
        if (isl.owner().equals(targetId)) {
            messages.send(p, "transfer.already-owner");
            return 1;
        }
        if (isl.membership().member(targetId).isEmpty()) {
            messages.send(p, "transfer.not-member", Placeholder.unparsed("player", targetName));
            return 1;
        }
        api.islands().transferOwner(isl, targetId).whenComplete((v, err) -> {
            if (err != null) {
                messages.send(p, "transfer.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else {
                messages.send(p, "transfer.done", Placeholder.unparsed("player", targetName));
            }
        });
        return 1;
    }

    private int setBan(CommandSourceStack src, String targetName, boolean ban) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.BAN_PLAYER);
        if (isl.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        if (ban && isl.get().owner().equals(targetId)) {
            messages.send(p, "ban.cannot-owner");
            return 1;
        }
        if (ban) {
            api.islands().banPlayer(isl.get(), targetId);
            messages.send(p, "ban.banned", Placeholder.unparsed("player", targetName));
        } else {
            api.islands().unbanPlayer(isl.get(), targetId);
            messages.send(p, "ban.unbanned", Placeholder.unparsed("player", targetName));
        }
        return 1;
    }

    private int listBans(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireMemberIsland(p);
        if (isl.isEmpty()) {
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openBansMenu(p, isl.get());
            return 1;
        }
        var banned = isl.get().membership().banned();
        messages.send(p, "ban.list-header", Placeholder.unparsed("count", String.valueOf(banned.size())));
        for (UUID uid : banned) {
            messages.send(p, "ban.list-entry", Placeholder.unparsed("player", h.resolveDisplayName(uid)));
        }
        return 1;
    }

    private int expelAllVisitors(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.KICK_MEMBER);
        if (isl.isEmpty()) {
            return 1;
        }
        api.islands().evacuateVisitors(isl.get()).thenAccept(count ->
                messages.send(p, "visit.expelled-all", Placeholder.unparsed("count", String.valueOf(count))));
        return 1;
    }

    private int expelVisitor(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.KICK_MEMBER);
        if (isl.isEmpty()) {
            return 1;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            messages.send(p, "common.player-offline", Placeholder.unparsed("player", targetName));
            return 1;
        }
        api.islands().expelPlayer(isl.get(), target.getUniqueId()).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                messages.send(p, "visit.expelled", Placeholder.unparsed("player", target.getName()));
            } else {
                messages.send(p, "visit.expel-failed", Placeholder.unparsed("player", target.getName()));
            }
        });
        return 1;
    }

    private int visitIsland(CommandSourceStack src, String ownerName) {
        Player p = (Player) src.getSender();
        UUID targetId = h.resolveKnownPlayer(p, ownerName);
        if (targetId == null) {
            return 1;
        }
        Optional<Island> isl = api.spatial().getIslandByMember(targetId, addon.gameModeId());
        if (isl.isEmpty()) {
            messages.send(p, "visit.no-target-island", Placeholder.unparsed("player", ownerName));
            return 1;
        }
        messages.send(p, "visit.teleporting", Placeholder.unparsed("player", ownerName));
        String homeKey = isl.get().geometry().home("visit").isPresent() ? "visit" : "default";
        h.teleportWithFeedback(p, api.teleports().teleportToIsland(p, isl.get(), homeKey), "visit.unsafe");
        return 1;
    }

    private int setVisitLocation(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        if (!isl.get().geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "home.must-stand-inside");
            return 1;
        }
        api.islands().setHome(isl.get(), "visit", IslandPoint.of(p.getLocation()), p.getUniqueId());
        messages.send(p, "visit.location-set");
        return 1;
    }

    private int showVisitors(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Island isl = islOpt.get();
        if (api.ui().isAvailable()) {
            api.ui().openVisitorsMenu(p, isl);
            return 1;
        }
        var visitors = Bukkit.getOnlinePlayers().stream()
                .filter(op -> !isl.membership().isTrusted(op.getUniqueId()))
                .filter(op -> api.spatial().getIslandAt(op.getLocation()).map(here -> here.id().equals(isl.id())).orElse(false))
                .toList();
        messages.send(p, "visit.visitors-header", Placeholder.unparsed("count", String.valueOf(visitors.size())));
        for (Player v : visitors) {
            messages.send(p, "visit.visitors-entry", Placeholder.unparsed("player", v.getName()));
        }
        return 1;
    }

    private int setVisitorLock(CommandSourceStack src, boolean lock) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS).ifPresent(isl ->
                api.islands().setSetting(isl, BuiltInSettings.VISITOR_ALLOW, !lock).thenRun(() ->
                        messages.send(p, lock ? "visit.locked" : "visit.opened")));
        return 1;
    }

    private int openOrListWarps(CommandSourceStack src, boolean globalOnly) {
        Player p = (Player) src.getSender();
        Optional<Island> own = globalOnly ? Optional.empty() : api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (!globalOnly && own.isEmpty()) {
            messages.send(p, "common.not-in-island");
            return 1;
        }
        if (api.ui().isAvailable()) {
            api.ui().openWarpsMenu(p, globalOnly ? null : own.get());
            return 1;
        }
        var warps = globalOnly ? api.islands().allPublicWarps() : api.islands().getWarps(own.get());
        messages.send(p, "warp.list-header", Placeholder.unparsed("count", String.valueOf(warps.size())));
        for (IslandWarp w : warps) {
            String visKey = w.isPublic() ? "warp.visibility-public" : "warp.visibility-private";
            String vis = messages.hasKey(p.locale(), visKey) ? messages.raw(p.locale(), visKey) : (w.isPublic() ? "public" : "private");
            messages.send(p, "warp.list-entry",
                    Placeholder.unparsed("warp", w.name()),
                    Placeholder.unparsed("visibility", vis));
        }
        return 1;
    }

    private int teleportToWarp(CommandSourceStack src, String name) {
        Player p = (Player) src.getSender();
        IslandWarp match = findAccessibleWarp(p, name);
        if (match == null) {
            messages.send(p, "warp.not-found", Placeholder.unparsed("warp", name));
            return 1;
        }
        messages.send(p, "warp.teleporting", Placeholder.unparsed("warp", match.name()));
        Optional<Island> targetIsland = api.spatial().getIslandById(match.islandId());
        h.teleportWithFeedback(p, targetIsland.isPresent() ? api.teleports().teleportToWarp(p, targetIsland.get(), match) : api.teleports().teleportSafe(p, match.location()), "home.unsafe");
        return 1;
    }

    private @Nullable IslandWarp findAccessibleWarp(Player p, String name) {
        Optional<Island> own = api.spatial().getIslandByMember(p.getUniqueId(), addon.gameModeId());
        if (own.isPresent()) {
            for (IslandWarp w : api.islands().getWarps(own.get())) {
                if (w.name().equalsIgnoreCase(name)) {
                    return w;
                }
            }
        }
        for (IslandWarp w : api.islands().allPublicWarps()) {
            if (w.name().equalsIgnoreCase(name)) {
                return w;
            }
        }
        return null;
    }

    private int setWarp(CommandSourceStack src, String name, boolean isPublic) {
        Player p = (Player) src.getSender();
        Optional<Island> isl = h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS);
        if (isl.isEmpty()) {
            return 1;
        }
        if (!isl.get().geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
            messages.send(p, "home.must-stand-inside");
            return 1;
        }
        api.islands().setWarp(isl.get(), name, IslandPoint.of(p.getLocation()), isPublic, p.getUniqueId()).whenComplete((w, err) -> {
            if (err != null) {
                String max = CommandHelpers.extractCauseValue(err, "MAX_WARPS_REACHED:");
                String funds = CommandHelpers.extractCauseValue(err, "INSUFFICIENT_FUNDS:");
                if (max != null) {
                    messages.send(p, "warp.max-warps", Placeholder.unparsed("max", max));
                } else if (funds != null) {
                    messages.send(p, "economy.insufficient", Placeholder.unparsed("cost", funds));
                } else {
                    messages.send(p, "warp.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
                }
            } else {
                messages.send(p, "warp.set", Placeholder.unparsed("warp", w.name()));
            }
        });
        return 1;
    }

    private int deleteWarp(CommandSourceStack src, String name) {
        Player p = (Player) src.getSender();
        h.requireManagePerm(p, BuiltInPermissions.MANAGE_SETTINGS).ifPresent(isl ->
                api.islands().deleteWarp(isl, name).thenAccept(ok ->
                        messages.send(p, Boolean.TRUE.equals(ok) ? "warp.deleted" : "warp.not-found",
                                Placeholder.unparsed("warp", name))));
        return 1;
    }

    private int toggleTeamChat(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        if (h.requireMemberIsland(p).isEmpty()) {
            return 1;
        }
        boolean enabled = api.toggleTeamChat(p);
        messages.send(p, enabled ? "chat.enabled" : "chat.disabled");
        return 1;
    }

    private int sendOneShotChat(CommandSourceStack src, String message) {
        Player p = (Player) src.getSender();
        h.requireMemberIsland(p).ifPresent(isl -> api.sendTeamChat(p, isl, message));
        return 1;
    }

    private LiteralArgumentBuilder<CommandSourceStack> buildCoopSubcommand(SuggestionProvider<CommandSourceStack> onlinePlayers) {
        SuggestionProvider<CommandSourceStack> tplSug = h.templateSuggestions();
        return Commands.literal("coop")
                .executes(c -> listCoops(c.getSource()))
                .then(Commands.literal("list").executes(c -> listCoops(c.getSource())))
                .then(Commands.literal("add")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(c -> addCoop(c.getSource(), StringArgumentType.getString(c, "player"), null, null, null, null, null))
                                .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 43200))
                                        .executes(c -> addCoop(c.getSource(),
                                                StringArgumentType.getString(c, "player"),
                                                IntegerArgumentType.getInteger(c, "minutes"), null, null, null, null))
                                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                                .suggests(tplSug)
                                                .executes(c -> addCoop(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        IntegerArgumentType.getInteger(c, "minutes"),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                        null, null, null))
                                                .then(Commands.argument("owner_offline", BoolArgumentType.bool())
                                                        .executes(c -> addCoop(c.getSource(),
                                                                StringArgumentType.getString(c, "player"),
                                                                IntegerArgumentType.getInteger(c, "minutes"),
                                                                CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                                BoolArgumentType.getBool(c, "owner_offline"), null, null))
                                                        .then(Commands.argument("coop_offline", BoolArgumentType.bool())
                                                                .executes(c -> addCoop(c.getSource(),
                                                                        StringArgumentType.getString(c, "player"),
                                                                        IntegerArgumentType.getInteger(c, "minutes"),
                                                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                                        BoolArgumentType.getBool(c, "owner_offline"),
                                                                        BoolArgumentType.getBool(c, "coop_offline"), null))
                                                                .then(Commands.argument("team_offline", BoolArgumentType.bool())
                                                                        .executes(c -> addCoop(c.getSource(),
                                                                                StringArgumentType.getString(c, "player"),
                                                                                IntegerArgumentType.getInteger(c, "minutes"),
                                                                                CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                                                BoolArgumentType.getBool(c, "owner_offline"),
                                                                                BoolArgumentType.getBool(c, "coop_offline"),
                                                                                BoolArgumentType.getBool(c, "team_offline"))))))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .then(Commands.literal("duration")
                                        .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 43200))
                                                .executes(c -> updateCoopEntry(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        new CoopGrantOptions(null,
                                                                Duration.ofMinutes(IntegerArgumentType.getInteger(c, "minutes")),
                                                                null, null, null)))))
                                .then(Commands.literal("template")
                                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                                .suggests(tplSug)
                                                .executes(c -> updateCoopTemplateEntry(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class))))))
                                .then(Commands.literal("owner_offline")
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(c -> updateCoopEntry(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        new CoopGrantOptions(null, null, BoolArgumentType.getBool(c, "value"), null, null)))))
                                .then(Commands.literal("team_offline")
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(c -> updateCoopEntry(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        new CoopGrantOptions(null, null, null, BoolArgumentType.getBool(c, "value"), null)))))
                                .then(Commands.literal("coop_offline")
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(c -> updateCoopEntry(c.getSource(),
                                                        StringArgumentType.getString(c, "player"),
                                                        new CoopGrantOptions(null, null, null, null, BoolArgumentType.getBool(c, "value"))))))))
                .then(buildCoopPolicyBranch("policy", tplSug))
                .then(buildCoopPolicyBranch("config", tplSug))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(onlinePlayers)
                                .executes(c -> removeCoop(c.getSource(), StringArgumentType.getString(c, "player")))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> buildCoopPolicyBranch(String name, SuggestionProvider<CommandSourceStack> tplSug) {
        return Commands.literal(name)
                .executes(c -> showCoopPolicy(c.getSource()))
                .then(Commands.literal("duration")
                        .then(Commands.argument("minutes", IntegerArgumentType.integer(0, 43200))
                                .executes(c -> updateCoopPolicyPatch(c.getSource(),
                                        new IslandCoopPolicy(null, IntegerArgumentType.getInteger(c, "minutes"), null, null, null)))))
                .then(Commands.literal("owner_offline")
                        .then(Commands.argument("value", BoolArgumentType.bool())
                                .executes(c -> updateCoopPolicyPatch(c.getSource(),
                                        new IslandCoopPolicy(null, null, BoolArgumentType.getBool(c, "value"), null, null)))))
                .then(Commands.literal("team_offline")
                        .then(Commands.argument("value", BoolArgumentType.bool())
                                .executes(c -> updateCoopPolicyPatch(c.getSource(),
                                        new IslandCoopPolicy(null, null, null, BoolArgumentType.getBool(c, "value"), null)))))
                .then(Commands.literal("coop_offline")
                        .then(Commands.argument("value", BoolArgumentType.bool())
                                .executes(c -> updateCoopPolicyPatch(c.getSource(),
                                        new IslandCoopPolicy(null, null, null, null, BoolArgumentType.getBool(c, "value"))))))
                .then(Commands.literal("template")
                        .then(Commands.argument("template", ArgumentTypes.namespacedKey())
                                .suggests(tplSug)
                                .executes(c -> updateCoopPolicyPatch(c.getSource(),
                                        new IslandCoopPolicy(
                                                CommandHelpers.extractTemplateKey(c.getArgument("template", NamespacedKey.class)),
                                                null, null, null, null)))));
    }

    private int listCoops(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        Instant now = Instant.now();
        List<IslandCoop> active = islOpt.get().membership().coops().stream().filter(c -> !c.isExpired(now)).toList();
        String cmd = "/" + addon.primaryCommand();
        Component policyBtn = messages.render(p.locale(), "coop.policy-button").clickEvent(ClickEvent.runCommand(cmd + " coop policy"));
        messages.send(p, "coop.list-header",
                Placeholder.unparsed("count", String.valueOf(active.size())),
                Placeholder.component("policy", policyBtn));
        if (active.isEmpty()) {
            messages.send(p, "coop.list-empty");
            return 1;
        }
        for (IslandCoop coop : active) {
            String targetName = h.resolveDisplayName(coop.playerId());
            String tplName = coop.templateId() != null
                    ? api.templates().getTemplate(coop.templateId()).map(PermissionTemplate::key).orElse("-")
                    : "-";
            long quickStep = Math.max(1L, api.islands().coopQuickExtendMinutes());
            long nextExtend = coop.expiresAt() == null ? quickStep : Math.max(1L, Duration.between(now, coop.expiresAt()).toMinutes()) + quickStep;
            messages.send(p, "coop.list-entry",
                    Placeholder.unparsed("player", targetName),
                    Placeholder.unparsed("tpl", tplName),
                    Placeholder.component("remaining", h.formatRemaining(p.locale(), coop, now)),
                    Placeholder.component("owner_toggle", messages.render(p.locale(), coop.revokeOnOwnerOffline() ? "coop.owner-off-on" : "coop.owner-off-off")
                            .clickEvent(ClickEvent.runCommand(cmd + " coop set " + targetName + " owner_offline " + (!coop.revokeOnOwnerOffline())))),
                    Placeholder.component("team_toggle", messages.render(p.locale(), coop.revokeOnAllMembersOffline() ? "coop.team-off-on" : "coop.team-off-off")
                            .clickEvent(ClickEvent.runCommand(cmd + " coop set " + targetName + " team_offline " + (!coop.revokeOnAllMembersOffline())))),
                    Placeholder.component("coop_toggle", messages.render(p.locale(), coop.revokeOnCoopOffline() ? "coop.helper-off-on" : "coop.helper-off-off")
                            .clickEvent(ClickEvent.runCommand(cmd + " coop set " + targetName + " coop_offline " + (!coop.revokeOnCoopOffline())))),
                    Placeholder.component("extend", messages.render(p.locale(), "coop.extend-button")
                            .clickEvent(ClickEvent.runCommand(cmd + " coop set " + targetName + " duration " + nextExtend))),
                    Placeholder.component("revoke", messages.render(p.locale(), "coop.revoke-button")
                            .clickEvent(ClickEvent.runCommand(cmd + " coop remove " + targetName))));
        }
        return 1;
    }

    private int addCoop(CommandSourceStack src, String targetName, @Nullable Integer minutes,
                        @Nullable String templateKey, @Nullable Boolean ownerOff, @Nullable Boolean coopOff,
                        @Nullable Boolean teamOff) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.INVITE_MEMBER);
        if (islOpt.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        UUID templateId = null;
        if (templateKey != null) {
            Optional<PermissionTemplate> tpl = api.templates().findTemplate(templateKey, p.getUniqueId());
            if (tpl.isEmpty()) {
                messages.send(p, "template.unknown", Placeholder.unparsed("template", templateKey));
                return 1;
            }
            templateId = tpl.get().id();
        }
        Duration duration = minutes != null ? Duration.ofMinutes(minutes) : null;
        api.islands().addCoop(islOpt.get(), targetId, p.getUniqueId(),
                        new CoopGrantOptions(templateId, duration, ownerOff, teamOff, coopOff))
                .whenComplete((coop, err) -> {
                    if (err != null) {
                        sendCoopFailure(p, targetName, err);
                        return;
                    }
                    String resolvedTpl = coop.templateId() != null
                            ? api.templates().getTemplate(coop.templateId()).map(PermissionTemplate::key).orElse("coop")
                            : "coop";
                    messages.send(p, "coop.added",
                            Placeholder.unparsed("player", h.resolveDisplayName(targetId)),
                            Placeholder.unparsed("tpl", resolvedTpl),
                            Placeholder.component("remaining", h.formatRemaining(p.locale(), coop, Instant.now())));
                    Player target = Bukkit.getPlayer(targetId);
                    if (target != null && target.isOnline()) {
                        messages.send(target, "coop.added-target",
                                Placeholder.unparsed("owner", p.getName()),
                                Placeholder.unparsed("tpl", resolvedTpl),
                                Placeholder.component("remaining", h.formatRemaining(target.locale(), coop, Instant.now())));
                    }
                });
        return 1;
    }

    private int updateCoopTemplateEntry(CommandSourceStack src, String targetName, String templateKey) {
        Player p = (Player) src.getSender();
        Optional<PermissionTemplate> tpl = api.templates().findTemplate(templateKey, p.getUniqueId());
        if (tpl.isEmpty()) {
            messages.send(p, "template.unknown", Placeholder.unparsed("template", templateKey));
            return 1;
        }
        return updateCoopEntry(src, targetName, new CoopGrantOptions(tpl.get().id(), null, null, null, null));
    }

    private int updateCoopEntry(CommandSourceStack src, String targetName, CoopGrantOptions options) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.INVITE_MEMBER);
        if (islOpt.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        api.islands().updateCoop(islOpt.get(), targetId, options).whenComplete((updated, err) -> {
            if (err != null) {
                sendCoopFailure(p, targetName, err);
                return;
            }
            String tplName = updated.templateId() != null
                    ? api.templates().getTemplate(updated.templateId()).map(PermissionTemplate::key).orElse("-")
                    : "-";
            messages.send(p, "coop.updated",
                    Placeholder.unparsed("player", h.resolveDisplayName(targetId)),
                    Placeholder.unparsed("tpl", tplName),
                    Placeholder.component("remaining", h.formatRemaining(p.locale(), updated, Instant.now())),
                    Placeholder.component("owner_offline", h.boolComponent(p.locale(), updated.revokeOnOwnerOffline())),
                    Placeholder.component("team_offline", h.boolComponent(p.locale(), updated.revokeOnAllMembersOffline())),
                    Placeholder.component("coop_offline", h.boolComponent(p.locale(), updated.revokeOnCoopOffline())));
        });
        return 1;
    }

    private int showCoopPolicy(CommandSourceStack src) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireMemberIsland(p);
        if (islOpt.isEmpty()) {
            return 1;
        }
        IslandCoopPolicy policy = api.islands().getEffectiveCoopPolicy(islOpt.get());
        boolean ownerOff = Boolean.TRUE.equals(policy.revokeOnOwnerOffline());
        boolean teamOff = Boolean.TRUE.equals(policy.revokeOnAllMembersOffline());
        boolean coopOff = Boolean.TRUE.equals(policy.revokeOnCoopOffline());
        int curMins = policy.defaultDurationMinutes() != null ? policy.defaultDurationMinutes() : 0;

        String cmd = "/" + addon.primaryCommand();
        Component durButtons = Component.join(JoinConfiguration.separator(Component.space()), List.of(
                durationPreset(cmd, h.formatMinutesComponent(p.locale(), 15), 15, curMins == 15),
                durationPreset(cmd, h.formatMinutesComponent(p.locale(), 30), 30, curMins == 30),
                durationPreset(cmd, h.formatMinutesComponent(p.locale(), 60), 60, curMins == 60),
                durationPreset(cmd, h.formatMinutesComponent(p.locale(), 180), 180, curMins == 180),
                messages.render(p.locale(), curMins == 0 ? "coop.policy-no-timer-active" : "coop.policy-no-timer")
                        .clickEvent(ClickEvent.runCommand(cmd + " coop policy duration 0"))
        ));
        String tplKey = policy.defaultTemplateKey() != null ? policy.defaultTemplateKey() : "roles/coop";
        messages.send(p, "coop.policy-header");
        messages.send(p, "coop.policy-template", Placeholder.unparsed("template", tplKey),
                Placeholder.component("inspect", messages.render(p.locale(), "role.inspect-button")
                        .clickEvent(ClickEvent.runCommand(cmd + " template info " + tplKey))));
        messages.send(p, "coop.policy-duration",
                Placeholder.component("duration", h.formatMinutesComponent(p.locale(), curMins)),
                Placeholder.component("presets", durButtons));
        messages.send(p, "coop.policy-owner-offline",
                Placeholder.component("state", h.boolComponent(p.locale(), ownerOff)),
                Placeholder.component("toggle", messages.render(p.locale(), "coop.toggle-button")
                        .clickEvent(ClickEvent.runCommand(cmd + " coop policy owner_offline " + (!ownerOff)))));
        messages.send(p, "coop.policy-team-offline",
                Placeholder.component("state", h.boolComponent(p.locale(), teamOff)),
                Placeholder.component("toggle", messages.render(p.locale(), "coop.toggle-button")
                        .clickEvent(ClickEvent.runCommand(cmd + " coop policy team_offline " + (!teamOff)))));
        messages.send(p, "coop.policy-coop-offline",
                Placeholder.component("state", h.boolComponent(p.locale(), coopOff)),
                Placeholder.component("toggle", messages.render(p.locale(), "coop.toggle-button")
                        .clickEvent(ClickEvent.runCommand(cmd + " coop policy coop_offline " + (!coopOff)))));
        return 1;
    }

    private int updateCoopPolicyPatch(CommandSourceStack src, IslandCoopPolicy patch) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.MANAGE_ROLES);
        if (islOpt.isEmpty()) {
            return 1;
        }
        api.islands().updateCoopPolicy(islOpt.get(), patch).whenComplete((updated, err) -> {
            if (err != null) {
                if (CommandHelpers.containsCauseMessage(err, "UNKNOWN_TEMPLATE:")) {
                    messages.send(p, "template.unknown", Placeholder.unparsed("template",
                            patch.defaultTemplateKey() != null ? patch.defaultTemplateKey() : "?"));
                } else {
                    sendCoopFailure(p, p.getName(), err);
                }
                return;
            }
            messages.send(p, "coop.policy-updated");
            showCoopPolicy(src);
        });
        return 1;
    }

    private void sendCoopFailure(Player p, String targetName, Throwable err) {
        if (CommandHelpers.containsCauseMessage(err, "TARGET_ALREADY_MEMBER")) {
            messages.send(p, "coop.already-member", Placeholder.unparsed("player", targetName));
        } else if (CommandHelpers.containsCauseMessage(err, "TARGET_BANNED")) {
            messages.send(p, "coop.banned", Placeholder.unparsed("player", targetName));
        } else if (CommandHelpers.containsCauseMessage(err, "TARGET_NOT_COOP")) {
            messages.send(p, "coop.not-coop", Placeholder.unparsed("player", targetName));
        } else {
            String max = CommandHelpers.extractCauseValue(err, "MAX_COOP_DURATION_EXCEEDED:");
            if (max != null) {
                messages.send(p, "coop.max-duration", Placeholder.unparsed("max", max));
            } else {
                messages.send(p, "coop.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            }
        }
    }

    private static Component durationPreset(String cmd, Component label, int minutes, boolean active) {
        Component btn = Component.text("[", active ? NamedTextColor.AQUA : NamedTextColor.GRAY)
                .append(label)
                .append(Component.text("]", active ? NamedTextColor.AQUA : NamedTextColor.GRAY))
                .color(active ? NamedTextColor.AQUA : NamedTextColor.GRAY)
                .clickEvent(ClickEvent.runCommand(cmd + " coop policy duration " + minutes));
        return active ? btn.decorate(TextDecoration.BOLD) : btn;
    }

    private int removeCoop(CommandSourceStack src, String targetName) {
        Player p = (Player) src.getSender();
        Optional<Island> islOpt = h.requireManagePerm(p, BuiltInPermissions.KICK_MEMBER);
        if (islOpt.isEmpty()) {
            return 1;
        }
        UUID targetId = h.resolveKnownPlayer(p, targetName);
        if (targetId == null) {
            return 1;
        }
        Island isl = islOpt.get();
        api.islands().removeCoop(isl, targetId).whenComplete((removed, err) -> {
            if (err != null) {
                messages.send(p, "coop.failed", Placeholder.unparsed("error", String.valueOf(err.getMessage())));
            } else if (Boolean.TRUE.equals(removed)) {
                messages.send(p, "coop.removed", Placeholder.unparsed("player", h.resolveDisplayName(targetId)));
                Player target = Bukkit.getPlayer(targetId);
                if (target != null && target.isOnline()) {
                    messages.send(target, "coop.removed-target", Placeholder.unparsed("owner", h.resolveDisplayName(isl.owner())));
                }
            } else {
                messages.send(p, "coop.not-coop", Placeholder.unparsed("player", targetName));
            }
        });
        return 1;
    }
}
