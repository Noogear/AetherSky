package com.aether.sky.api.island;

import com.aether.extension.OperationResult;
import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Domain service managing island creation, reset, soft/hard deletion, restoration, and inactivity purging.
 */
public interface IslandLifecycleService {

    String ATTR_PASTE_OPTIONS = "aethersky:paste_options";
    String ATTR_PASTE_RESULT = "aethersky:paste_result";
    String ATTR_PASTE_WORLD = "aethersky:paste_world";
    String ATTR_FALLBACK_SCHEMATIC = "aethersky:fallback_schematic";
    String ATTR_FALLBACK_Y = "aethersky:fallback_y";
    String ATTR_FALLBACK_PASTE_OPTIONS = "aethersky:fallback_paste_options";
    String ATTR_BUNDLE_COST = "blueprint:cost";
    IslandMetaKey<String> KEY_BUNDLE_ID = IslandMetaKey.ofString(new NamespacedKey("aethersky", "blueprint_bundle"));

    CompletableFuture<OperationResult<Island>> createIsland(IslandCreateRequest request);

    default CompletableFuture<Island> createIsland(UUID ownerId, GameModeAddon gameMode, @Nullable String blueprintKey) {
        return unwrap(createIsland(IslandCreateRequest.of(ownerId, gameMode, blueprintKey)));
    }

    default CompletableFuture<Island> createIsland(
            UUID ownerId,
            GameModeAddon gameMode,
            @Nullable String blueprintKey,
            boolean adminBypass
    ) {
        IslandCreateRequest req = adminBypass
                ? IslandCreateRequest.admin(ownerId, gameMode, blueprintKey)
                : IslandCreateRequest.of(ownerId, gameMode, blueprintKey);
        return unwrap(createIsland(req));
    }

    CompletableFuture<OperationResult<Void>> resetIsland(IslandResetRequest request);

    default CompletableFuture<Void> resetIsland(Island island, @Nullable Player actor, @Nullable String blueprintKey) {
        return unwrap(resetIsland(IslandResetRequest.of(island, actor, blueprintKey)));
    }

    CompletableFuture<OperationResult<Void>> deleteIsland(Island island);

    CompletableFuture<OperationResult<Void>> hardDeleteIsland(Island island);

    CompletableFuture<Boolean> undeleteIsland(UUID islandId);

    CompletableFuture<Integer> purgeInactiveIslands(Duration inactivityThreshold);

    Collection<Island> softDeletedSnapshot();

    Optional<Island> findSoftDeleted(UUID islandId);

    static <T> CompletableFuture<T> unwrap(CompletableFuture<OperationResult<T>> future) {
        return future.thenApply(res -> {
            if (res == null || res.isFailure()) {
                throw new IslandOperationException(res != null
                        ? res
                        : OperationResult.fail(SkyErrorCodes.INTERNAL_ERROR));
            }
            return res.value();
        });
    }
}
