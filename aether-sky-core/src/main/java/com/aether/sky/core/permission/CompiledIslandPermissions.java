package com.aether.sky.core.permission;

import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Lock-free compiled permission evaluator per island.
 * All bitsets are immutable and swapped atomically via {@code volatile Snapshot}.
 */
public final class CompiledIslandPermissions implements IslandPermissionView {

    public record Snapshot(
            Map<UUID, TriStateBitSet> roleEffectiveBits,
            Map<UUID, TriStateBitSet> memberOverrideBits,
            Map<UUID, TriStateBitSet> coopEffectiveBits,
            TriStateBitSet guestEffectiveBits,
            TriStateBitSet settingEffectiveBits
    ) {
    }

    private final PermissionRegistryImpl registry;
    private final IslandMembership membership;
    private final int adminOverrideId;
    private volatile Snapshot snapshot;

    public CompiledIslandPermissions(PermissionRegistryImpl registry, IslandMembership membership) {
        this.registry = registry;
        this.membership = membership;
        this.adminOverrideId = registry.permissionId(BuiltInPermissions.ADMIN_OVERRIDE);
        this.snapshot = new Snapshot(Map.of(), Map.of(), Map.of(), TriStateBitSet.EMPTY, TriStateBitSet.EMPTY);
    }

    public void publish(
            Map<UUID, TriStateBitSet> roleEffectiveBits,
            Map<UUID, TriStateBitSet> memberOverrideBits,
            TriStateBitSet guestEffectiveBits,
            TriStateBitSet settingEffectiveBits
    ) {
        publish(roleEffectiveBits, memberOverrideBits, Map.of(), guestEffectiveBits, settingEffectiveBits);
    }

    public void publish(
            Map<UUID, TriStateBitSet> roleEffectiveBits,
            Map<UUID, TriStateBitSet> memberOverrideBits,
            Map<UUID, TriStateBitSet> coopEffectiveBits,
            TriStateBitSet guestEffectiveBits,
            TriStateBitSet settingEffectiveBits
    ) {
        this.snapshot = new Snapshot(
                Collections.unmodifiableMap(new HashMap<>(roleEffectiveBits)),
                Collections.unmodifiableMap(new HashMap<>(memberOverrideBits)),
                Collections.unmodifiableMap(new HashMap<>(coopEffectiveBits)),
                guestEffectiveBits,
                settingEffectiveBits
        );
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public boolean hasPermission(UUID playerId, IslandPermission permission) {
        if (membership.isOwner(playerId)) {
            return true;
        }
        Snapshot snap = this.snapshot;
        IslandMember member = membership.member(playerId).orElse(null);

        if (member != null) {
            TriStateBitSet memberBits = snap.memberOverrideBits().getOrDefault(playerId, TriStateBitSet.EMPTY);
            TriStateBitSet roleBits = member.roleId() != null
                    ? snap.roleEffectiveBits().getOrDefault(member.roleId(), TriStateBitSet.EMPTY)
                    : TriStateBitSet.EMPTY;

            // Single-pass ADMIN_OVERRIDE check respecting member override precedence over role
            if (!BuiltInPermissions.ADMIN_OVERRIDE.equals(permission)) {
                TriState adminState = memberBits.get(adminOverrideId);
                if (adminState == TriState.INHERIT) {
                    adminState = roleBits.get(adminOverrideId);
                }
                if (adminState == TriState.ALLOW) {
                    return true;
                }
            }

            // Walk child -> parent hierarchy so coarse role/member grants cascade automatically
            for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
                int curId = registry.permissionId(cur);
                TriState direct = memberBits.get(curId);
                if (direct != TriState.INHERIT) {
                    return direct == TriState.ALLOW;
                }
                TriState roleState = roleBits.get(curId);
                if (roleState != TriState.INHERIT) {
                    return roleState == TriState.ALLOW;
                }
            }
            return permission.defaultMember();
        }

        IslandCoop coop = membership.coop(playerId).orElse(null);
        if (coop != null && !coop.isExpired(Instant.now())) {
            TriStateBitSet coopBits = snap.coopEffectiveBits().getOrDefault(playerId, TriStateBitSet.EMPTY);
            for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
                TriState coopState = coopBits.get(registry.permissionId(cur));
                if (coopState != TriState.INHERIT) {
                    return coopState == TriState.ALLOW;
                }
            }
            return permission.defaultGuest();
        }
        for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
            TriState guestState = snap.guestEffectiveBits().get(registry.permissionId(cur));
            if (guestState != TriState.INHERIT) {
                return guestState == TriState.ALLOW;
            }
        }
        return permission.defaultGuest();
    }

    @Override
    public TriState resolvePermission(UUID playerId, IslandPermission permission) {
        if (membership.isOwner(playerId)) {
            return TriState.ALLOW;
        }
        Snapshot snap = this.snapshot;
        IslandMember member = membership.member(playerId).orElse(null);
        if (member != null) {
            TriStateBitSet memberBits = snap.memberOverrideBits().getOrDefault(playerId, TriStateBitSet.EMPTY);
            TriStateBitSet roleBits = member.roleId() != null
                    ? snap.roleEffectiveBits().getOrDefault(member.roleId(), TriStateBitSet.EMPTY)
                    : TriStateBitSet.EMPTY;

            if (!BuiltInPermissions.ADMIN_OVERRIDE.equals(permission)) {
                TriState adminState = memberBits.get(adminOverrideId);
                if (adminState == TriState.INHERIT) {
                    adminState = roleBits.get(adminOverrideId);
                }
                if (adminState == TriState.ALLOW) {
                    return TriState.ALLOW;
                }
            }
            for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
                int curId = registry.permissionId(cur);
                TriState direct = memberBits.get(curId);
                if (direct != TriState.INHERIT) {
                    return direct;
                }
                TriState roleState = roleBits.get(curId);
                if (roleState != TriState.INHERIT) {
                    return roleState;
                }
            }
            return TriState.INHERIT;
        }
        IslandCoop coop = membership.coop(playerId).orElse(null);
        if (coop != null && !coop.isExpired(Instant.now())) {
            TriStateBitSet coopBits = snap.coopEffectiveBits().getOrDefault(playerId, TriStateBitSet.EMPTY);
            for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
                TriState coopState = coopBits.get(registry.permissionId(cur));
                if (coopState != TriState.INHERIT) {
                    return coopState;
                }
            }
            return TriState.INHERIT;
        }
        for (IslandPermission cur = permission; cur != null; cur = cur.parent()) {
            TriState guestState = snap.guestEffectiveBits().get(registry.permissionId(cur));
            if (guestState != TriState.INHERIT) {
                return guestState;
            }
        }
        return TriState.INHERIT;
    }

    @Override
    public boolean getSetting(IslandSetting setting) {
        Snapshot snap = this.snapshot;
        for (IslandSetting cur = setting; cur != null; cur = cur.parent()) {
            TriState state = snap.settingEffectiveBits().get(registry.settingId(cur));
            if (state != TriState.INHERIT) {
                return state == TriState.ALLOW;
            }
        }
        return setting.defaultValue();
    }

    @Override
    public TriState getRolePermission(UUID roleId, IslandPermission permission) {
        TriStateBitSet bits = snapshot.roleEffectiveBits().get(roleId);
        return bits != null ? bits.get(registry.permissionId(permission)) : TriState.INHERIT;
    }

    @Override
    public TriState getMemberOverride(UUID memberId, IslandPermission permission) {
        TriStateBitSet bits = snapshot.memberOverrideBits().get(memberId);
        return bits != null ? bits.get(registry.permissionId(permission)) : TriState.INHERIT;
    }

    @Override
    public TriState getGuestPermission(IslandPermission permission) {
        return snapshot.guestEffectiveBits().get(registry.permissionId(permission));
    }

    public static TriStateBitSet computeEffective(@Nullable TriStateBitSet templateBits, TriStateBitSet overrideBits) {
        return templateBits != null ? overrideBits.overlayOver(templateBits) : overrideBits;
    }
}
