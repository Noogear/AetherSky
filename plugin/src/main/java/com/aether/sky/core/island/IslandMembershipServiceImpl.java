package com.aether.sky.core.island;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.PlayerVisibility;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.event.IslandBanEvent;
import com.aether.sky.api.event.IslandExpelEvent;
import com.aether.sky.api.event.IslandMemberJoinEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandTransferOwnerEvent;
import com.aether.sky.api.event.IslandUnbanEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembershipService;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.permission.TriStateBitSet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Pure core {@link IslandMembershipService} managing members, ownership transfers, bans, expels, and evacuation.
 */
public final class IslandMembershipServiceImpl implements IslandMembershipService {

    private final IslandCoreState state;

    public IslandMembershipServiceImpl(IslandCoreState state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    @Override
    public CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (impl.membership().isOwner(playerId) || impl.membership().member(playerId).isPresent()) {
            return CompletableFuture.completedFuture(null);
        }
        UUID resolvedRole = roleId;
        if (resolvedRole == null) {
            String memberRoleName = IslandCoreState.nonBlankOr(state.islandDefaults.get().defaultMemberRoleName(), "member");
            resolvedRole = impl.membership().roleByName(memberRoleName)
                    .or(() -> impl.membership().roleByName("member"))
                    .map(IslandRole::id)
                    .orElse(null);
        }
        IslandMember member = new IslandMember(playerId, resolvedRole, Instant.now());
        if (impl.membership().removeCoop(playerId) != null) {
            state.storage.deleteCoop(impl.id(), playerId);
        }
        impl.membership().putMember(member);
        impl.memberOverrideBitsMap().putIfAbsent(playerId, TriStateBitSet.EMPTY);
        state.spatialIndex.indexMember(playerId, impl.id());
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        state.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandMemberJoinEvent(impl, playerId, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), AuditAction.MEMBER_JOIN, impl.owner(), playerId,
                roleId != null ? "role=" + roleId : "default");
        return state.storage.upsertMember(impl.id(), member, TriStateBitSet.EMPTY);
    }

    @Override
    public CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        impl.membership().removeMember(playerId);
        impl.memberOverrideBitsMap().remove(playerId);
        state.spatialIndex.unindexMember(playerId, impl.id());
        impl.recompilePermissions(state.templateService::getInternal);
        CoreConfig.PlayerLifecycleSection lifecycle = state.lifecycleConfig.get();
        state.applyClearPolicy(playerId, kicked ? lifecycle.onKicked() : lifecycle.onLeave());
        state.evacuateOrQueuePlayer(impl, playerId);
        state.publishPermissionChange(impl.id());
        state.syncBus.publishPlayerEvacuate(impl.id(), playerId);
        PaperRuntime.callEvent(new IslandMemberLeaveEvent(impl, playerId, kicked, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), kicked ? AuditAction.MEMBER_KICK : AuditAction.MEMBER_LEAVE,
                impl.owner(), playerId, kicked ? "kicked" : "left");
        return state.storage.deleteMember(impl.id(), playerId);
    }

    @Override
    public CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        UUID oldOwner = impl.owner();
        if (oldOwner.equals(newOwnerId)) {
            return CompletableFuture.completedFuture(null);
        }
        IslandTransferOwnerEvent event = new IslandTransferOwnerEvent(
                impl, oldOwner, newOwnerId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        if (event.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        var ownerJoinedAt = com.aether.sky.api.island.IslandMembership.OWNER_JOINED_AT;
        var previousOwnerJoinedAt = Instant.ofEpochMilli(
                com.aether.sky.api.island.IslandMembership.joinedAtMs(impl, oldOwner));
        long nextOwnerJoinedAt = impl.membership().member(newOwnerId).map(member -> member.joinedAt().toEpochMilli())
                .orElseGet(System::currentTimeMillis);
        impl.membership().removeMember(newOwnerId);
        if (impl.membership().removeCoop(newOwnerId) != null) {
            state.storage.deleteCoop(impl.id(), newOwnerId);
        }
        String nextStamp = newOwnerId + "/" + nextOwnerJoinedAt;
        impl.meta().loadRaw(ownerJoinedAt.key().asString(), nextStamp);
        impl.membership().setOwner(newOwnerId);
        String adminRoleName = IslandCoreState.nonBlankOr(state.islandDefaults.get().defaultAdminRoleName(), "co-owner");
        UUID adminRole = impl.membership().roleByName(adminRoleName)
                .or(() -> impl.membership().roleByName("co-owner"))
                .or(() -> impl.membership().roleByName("admin"))
                .map(IslandRole::id)
                .orElse(null);
        IslandMember prevAsMember = new IslandMember(oldOwner, adminRole, previousOwnerJoinedAt);
        impl.membership().putMember(prevAsMember);
        state.spatialIndex.indexMember(newOwnerId, impl.id());
        state.spatialIndex.indexMember(oldOwner, impl.id());
        state.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(state.templateService::getInternal);
        state.publishIslandUpdate(impl.id());
        state.recordAudit(impl.id(), AuditAction.OWNER_TRANSFER, oldOwner, newOwnerId, "owner_transferred");
        return state.storage.transferOwner(impl.id(), newOwnerId, ownerJoinedAt.key().asString(), nextStamp,
                prevAsMember, impl.memberOverrideBitsMap().getOrDefault(oldOwner, TriStateBitSet.EMPTY));
    }

    @Override
    public CompletableFuture<Void> banPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (impl.owner().equals(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("CANNOT_BAN_OWNER"));
        }
        IslandBanEvent event = new IslandBanEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(event);
        if (event.isCancelled()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> kickStep = impl.membership().member(targetId).isPresent()
                ? removeMember(impl, targetId, true)
                : CompletableFuture.completedFuture(null);

        impl.membership().addBan(targetId);
        if (impl.membership().removeCoop(targetId) != null) {
            state.storage.deleteCoop(impl.id(), targetId);
            state.templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(state.templateService::getInternal);
        }
        state.evacuateOrQueuePlayer(impl, targetId);
        state.publishPermissionChange(impl.id());
        state.syncBus.publishPlayerEvacuate(impl.id(), targetId);
        state.recordAudit(impl.id(), AuditAction.BAN, impl.owner(), targetId, "banned");
        return kickStep.thenCompose(v -> state.storage.addBan(impl.id(), targetId));
    }

    @Override
    public CompletableFuture<Void> unbanPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        impl.membership().removeBan(targetId);
        PaperRuntime.callEvent(new IslandUnbanEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), AuditAction.UNBAN, impl.owner(), targetId, "unbanned");
        return state.storage.removeBan(impl.id(), targetId);
    }

    @Override
    public CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (impl.membership().isTrusted(targetId) || Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(false);
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline() || !state.isInsideIsland(target, impl)) {
            return CompletableFuture.completedFuture(false);
        }
        IslandExpelEvent expelEvent = new IslandExpelEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync());
        PaperRuntime.callEvent(expelEvent);
        if (expelEvent.isCancelled()) {
            return CompletableFuture.completedFuture(false);
        }
        state.evacuatePlayer(target);
        if (state.messages != null) {
            state.messages.send(target, "island.expelled");
        }
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public CompletableFuture<Integer> evacuateVisitors(Island island) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        if (Bukkit.getServer() == null) {
            return CompletableFuture.completedFuture(0);
        }
        int evacuated = 0;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!impl.membership().isTrusted(online.getUniqueId())
                    && !online.hasPermission(SkyPermissions.BYPASS_PROTECTION)
                    && !PlayerVisibility.isVanished(online)
                    && state.isInsideIsland(online, impl)) {
                state.evacuatePlayer(online);
                if (state.messages != null) {
                    state.messages.send(online, "island.evacuated");
                }
                evacuated++;
            }
        }
        return CompletableFuture.completedFuture(evacuated);
    }
}
