package com.aether.sky.api.permission;

import java.util.UUID;

/**
 * Lock-free, thread-safe permission evaluation view on an {@link com.aether.sky.api.island.Island}.
 */
public interface IslandPermissionView {

    boolean hasPermission(UUID playerId, IslandPermission permission);

    TriState resolvePermission(UUID playerId, IslandPermission permission);

    boolean getSetting(IslandSetting setting);

    TriState getRolePermission(UUID roleId, IslandPermission permission);

    TriState getMemberOverride(UUID memberId, IslandPermission permission);

    TriState getGuestPermission(IslandPermission permission);
}
