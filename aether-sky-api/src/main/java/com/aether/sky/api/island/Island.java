package com.aether.sky.api.island;

import com.aether.sky.api.permission.IslandPermissionView;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Slim aggregate root representing a skyblock island.
 */
public interface Island {

    IslandIdentity identity();

    IslandGeometry geometry();

    IslandMembership membership();

    IslandPermissionView permissions();

    IslandDirtyChunks dirtyChunks();

    IslandMetaContainer meta();

    default UUID id() {
        return identity().id();
    }

    default UUID owner() {
        return membership().owner();
    }

    default String gameModeId() {
        return identity().gameModeId();
    }

    default @Nullable UUID guestLinkedTemplateId() {
        return null;
    }

    default @Nullable UUID settingLinkedTemplateId() {
        return null;
    }
}
