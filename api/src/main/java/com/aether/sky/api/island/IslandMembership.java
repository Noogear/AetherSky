package com.aether.sky.api.island;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Ownership, roles, member roster, and ban list for an island.
 */
public interface IslandMembership {

    UUID owner();

    Collection<IslandMember> members();

    Optional<IslandMember> member(UUID playerId);

    Collection<IslandRole> roles();

    Optional<IslandRole> role(UUID roleId);

    Optional<IslandRole> roleByName(String name);

    Set<UUID> banned();

    default boolean isOwner(UUID playerId) {
        return owner().equals(playerId);
    }

    default boolean isMember(UUID playerId) {
        return isOwner(playerId) || member(playerId).isPresent();
    }

    default boolean isBanned(UUID playerId) {
        return banned().contains(playerId);
    }

    default Collection<IslandCoop> coops() {
        return List.of();
    }

    default Optional<IslandCoop> coop(UUID playerId) {
        return Optional.empty();
    }

    default boolean isActiveCoop(UUID playerId) {
        return coop(playerId).filter(c -> !c.isExpired(Instant.now())).isPresent();
    }

    default boolean isTrusted(UUID playerId) {
        return isMember(playerId) || isActiveCoop(playerId);
    }
}
