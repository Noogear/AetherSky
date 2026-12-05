package com.aether.sky.core.island;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.extension.OperationResult;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.event.IslandInviteEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandInviteService;
import com.aether.sky.api.island.IslandMembershipService;
import com.aether.sky.api.island.SkyErrorCodes;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi-gamemode safe {@link IslandInviteService} lifted into AetherSky Core.
 */
public final class IslandInviteServiceImpl implements IslandInviteService {

    private record InviteKey(UUID targetId, String gameModeId) {
    }

    private final IslandCoreState state;
    private final IslandMembershipService membershipService;
    private final Map<InviteKey, IslandInvite> pending = new ConcurrentHashMap<>();

    public IslandInviteServiceImpl(IslandCoreState state, IslandMembershipService membershipService) {
        this.state = Objects.requireNonNull(state, "state");
        this.membershipService = Objects.requireNonNull(membershipService, "membershipService");
    }

    @Override
    public OperationResult<IslandInvite> sendInvite(Island island, UUID inviterId, UUID targetId, Duration ttl) {
        Objects.requireNonNull(island, "island");
        Objects.requireNonNull(inviterId, "inviterId");
        Objects.requireNonNull(targetId, "targetId");
        if (inviterId.equals(targetId)) {
            OperationResult<IslandInvite> res = OperationResult.fail(SkyErrorCodes.INVITE_SELF);
            state.traceOperationDenied(inviterId, "invite", res);
            return res;
        }
        if (island.membership().isMember(targetId)) {
            OperationResult<IslandInvite> res = OperationResult.fail(SkyErrorCodes.TARGET_ALREADY_MEMBER);
            state.traceOperationDenied(inviterId, "invite", res);
            return res;
        }
        if (island.membership().isBanned(targetId)) {
            OperationResult<IslandInvite> res = OperationResult.fail(SkyErrorCodes.TARGET_BANNED);
            state.traceOperationDenied(inviterId, "invite", res);
            return res;
        }
        GameModeAddon gm = state.gameModeLookup.apply(island.gameModeId());
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(island.owner()) : null;
        int defaultMaxMembers = gm != null && gm.maxMembers() > 0 ? gm.maxMembers() : state.defaultMaxMembers;
        int maxMembers = ownerPlayer != null && ownerPlayer.hasPermission(SkyPermissions.BYPASS_LIMITS)
                ? 0 : state.quotaResolver.resolveQuota(ownerPlayer, island, "members", defaultMaxMembers);
        if (maxMembers > 0 && (island.membership().members().size() + 1) >= maxMembers) {
            OperationResult<IslandInvite> res = OperationResult.fail(SkyErrorCodes.TEAM_FULL,
                    Map.of("max", String.valueOf(maxMembers)));
            state.traceOperationDenied(inviterId, "invite", res);
            return res;
        }
        int defaultTtlSec = gm != null && gm.inviteExpireSeconds() > 0 ? gm.inviteExpireSeconds() : 60;
        Duration effectiveTtl = ttl != null && !ttl.isNegative() && !ttl.isZero()
                ? ttl : Duration.ofSeconds(defaultTtlSec);
        Instant now = Instant.now();
        IslandInvite invite = new IslandInvite(
                island.id(), island.gameModeId(), inviterId, targetId, now, now.plus(effectiveTtl));
        IslandInviteEvent ev = new IslandInviteEvent(
                island, IslandInviteEvent.Action.SEND, invite, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(ev);
        if (ev.isCancelled()) {
            OperationResult<IslandInvite> cancelled = ev.toCancelledResult();
            state.traceOperationDenied(inviterId, "invite", cancelled);
            return cancelled;
        }
        pending.put(new InviteKey(targetId, island.gameModeId()), invite);
        return OperationResult.ok(invite);
    }

    @Override
    public Optional<IslandInvite> findPendingInvite(UUID targetId, @Nullable String gameModeId) {
        Objects.requireNonNull(targetId, "targetId");
        Instant now = Instant.now();
        if (gameModeId != null && !gameModeId.isBlank()) {
            InviteKey key = new InviteKey(targetId, gameModeId.trim());
            IslandInvite found = pending.get(key);
            if (found != null) {
                if (found.isExpired(now)) {
                    pending.remove(key, found);
                    return Optional.empty();
                }
                return Optional.of(found);
            }
            return Optional.empty();
        }
        List<IslandInvite> matches = new ArrayList<>();
        for (Map.Entry<InviteKey, IslandInvite> entry : pending.entrySet()) {
            if (!entry.getKey().targetId().equals(targetId)) {
                continue;
            }
            IslandInvite inv = entry.getValue();
            if (inv.isExpired(now)) {
                pending.remove(entry.getKey(), inv);
            } else {
                matches.add(inv);
            }
        }
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        matches.sort((a, b) -> b.createdAt().compareTo(a.createdAt()));
        return Optional.of(matches.getFirst());
    }

    @Override
    public Collection<IslandInvite> pendingInvitesForTarget(UUID targetId) {
        Instant now = Instant.now();
        List<IslandInvite> out = new ArrayList<>();
        for (Map.Entry<InviteKey, IslandInvite> entry : pending.entrySet()) {
            if (!entry.getKey().targetId().equals(targetId)) {
                continue;
            }
            IslandInvite inv = entry.getValue();
            if (inv.isExpired(now)) {
                pending.remove(entry.getKey(), inv);
            } else {
                out.add(inv);
            }
        }
        return List.copyOf(out);
    }

    @Override
    public Collection<IslandInvite> pendingInvitesForIsland(UUID islandId) {
        Instant now = Instant.now();
        List<IslandInvite> out = new ArrayList<>();
        for (Map.Entry<InviteKey, IslandInvite> entry : pending.entrySet()) {
            IslandInvite inv = entry.getValue();
            if (inv.isExpired(now)) {
                pending.remove(entry.getKey(), inv);
            } else if (inv.islandId().equals(islandId)) {
                out.add(inv);
            }
        }
        return List.copyOf(out);
    }

    @Override
    public CompletableFuture<OperationResult<Island>> acceptInvite(UUID targetId, @Nullable String gameModeId) {
        Optional<IslandInvite> inviteOpt = findPendingInvite(targetId, gameModeId);
        if (inviteOpt.isEmpty()) {
            OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.INVITE_NOT_FOUND);
            state.traceOperationDenied(targetId, "invite-accept", res);
            return CompletableFuture.completedFuture(res);
        }
        IslandInvite invite = inviteOpt.get();
        InviteKey key = new InviteKey(targetId, invite.gameModeId());
        if (invite.isExpired(Instant.now())) {
            pending.remove(key, invite);
            OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.INVITE_EXPIRED);
            state.traceOperationDenied(targetId, "invite-accept", res);
            return CompletableFuture.completedFuture(res);
        }
        Optional<Island> islandOpt = state.spatialIndex.getIslandById(invite.islandId());
        if (islandOpt.isEmpty()) {
            pending.remove(key, invite);
            return CompletableFuture.completedFuture(OperationResult.fail(SkyErrorCodes.INVITE_NOT_FOUND));
        }
        Island island = islandOpt.get();
        if (state.spatialIndex.getIslandByMember(targetId, island.gameModeId()).isPresent()) {
            OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.ALREADY_HAS_ISLAND);
            state.traceOperationDenied(targetId, "invite-accept", res);
            return CompletableFuture.completedFuture(res);
        }
        GameModeAddon gm = state.gameModeLookup.apply(island.gameModeId());
        Player ownerPlayer = Bukkit.getServer() != null ? Bukkit.getPlayer(island.owner()) : null;
        int defaultMaxMembers = gm != null && gm.maxMembers() > 0 ? gm.maxMembers() : state.defaultMaxMembers;
        int maxMembers = ownerPlayer != null && ownerPlayer.hasPermission(SkyPermissions.BYPASS_LIMITS)
                ? 0 : state.quotaResolver.resolveQuota(ownerPlayer, island, "members", defaultMaxMembers);
        if (maxMembers > 0 && (island.membership().members().size() + 1) >= maxMembers) {
            OperationResult<Island> res = OperationResult.fail(SkyErrorCodes.TEAM_FULL,
                    Map.of("max", String.valueOf(maxMembers)));
            state.traceOperationDenied(targetId, "invite-accept", res);
            return CompletableFuture.completedFuture(res);
        }
        IslandInviteEvent ev = new IslandInviteEvent(
                island, IslandInviteEvent.Action.ACCEPT, invite, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(ev);
        if (ev.isCancelled()) {
            OperationResult<Island> cancelled = ev.toCancelledResult();
            state.traceOperationDenied(targetId, "invite-accept", cancelled);
            return CompletableFuture.completedFuture(cancelled);
        }
        pending.remove(key, invite);
        return membershipService.addMember(island, targetId, null)
                .thenApply(v -> OperationResult.ok(island));
    }

    @Override
    public boolean declineInvite(UUID targetId, @Nullable String gameModeId) {
        Optional<IslandInvite> inviteOpt = findPendingInvite(targetId, gameModeId);
        if (inviteOpt.isEmpty()) {
            return false;
        }
        IslandInvite invite = inviteOpt.get();
        if (!pending.remove(new InviteKey(targetId, invite.gameModeId()), invite)) {
            return false;
        }
        state.spatialIndex.getIslandById(invite.islandId()).ifPresent(isl ->
                PaperRuntime.callEvent(new IslandInviteEvent(
                        isl, IslandInviteEvent.Action.DECLINE, invite, PaperRuntime.isCurrentThreadAsync())));
        return true;
    }

    @Override
    public boolean cancelInvite(UUID islandId, UUID targetId) {
        boolean removed = false;
        for (Map.Entry<InviteKey, IslandInvite> entry : pending.entrySet()) {
            IslandInvite inv = entry.getValue();
            if (inv.islandId().equals(islandId) && inv.targetId().equals(targetId)
                    && pending.remove(entry.getKey(), inv)) {
                removed = true;
                state.spatialIndex.getIslandById(islandId).ifPresent(isl ->
                        PaperRuntime.callEvent(new IslandInviteEvent(
                                isl, IslandInviteEvent.Action.CANCEL, inv, PaperRuntime.isCurrentThreadAsync())));
            }
        }
        return removed;
    }

    @Override
    public int purgeExpired() {
        Instant now = Instant.now();
        int count = 0;
        for (Map.Entry<InviteKey, IslandInvite> entry : pending.entrySet()) {
            IslandInvite inv = entry.getValue();
            if (inv.isExpired(now) && pending.remove(entry.getKey(), inv)) {
                count++;
                state.spatialIndex.getIslandById(inv.islandId()).ifPresent(isl ->
                        PaperRuntime.callEvent(new IslandInviteEvent(
                                isl, IslandInviteEvent.Action.EXPIRE, inv, PaperRuntime.isCurrentThreadAsync())));
            }
        }
        return count;
    }
}
