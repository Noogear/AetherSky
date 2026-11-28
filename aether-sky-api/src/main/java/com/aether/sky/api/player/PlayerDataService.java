package com.aether.sky.api.player;

import com.aether.sky.api.visual.BorderColor;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * In-memory cached and DB-backed player profile, UUID/name cache, and preference service.
 */
public interface PlayerDataService {

    PlayerProfile getOrDefault(UUID playerId);

    Optional<PlayerProfile> findById(UUID playerId);

    Optional<UUID> resolveUuid(String playerName);

    String resolveName(UUID playerId);

    CompletableFuture<PlayerProfile> updateBorder(UUID playerId, BorderColor color, boolean enabled);

    CompletableFuture<PlayerProfile> updateFly(UUID playerId, boolean enabled);

    CompletableFuture<PlayerProfile> updateUiPreference(UUID playerId, UiPreference preference);

    CompletableFuture<PlayerProfile> updateLocale(UUID playerId, @Nullable String localeTag);

    CompletableFuture<Integer> incrementResetCount(UUID playerId);

    CompletableFuture<Void> setResetCount(UUID playerId, int count);
}
