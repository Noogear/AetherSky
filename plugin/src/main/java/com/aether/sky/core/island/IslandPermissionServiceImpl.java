package com.aether.sky.core.island;

import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.event.IslandMemberRoleChangeEvent;
import com.aether.sky.api.event.IslandPermissionChangeEvent;
import com.aether.sky.api.event.IslandSettingChangeEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembershipService;
import com.aether.sky.api.island.IslandPermissionService;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.core.permission.TriStateBitSet;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Pure core {@link IslandPermissionService} managing roles, overrides, guest flags, and island settings.
 */
public final class IslandPermissionServiceImpl implements IslandPermissionService {

    private final IslandCoreState state;
    private final IslandMembershipService membershipService;

    public IslandPermissionServiceImpl(IslandCoreState state, IslandMembershipService membershipService) {
        this.state = Objects.requireNonNull(state, "state");
        this.membershipService = Objects.requireNonNull(membershipService, "membershipService");
    }

    @Override
    public CompletableFuture<IslandRole> createRole(Island island, String name, int priority) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        IslandRole role = new IslandRole(UUID.randomUUID(), name, priority, null);
        impl.membership().putRole(role);
        impl.roleOverrideBitsMap().put(role.id(), TriStateBitSet.EMPTY);
        impl.recompilePermissions(state.templateService::getInternal);
        return state.storage.saveRole(impl.id(), role, TriStateBitSet.EMPTY).thenApply(v -> role);
    }

    @Override
    public CompletableFuture<Void> deleteRole(Island island, UUID roleId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        impl.membership().removeRole(roleId);
        impl.roleOverrideBitsMap().remove(roleId);
        for (IslandMember m : List.copyOf(impl.membership().members())) {
            if (roleId.equals(m.roleId())) {
                impl.membership().putMember(new IslandMember(m.playerId(), null, m.joinedAt()));
            }
        }
        impl.recompilePermissions(state.templateService::getInternal);
        return state.storage.deleteRole(impl.id(), roleId);
    }

    @Override
    public CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        IslandMember existing = impl.membership().member(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Player is not a member of island: " + memberId));
        UUID prevRole = existing.roleId();
        IslandMember updated = new IslandMember(memberId, roleId, existing.joinedAt());
        impl.membership().putMember(updated);
        impl.recompilePermissions(state.templateService::getInternal);
        PaperRuntime.callEvent(new IslandMemberRoleChangeEvent(
                impl, memberId, prevRole, roleId, PaperRuntime.isCurrentThreadAsync()));
        state.recordAudit(impl.id(), AuditAction.ROLE_CHANGE, impl.owner(), memberId,
                roleId != null ? roleId.toString() : "none");
        return state.storage.upsertMember(impl.id(), updated,
                impl.memberOverrideBitsMap().getOrDefault(memberId, TriStateBitSet.EMPTY));
    }

    @Override
    public CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState stateVal) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int id = state.permissionRegistry.permissionId(permission);
        impl.roleOverrideBitsMap().compute(roleId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, stateVal));
        impl.recompilePermissions(state.templateService::getInternal);
        state.storage.queueRolesWrite(impl);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.ROLE, roleId, permission, stateVal, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState stateVal) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int id = state.permissionRegistry.permissionId(permission);
        impl.memberOverrideBitsMap().compute(memberId, (k, cur) -> (cur != null ? cur : TriStateBitSet.EMPTY).with(id, stateVal));
        impl.recompilePermissions(state.templateService::getInternal);
        state.storage.queueFlagWrite(impl);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.MEMBER, memberId, permission, stateVal, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState stateVal) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        int id = state.permissionRegistry.permissionId(permission);
        impl.setGuestOverrideBits(impl.guestOverrideBits().with(id, stateVal));
        impl.recompilePermissions(state.templateService::getInternal);
        state.storage.queueFlagWrite(impl);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandPermissionChangeEvent(
                impl, IslandPermissionChangeEvent.TargetKind.GUEST, null, permission, stateVal, PaperRuntime.isCurrentThreadAsync()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value) {
        IslandImpl impl = IslandCoreState.requireImpl(island);
        boolean oldValue = impl.permissions().getSetting(setting);
        int id = state.permissionRegistry.settingId(setting);
        impl.setSettingOverrideBits(impl.settingOverrideBits().with(id, TriState.fromBoolean(value)));
        impl.recompilePermissions(state.templateService::getInternal);
        state.storage.queueFlagWrite(impl);
        state.syncBus.publishPermissionChange(impl.id());
        PaperRuntime.callEvent(new IslandSettingChangeEvent(
                impl, setting, oldValue, value, PaperRuntime.isCurrentThreadAsync()));
        if (BuiltInSettings.VISITOR_ALLOW.equals(setting) && !value) {
            membershipService.evacuateVisitors(impl);
        }
        return CompletableFuture.completedFuture(null);
    }
}
