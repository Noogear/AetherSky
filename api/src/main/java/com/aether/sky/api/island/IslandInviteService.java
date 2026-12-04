package com.aether.sky.api.island;

import com.aether.extension.OperationResult;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Core island team invitation service shared across all game modes and UI addons.
 */
public interface IslandInviteService {

    OperationResult<IslandInvite> sendInvite(Island island, UUID inviterId, UUID targetId, Duration ttl);

    Optional<IslandInvite> findPendingInvite(UUID targetId, @Nullable String gameModeId);

    Collection<IslandInvite> pendingInvitesForTarget(UUID targetId);

    Collection<IslandInvite> pendingInvitesForIsland(UUID islandId);

    CompletableFuture<OperationResult<Island>> acceptInvite(UUID targetId, @Nullable String gameModeId);

    boolean declineInvite(UUID targetId, @Nullable String gameModeId);

    boolean cancelInvite(UUID islandId, UUID targetId);

    int purgeExpired();
}
