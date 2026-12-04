package com.aether.sky.api.player;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * In-memory cached and DB-backed player identity, locale, UUID/name cache, and namespaced metadata service.
 */
public interface PlayerDataService {

    PlayerProfile getOrDefault(UUID playerId);

    Optional<PlayerProfile> findById(UUID playerId);

    Optional<UUID> resolveUuid(String playerName);

    String resolveName(UUID playerId);

    CompletableFuture<PlayerProfile> updateLocale(UUID playerId, @Nullable String localeTag);

    /**
     * Returns the persistent {@link PlayerMetaContainer} for core and addon-owned player metadata.
     */
    PlayerMetaContainer meta(UUID playerId);
}
