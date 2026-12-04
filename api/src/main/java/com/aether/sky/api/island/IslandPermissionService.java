package com.aether.sky.api.island;

import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island roles, permission overrides, guest permissions, and island settings.
 */
public interface IslandPermissionService {

    CompletableFuture<IslandRole> createRole(Island island, String name, int priority);

    CompletableFuture<Void> deleteRole(Island island, UUID roleId);

    CompletableFuture<Void> assignRole(Island island, UUID memberId, @Nullable UUID roleId);

    CompletableFuture<Void> setRolePermission(Island island, UUID roleId, IslandPermission permission, TriState state);

    CompletableFuture<Void> setMemberOverride(Island island, UUID memberId, IslandPermission permission, TriState state);

    CompletableFuture<Void> setGuestPermission(Island island, IslandPermission permission, TriState state);

    CompletableFuture<Void> setSetting(Island island, IslandSetting setting, boolean value);
}
