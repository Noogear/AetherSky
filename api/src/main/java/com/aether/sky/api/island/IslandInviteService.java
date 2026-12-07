package com.aether.sky.api.island;

import com.aether.extension.OperationResult;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Core island team invitation service shared by the active game mode and UI addons.
 */
public interface IslandInviteService {

    OperationResult<IslandInvite> sendInvite(Island island, UUID inviterId, UUID targetId, Duration ttl);

    Optional<IslandInvite> findPendingInvite(UUID targetId);

    Collection<IslandInvite> pendingInvitesForTarget(UUID targetId);

    Collection<IslandInvite> pendingInvitesForIsland(UUID islandId);

    CompletableFuture<OperationResult<Island>> acceptInvite(UUID targetId);

    boolean declineInvite(UUID targetId);

    boolean cancelInvite(UUID islandId, UUID targetId);

    int purgeExpired();
}
