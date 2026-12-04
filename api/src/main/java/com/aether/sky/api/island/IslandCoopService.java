package com.aether.sky.api.island;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing temporary island coops, island coop policies, and expiration/offline sweeps.
 */
public interface IslandCoopService {

    CompletableFuture<IslandCoop> addCoop(Island island, UUID targetId, UUID grantedBy, CoopGrantOptions options);

    CompletableFuture<IslandCoop> updateCoop(Island island, UUID targetId, CoopGrantOptions options);

    CompletableFuture<Boolean> removeCoop(Island island, UUID targetId);

    IslandCoopPolicy getEffectiveCoopPolicy(Island island);

    CompletableFuture<IslandCoopPolicy> updateCoopPolicy(Island island, IslandCoopPolicy patch);

    int sweepExpiredCoops();

    int handlePlayerQuitForCoops(UUID playerId);
}
