package com.aether.sky.core.island;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandBanEvent;
import com.aether.sky.api.event.IslandCoopChangeEvent;
import com.aether.sky.api.event.IslandExpelEvent;
import com.aether.sky.api.event.IslandHomeChangeEvent;
import com.aether.sky.api.event.IslandMemberJoinEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandPermissionChangeEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreDeleteEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.event.IslandSchematicPasteEvent;
import com.aether.sky.api.event.IslandSettingChangeEvent;
import com.aether.sky.api.event.IslandTransferOwnerEvent;
import com.aether.sky.api.event.IslandUnbanEvent;
import com.aether.sky.api.event.IslandWarpChangeEvent;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.backup.IslandSnapshotService;
import com.aether.sky.api.event.IslandBiomeChangeEvent;
import com.aether.sky.api.event.IslandMemberRoleChangeEvent;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.island.Island;
import com.aether.sky.core.diagnostics.CoreProfiler;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandCoopPolicy;
import com.aether.sky.api.island.IslandManager;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.island.TeleportService;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.PaperRuntime;
import com.aether.sky.core.blueprint.BlueprintServiceImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.grid.GridMath;
import com.aether.sky.core.grid.SpiralSlotAllocator;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Async island lifecycle and state mutation manager backed by bounded creation concurrency,
 * {@link SpiralSlotAllocator}, {@link WorldEditEngine}, and {@link HikariStorageEngine}.
 */
final class IslandMemberAndCoopOps {
    private final IslandManagerImpl mgr;

    IslandMemberAndCoopOps(IslandManagerImpl mgr) {
        this.mgr = mgr;
    }

    public CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (impl.membership().isOwner(playerId) || impl.membership().member(playerId).isPresent()) {
            return CompletableFuture.completedFuture(null);
        }
        UUID resolvedRole = roleId;
        if (resolvedRole == null) {
            String memberRoleName = IslandManagerImpl.nonBlankOr(mgr.islandDefaults.get().defaultMemberRoleName(), "member");
            resolvedRole = impl.membership().roleByName(memberRoleName)
                    .or(() -> impl.membership().roleByName("member"))
                    .map(IslandRole::id)
                    .orElse(null);
        }
        IslandMember member = new IslandMember(playerId, resolvedRole, Instant.now());
        impl.membership().removeCoop(playerId);
        impl.membership().putMember(member);
        impl.memberOverrideBitsMap().putIfAbsent(playerId, TriStateBitSet.EMPTY);
        mgr.spatialIndex.indexMember(playerId, impl.id());
        mgr.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandMemberJoinEvent(impl, playerId, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), AuditAction.MEMBER_JOIN, impl.owner(), playerId, roleId != null ? "role=" + roleId : "default");
        return mgr.storage.upsertMember(impl.id(), member, TriStateBitSet.EMPTY);
    }

    public CompletableFuture<Void> removeMember(Island island, UUID playerId) {
        return removeMember(island, playerId, true);
    }

    public CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        impl.membership().removeMember(playerId);
        impl.memberOverrideBitsMap().remove(playerId);
        mgr.spatialIndex.unindexMember(playerId, impl.id());
        impl.recompilePermissions(mgr.templateService::getInternal);
        CoreConfig.PlayerLifecycleSection lifecycle = mgr.lifecycleConfig.get();
        applyClearPolicy(playerId, kicked ? lifecycle.onKicked() : lifecycle.onLeave());
        evacuateOrQueuePlayer(impl, playerId);
        mgr.syncBus.publishPermissionChange(impl.id());
        mgr.syncBus.publishPlayerEvacuate(impl.id(), playerId);
        PaperRuntime.callEvent(new IslandMemberLeaveEvent(impl, playerId, kicked, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), kicked ? AuditAction.MEMBER_KICK : AuditAction.MEMBER_LEAVE, impl.owner(), playerId, kicked ? "kicked" : "left");
        return mgr.storage.deleteMember(impl.id(), playerId);
    }

    public CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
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
        impl.membership().removeMember(newOwnerId);
        impl.membership().removeCoop(newOwnerId);
        impl.membership().setOwner(newOwnerId);
        String adminRoleName = IslandManagerImpl.nonBlankOr(mgr.islandDefaults.get().defaultAdminRoleName(), "co-owner");
        UUID adminRole = impl.membership().roleByName(adminRoleName)
                .or(() -> impl.membership().roleByName("co-owner"))
                .or(() -> impl.membership().roleByName("admin"))
                .map(IslandRole::id)
                .orElse(null);
        IslandMember prevAsMember = new IslandMember(oldOwner, adminRole, Instant.now());
        impl.membership().putMember(prevAsMember);
        mgr.spatialIndex.indexMember(newOwnerId, impl.id());
        mgr.spatialIndex.indexMember(oldOwner, impl.id());
        mgr.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.syncBus.publishIslandUpdate(impl.id());
        mgr.recordAudit(impl.id(), AuditAction.OWNER_TRANSFER, oldOwner, newOwnerId, "owner_transferred");
        return mgr.storage.updateOwner(impl.id(), newOwnerId)
                .thenCompose(v -> mgr.storage.deleteMember(impl.id(), newOwnerId))
                .thenCompose(v -> mgr.storage.upsertMember(impl.id(), prevAsMember,
                        impl.memberOverrideBitsMap().getOrDefault(oldOwner, TriStateBitSet.EMPTY)));
    }

    public CompletableFuture<Void> banPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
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
            mgr.templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(mgr.templateService::getInternal);
        }
        evacuateOrQueuePlayer(impl, targetId);
        mgr.syncBus.publishPermissionChange(impl.id());
        mgr.syncBus.publishPlayerEvacuate(impl.id(), targetId);
        mgr.recordAudit(impl.id(), AuditAction.BAN, impl.owner(), targetId, "banned");
        return kickStep.thenCompose(v -> mgr.storage.addBan(impl.id(), targetId));
    }

    public CompletableFuture<Void> unbanPlayer(Island island, UUID targetId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        impl.membership().removeBan(targetId);
        PaperRuntime.callEvent(new IslandUnbanEvent(impl, targetId, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), AuditAction.UNBAN, impl.owner(), targetId, "unbanned");
        return mgr.storage.removeBan(impl.id(), targetId);
    }

    public CompletableFuture<IslandRole> createRole(Island island, String name, int priority) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        IslandRole role = new IslandRole(UUID.randomUUID(), name, priority, null);
        impl.membership().putRole(role);
        impl.roleOverrideBitsMap().put(role.id(), TriStateBitSet.EMPTY);
        impl.recompilePermissions(mgr.templateService::getInternal);
        return mgr.storage.saveRole(impl.id(), role, TriStateBitSet.EMPTY).thenApply(v -> role);
    }

    public CompletableFuture<Void> deleteRole(Island island, UUID roleId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        impl.membership().removeRole(roleId);
        impl.roleOverrideBitsMap().remove(roleId);
        for (IslandMember m : List.copyOf(impl.membership().members())) {
            if (roleId.equals(m.roleId())) {
                impl.membership().putMember(new IslandMember(m.playerId(), null, m.joinedAt()));
            }
        }
        impl.recompilePermissions(mgr.templateService::getInternal);
        return mgr.storage.deleteRole(impl.id(), roleId);
    }

    public CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        IslandMember existing = impl.membership().member(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Player is not a member of island: " + memberId));
        IslandMember updated = new IslandMember(memberId, roleId, existing.joinedAt());
        impl.membership().putMember(updated);
        impl.recompilePermissions(mgr.templateService::getInternal);
                UUID prevRole = impl.membership().member(memberId).map(IslandMember::roleId).orElse(null);
        PaperRuntime.callEvent(new IslandMemberRoleChangeEvent(impl, memberId, prevRole, roleId, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), AuditAction.ROLE_CHANGE, impl.owner(), memberId, roleId != null ? roleId.toString() : "none");
        return mgr.storage.upsertMember(impl.id(), updated,
                impl.memberOverrideBitsMap().getOrDefault(memberId, TriStateBitSet.EMPTY));
    }

    public CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState state) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        int id = mgr.permissionRegistry.permissionId(permission);
        impl.roleOverrideBitsMap().compute(roleId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, state));
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.storage.queueRolesWrite(impl);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.ROLE, roleId, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState state) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        int id = mgr.permissionRegistry.permissionId(permission);
        impl.memberOverrideBitsMap().compute(memberId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, state));
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.storage.queueFlagWrite(impl);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.MEMBER, memberId, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState state) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        int id = mgr.permissionRegistry.permissionId(permission);
        impl.setGuestOverrideBits(impl.guestOverrideBits().with(id, state));
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.storage.queueFlagWrite(impl);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.GUEST, null, permission, state, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        boolean oldValue = impl.permissions().getSetting(setting);
        int id = mgr.permissionRegistry.settingId(setting);
        impl.setSettingOverrideBits(impl.settingOverrideBits().with(id, TriState.fromBoolean(value)));
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.storage.queueFlagWrite(impl);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandSettingChangeEvent(
                impl, setting, oldValue, value, PaperRuntime.isCurrentThreadAsync()));
        if (BuiltInSettings.VISITOR_ALLOW.equals(setting) && !value) {
            mgr.evacuateVisitors(impl);
        }
        return CompletableFuture.completedFuture(null);
    }

    public IslandCoopPolicy getEffectiveCoopPolicy(Island island) {
        CoreConfig.CoopSection cfg = mgr.coopConfig.get();
        String tpl = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE)
                .filter(s -> !s.isBlank())
                .orElse(IslandManagerImpl.nonBlankOr(cfg.defaultTemplate(), "roles/coop"));
        int mins = island.meta().get(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES)
                .map(m -> Math.max(0, m))
                .orElse(Math.max(0, cfg.defaultDurationMinutes()));
        boolean ownerOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE)
                .orElse(cfg.revokeOnOwnerOffline());
        boolean teamOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE)
                .orElse(cfg.revokeOnAllMembersOffline());
        boolean coopOff = island.meta().get(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE)
                .orElse(cfg.revokeOnCoopOffline());
        return new IslandCoopPolicy(tpl, mins, ownerOff, teamOff, coopOff);
    }

    public CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (patch == null) {
            return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
        }
        CoreConfig.CoopSection cfg = mgr.coopConfig.get();
        if (patch.defaultTemplateKey() != null) {
            String trimmed = patch.defaultTemplateKey().trim();
            if (trimmed.isEmpty() || mgr.templateService.findTemplate(trimmed, impl.owner()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("UNKNOWN_TEMPLATE:" + patch.defaultTemplateKey()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_TEMPLATE, trimmed);
        }
        if (patch.defaultDurationMinutes() != null) {
            int mins = patch.defaultDurationMinutes();
            if (mins < 0) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            }
            if (mins > 0 && cfg.maxDurationMinutes() > 0 && mins > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            }
            impl.meta().set(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES, mins);
        }
        if (patch.revokeOnOwnerOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_OWNER_OFFLINE, patch.revokeOnOwnerOffline());
        }
        if (patch.revokeOnAllMembersOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_ALL_MEMBERS_OFFLINE, patch.revokeOnAllMembersOffline());
        }
        if (patch.revokeOnCoopOffline() != null) {
            impl.meta().set(IslandCoopPolicy.KEY_REVOKE_COOP_OFFLINE, patch.revokeOnCoopOffline());
        }
        mgr.syncBus.publishIslandUpdate(impl.id());
        return CompletableFuture.completedFuture(getEffectiveCoopPolicy(impl));
    }

    public CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        if (impl.membership().isMember(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_ALREADY_MEMBER"));
        }
        if (impl.membership().isBanned(targetId)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_BANNED"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = mgr.coopConfig.get();
        IslandCoopPolicy policy = getEffectiveCoopPolicy(impl);

        UUID templateId = opts.templateId();
        if (templateId != null) {
            if (mgr.templateService.getTemplate(templateId).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + templateId));
            }
        } else {
            String tplKey = IslandManagerImpl.nonBlankOr(policy.defaultTemplateKey(), "roles/coop");
            templateId = mgr.templateService.findTemplate(tplKey, impl.owner())
                    .map(t -> t.id())
                    .orElse(null);
            if (templateId == null) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown default coop template: " + tplKey));
            }
        }

        Duration effectiveDuration = opts.duration();
        if (effectiveDuration == null) {
            int defaultMins = policy.defaultDurationMinutes() != null ? policy.defaultDurationMinutes() : 0;
            effectiveDuration = defaultMins > 0 ? Duration.ofMinutes(defaultMins) : null;
        } else if (effectiveDuration.isNegative()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
        } else if (effectiveDuration.isZero()) {
            effectiveDuration = null;
        } else if (cfg.maxDurationMinutes() > 0 && effectiveDuration.toMinutes() > cfg.maxDurationMinutes()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
        }

        Instant now = Instant.now();
        Instant expiresAt = effectiveDuration != null ? now.plus(effectiveDuration) : null;
        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : Boolean.TRUE.equals(policy.revokeOnOwnerOffline());
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : Boolean.TRUE.equals(policy.revokeOnAllMembersOffline());
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : Boolean.TRUE.equals(policy.revokeOnCoopOffline());

        IslandCoop coop = new IslandCoop(
                targetId, grantedBy, templateId, now, expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(coop);
        mgr.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.ADD, targetId, coop, PaperRuntime.isCurrentThreadAsync()));
        mgr.recordAudit(impl.id(), AuditAction.COOP_GRANT, grantedBy, targetId, "coop_granted");
        return CompletableFuture.completedFuture(coop);
    }

    public CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        Instant now = Instant.now();
        IslandCoop existing = impl.membership().coop(targetId).orElse(null);
        if (existing == null || existing.isExpired(now)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("TARGET_NOT_COOP"));
        }
        CoopGrantOptions opts = options != null ? options : CoopGrantOptions.DEFAULTS;
        CoreConfig.CoopSection cfg = mgr.coopConfig.get();

        UUID templateId = existing.templateId();
        if (opts.templateId() != null) {
            if (mgr.templateService.getTemplate(opts.templateId()).isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown template: " + opts.templateId()));
            }
            templateId = opts.templateId();
        }

        Instant expiresAt = existing.expiresAt();
        if (opts.duration() != null) {
            Duration dur = opts.duration();
            if (dur.isNegative()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Coop duration cannot be negative"));
            } else if (dur.isZero()) {
                expiresAt = null;
            } else if (cfg.maxDurationMinutes() > 0 && dur.toMinutes() > cfg.maxDurationMinutes()) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("MAX_COOP_DURATION_EXCEEDED:" + cfg.maxDurationMinutes()));
            } else {
                expiresAt = now.plus(dur);
            }
        }

        boolean revokeOwnerOffline = opts.revokeOnOwnerOffline() != null
                ? opts.revokeOnOwnerOffline() : existing.revokeOnOwnerOffline();
        boolean revokeTeamOffline = opts.revokeOnAllMembersOffline() != null
                ? opts.revokeOnAllMembersOffline() : existing.revokeOnAllMembersOffline();
        boolean revokeCoopOffline = opts.revokeOnCoopOffline() != null
                ? opts.revokeOnCoopOffline() : existing.revokeOnCoopOffline();

        IslandCoop updated = new IslandCoop(
                targetId, existing.grantedBy(), templateId, existing.grantedAt(), expiresAt,
                revokeOwnerOffline, revokeTeamOffline, revokeCoopOffline
        );
        impl.membership().putCoop(updated);
        mgr.templateService.rebuildReverseLinks(impl);
        impl.recompilePermissions(mgr.templateService::getInternal);
        mgr.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandCoopChangeEvent(
                impl, IslandCoopChangeEvent.Action.UPDATE, targetId, updated, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(updated);
    }

    public CompletableFuture<Boolean> removeCoop(Island island, UUID targetId) {
        IslandImpl impl = IslandManagerImpl.requireImpl(island);
        IslandCoop removed = impl.membership().removeCoop(targetId);
        if (removed != null) {
            mgr.templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(mgr.templateService::getInternal);
            mgr.syncBus.publishPermissionChange(impl.id());
            PaperRuntime.callEvent(new IslandCoopChangeEvent(
                    impl, IslandCoopChangeEvent.Action.REMOVE, targetId, removed, PaperRuntime.isCurrentThreadAsync()));
            mgr.recordAudit(impl.id(), AuditAction.COOP_REVOKE, impl.owner(), targetId, "coop_revoked");
            if (Bukkit.getServer() != null && !impl.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)) {
                evacuateOrQueuePlayer(impl, targetId);
            }
        }
        return CompletableFuture.completedFuture(removed != null);
    }

    public int sweepExpiredCoops() {
        Instant now = Instant.now();
        int expiredCount = 0;
        boolean notify = mgr.coopConfig.get().notifyOnExpire();
        for (Island active : mgr.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedList = new ArrayList<>();
            for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                if (coop.isExpired(now) && impl.membership().removeCoop(coop.playerId()) != null) {
                    removedList.add(coop);
                }
            }
            if (removedList.isEmpty()) {
                continue;
            }
            expiredCount += removedList.size();
            mgr.templateService.rebuildReverseLinks(impl);
            impl.recompilePermissions(mgr.templateService::getInternal);
            mgr.syncBus.publishPermissionChange(impl.id());
            for (IslandCoop coop : removedList) {
                PaperRuntime.callEvent(new IslandCoopChangeEvent(
                        impl, IslandCoopChangeEvent.Action.EXPIRE, coop.playerId(), coop, PaperRuntime.isCurrentThreadAsync()));
            }
            if (notify && mgr.messages != null && Bukkit.getServer() != null) {
                for (IslandCoop coop : removedList) {
                    notifyPlayerIfOnline(coop.playerId(), "coop.expired", resolveName(impl.owner()));
                    notifyPlayerIfOnline(impl.owner(), "coop.expired-owner", resolveName(coop.playerId()));
                }
            }
        }
        return expiredCount;
    }

    public int handlePlayerQuitForCoops(UUID playerId) {
        int removedCount = 0;
        boolean notify = mgr.coopConfig.get().notifyOnExpire();
        for (Island active : mgr.spatialIndex.allActiveIslands()) {
            if (!(active instanceof IslandImpl impl) || impl.membership().coops().isEmpty()) {
                continue;
            }
            List<IslandCoop> removedByOwnerQuit = new ArrayList<>();
            List<IslandCoop> removedByTeamQuit = new ArrayList<>();
            boolean changed = false;

            boolean isOwnerQuitting = impl.owner().equals(playerId);
            if (isOwnerQuitting) {
                for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                    if (coop.revokeOnOwnerOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                        removedByOwnerQuit.add(coop);
                        changed = true;
                    }
                }
            }

            if (impl.membership().isMember(playerId) && !impl.membership().coops().isEmpty()) {
                boolean anyOtherTeamOnline = (!impl.owner().equals(playerId) && mgr.onlineChecker.test(impl.owner()));
                if (!anyOtherTeamOnline) {
                    for (IslandMember member : impl.membership().members()) {
                        if (!member.playerId().equals(playerId) && mgr.onlineChecker.test(member.playerId())) {
                            anyOtherTeamOnline = true;
                            break;
                        }
                    }
                }
                if (!anyOtherTeamOnline) {
                    for (IslandCoop coop : List.copyOf(impl.membership().coops())) {
                        if (coop.revokeOnAllMembersOffline() && impl.membership().removeCoop(coop.playerId()) != null) {
                            removedByTeamQuit.add(coop);
                            changed = true;
                        }
                    }
                }
            }

            if (!impl.membership().isMember(playerId)) {
                IslandCoop coop = impl.membership().coop(playerId).orElse(null);
                if (coop != null && coop.revokeOnCoopOffline() && impl.membership().removeCoop(playerId) != null) {
                    removedCount++;
                    changed = true;
                }
            }

            if (changed) {
                removedCount += removedByOwnerQuit.size() + removedByTeamQuit.size();
                mgr.templateService.rebuildReverseLinks(impl);
                impl.recompilePermissions(mgr.templateService::getInternal);
                mgr.syncBus.publishPermissionChange(impl.id());
                if (notify && mgr.messages != null && Bukkit.getServer() != null) {
                    String ownerName = resolveName(impl.owner());
                    for (IslandCoop coop : removedByOwnerQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-owner-offline", ownerName);
                    }
                    for (IslandCoop coop : removedByTeamQuit) {
                        notifyPlayerIfOnline(coop.playerId(), "coop.revoked-team-offline", ownerName);
                    }
                }
            }
        }
        return removedCount;
    }

    private void notifyPlayerIfOnline(UUID targetId, String messageKey, String partnerName) {
        Player p = Bukkit.getPlayer(targetId);
        if (p != null && p.isOnline() && mgr.messages != null) {
            p.getScheduler().run(mgr.plugin, task -> {
                if (p.isOnline()) {
                    mgr.messages.send(p, messageKey, Placeholder.unparsed("player", partnerName));
                }
            }, null);
        }
    }

    String resolveName(UUID playerId) {
        if (mgr.playerDataService != null) {
            return mgr.playerDataService.resolveName(playerId);
        }
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayer(playerId);
            if (online != null) {
                return online.getName();
            }
            OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
            String name = offline != null ? offline.getName() : null;
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    void evacuateOnlinePlayersInside(IslandImpl island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isInsideIsland(player, island)) {
                evacuatePlayer(player);
            }
        }
    }

    void evacuateOrQueuePlayer(IslandImpl island, UUID targetId) {
        if (Bukkit.getServer() == null) {
            mgr.storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
            return;
        }
        Player online = Bukkit.getPlayer(targetId);
        if (online == null) {
            mgr.storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
            return;
        }
        if (isInsideIsland(online, island)) {
            evacuatePlayer(online);
        }
    }

    void queueOfflineEvacuation(IslandImpl island, UUID targetId) {
        if (Bukkit.getServer() == null || Bukkit.getPlayer(targetId) == null) {
            mgr.storage.recordPendingPlayerAction(targetId, "EVACUATE", island.id());
        }
    }

    boolean isInsideIsland(Player player, IslandImpl island) {
        return mgr.spatialIndex.getIslandAt(player.getLocation())
                .map(i -> i.id().equals(island.id()))
                .orElse(false);
    }

    void evacuatePlayer(Player player) {
        if (mgr.teleportService != null) {
            mgr.teleportService.teleportToSpawn(player);
            return;
        }
        var loadedWorlds = Bukkit.getWorlds();
        if (!loadedWorlds.isEmpty()) {
            teleportToSpawnSafely(player, loadedWorlds.getFirst().getSpawnLocation());
        }
    }

    private void teleportToSpawnSafely(Player player, Location spawn) {
        player.getScheduler().run(mgr.plugin, task -> {
            if (player.isOnline()) {
                player.setFallDistance(0f);
                player.teleportAsync(spawn);
            }
        }, null);
    }

    void applyClearPolicyToTeam(IslandImpl island, CoreConfig.ClearPolicy policy) {
        applyClearPolicy(island.owner(), policy);
        for (IslandMember member : island.membership().members()) {
            applyClearPolicy(member.playerId(), policy);
        }
    }

    void applyClearPolicy(UUID playerId, CoreConfig.ClearPolicy policy) {
        if (policy == null || !policy.hasAnyClear()) {
            return;
        }
        if (Bukkit.getServer() == null) {
            mgr.storage.recordPendingPlayerClear(playerId, policy);
            return;
        }
        Player online = Bukkit.getPlayer(playerId);
        if (online == null) {
            mgr.storage.recordPendingPlayerClear(playerId, policy);
            return;
        }
        online.getScheduler().run(mgr.plugin, task -> {
            if (!online.isOnline()) {
                return;
            }
            applyClearToOnlinePlayer(online, policy);
        }, null);
    }

    public static void applyClearToOnlinePlayer(Player online, CoreConfig.ClearPolicy policy) {
        if (policy.clearInventory()) {
            online.getInventory().clear();
        }
        if (policy.clearEnderChest()) {
            online.getEnderChest().clear();
        }
        if (policy.clearExperience()) {
            online.setExp(0f);
            online.setLevel(0);
            online.setTotalExperience(0);
        }
        if (policy.clearEffects()) {
            for (PotionEffect effect : List.copyOf(online.getActivePotionEffects())) {
                online.removePotionEffect(effect.getType());
            }
        }
        if (policy.resetHealth()) {
            var maxHealthAttr = online.getAttribute(Attribute.MAX_HEALTH);
            double maxHealth = maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0;
            online.setHealth(Math.max(1.0, maxHealth));
        }
        if (policy.resetHunger()) {
            online.setFoodLevel(20);
            online.setSaturation(5.0f);
            online.setExhaustion(0.0f);
        }
    }

}
