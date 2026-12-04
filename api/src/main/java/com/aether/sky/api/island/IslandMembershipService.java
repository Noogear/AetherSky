package com.aether.sky.api.island;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island members, ownership transfer, bans, expulsions, and visitor evacuation.
 */
public interface IslandMembershipService {

    CompletableFuture<Void> addMember(Island island, UUID playerId, @Nullable UUID roleId);

    CompletableFuture<Void> removeMember(Island island, UUID playerId, boolean kicked);

    default CompletableFuture<Void> removeMember(Island island, UUID playerId) {
        return removeMember(island, playerId, false);
    }

    CompletableFuture<Void> transferOwner(Island island, UUID newOwnerId);

    CompletableFuture<Void> banPlayer(Island island, UUID targetId);

    CompletableFuture<Void> unbanPlayer(Island island, UUID targetId);

    CompletableFuture<Boolean> expelPlayer(Island island, UUID targetId);

    CompletableFuture<Integer> evacuateVisitors(Island island);
}
