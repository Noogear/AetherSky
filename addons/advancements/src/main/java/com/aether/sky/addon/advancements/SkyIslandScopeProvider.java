package com.aether.sky.addon.advancements;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.trigger.scope.ScopeProvider;
import com.aether.trigger.scope.ScopeType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * {@link ScopeType#ISLAND} scope provider using canonical {@link UUID} island keys while strictly
 * excluding Coop and non-{@link IslandStatus#ACTIVE} islands.
 */
final class SkyIslandScopeProvider implements ScopeProvider {

    private final SpatialIndex islands;
    private final Predicate<UUID> online;
    private final @Nullable Function<UUID, @Nullable String> ownerNames;

    SkyIslandScopeProvider(SpatialIndex islands, Predicate<UUID> online) {
        this(islands, online, null);
    }

    SkyIslandScopeProvider(
            SpatialIndex islands,
            Predicate<UUID> online,
            @Nullable Function<UUID, @Nullable String> ownerNames
    ) {
        this.islands = Objects.requireNonNull(islands, "islands");
        this.online = Objects.requireNonNull(online, "online");
        this.ownerNames = ownerNames;
    }

    @Override
    public ScopeType scopeType() {
        return ScopeType.ISLAND;
    }

    @Nullable Island memberIsland(UUID player) {
        return islands.getIslandByMember(player)
                .filter(island -> eligibleIsland(island) && island.membership().isMember(player))
                .orElse(null);
    }

    @Nullable Island activeIsland(@Nullable Object scopeKey) {
        UUID id = parseIslandId(scopeKey);
        if (id == null) return null;
        return islands.getIslandById(id)
                .filter(SkyIslandScopeProvider::eligibleIsland)
                .orElse(null);
    }

    @Override
    public @Nullable Object resolveScopeKey(UUID playerId) {
        var island = memberIsland(playerId);
        return island == null ? null : island.id();
    }

    @Override
    public Collection<UUID> onlineMembers(Object scopeKey) {
        var island = activeIsland(scopeKey);
        if (island == null) return List.of();
        var onlineMembers = new ArrayList<UUID>();
        UUID owner = island.owner();
        if (online.test(owner)) onlineMembers.add(owner);
        for (var member : island.membership().members()) {
            UUID memberId = member.playerId();
            if (!memberId.equals(owner) && online.test(memberId)) {
                onlineMembers.add(memberId);
            }
        }
        return List.copyOf(onlineMembers);
    }

    int onlineMemberCount(Island island) {
        int count = 0;
        UUID owner = island.owner();
        if (online.test(owner)) count++;
        for (var member : island.membership().members()) {
            UUID memberId = member.playerId();
            if (!memberId.equals(owner) && online.test(memberId)) {
                count++;
            }
        }
        return count;
    }

    @Override
    public String displayName(Object scopeKey) {
        var island = activeIsland(scopeKey);
        if (island != null) {
            String name = island.identity().name();
            if (name != null && !name.isBlank()) return name;
            if (ownerNames != null) {
                String ownerName = ownerNames.apply(island.owner());
                if (ownerName != null && !ownerName.isBlank()) return ownerName;
            }
            return island.id().toString();
        }
        return scopeKey.toString();
    }

    static int formalMemberCount(Island island) {
        int count = 1;
        UUID owner = island.owner();
        for (var member : island.membership().members()) {
            if (!member.playerId().equals(owner)) {
                count++;
            }
        }
        return count;
    }

    static boolean eligibleIsland(Island island) {
        return island.identity().status() == IslandStatus.ACTIVE;
    }

    static @Nullable UUID parseIslandId(@Nullable Object scopeKey) {
        if (scopeKey instanceof UUID uuid) return uuid;
        if (scopeKey instanceof String raw) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) return null;
            try {
                return UUID.fromString(trimmed);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        return null;
    }
}
