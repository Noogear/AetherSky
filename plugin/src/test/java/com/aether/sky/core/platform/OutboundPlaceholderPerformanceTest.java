package com.aether.sky.core.platform;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboundPlaceholderPerformanceTest {

    @Test
    void explicitGameModePrefixDoesNotPolluteDefaultOutboundCache() {
        UUID playerId = UUID.randomUUID();
        Island classicIsland = mockIsland(UUID.randomUUID(), playerId, "classic", "ClassicHome");
        Island acidIsland = mockIsland(UUID.randomUUID(), playerId, "acid", "AcidHome");

        IslandContextResolver resolver = (IslandContextResolver) Proxy.newProxyInstance(
                IslandContextResolver.class.getClassLoader(),
                new Class<?>[]{IslandContextResolver.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "resolveForPlayer", "resolveForOffline" -> {
                        String mode = args.length >= 2 ? (String) args[1] : null;
                        if ("acid".equals(mode)) {
                            yield Optional.of(acidIsland);
                        }
                        yield Optional.of(classicIsland);
                    }
                    default -> Optional.empty();
                }
        );

        PlaceholderRegistryImpl registry = new PlaceholderRegistryImpl("1.0", resolver);
        registry.bridge().setOutboundCacheTtlMs(10_000L);
        registry.setRootFallback((p, isl, key) -> "island_name".equals(key) && isl != null ? isl.identity().name() : null);
        registry.register("stat", "test", (p, isl, sub) -> isl != null ? isl.gameModeId() + ":" + sub : "none");

        OfflinePlayer offline = mockOfflinePlayer(playerId);

        // Query default mode first, then explicit acid mode, then default again: must NEVER cross-contaminate!
        assertEquals("ClassicHome", registry.resolve(offline, "island_name"));
        assertEquals("AcidHome", registry.resolve(offline, "gm_acid_island_name"));
        assertEquals("ClassicHome", registry.resolve(offline, "island_name"));

        // Same check in reverse order for addon namespace
        assertEquals("acid:level", registry.resolve(offline, "gm_acid_stat_level"));
        assertEquals("classic:level", registry.resolve(offline, "stat_level"));
        assertEquals("acid:level", registry.resolve(offline, "gm_acid_stat_level"));
    }

    @Test
    void spatialIndexTracksActiveCountAndPresenceVisitorsInO1() {
        SpatialIslandIndex index = new SpatialIslandIndex();
        UUID owner = UUID.randomUUID();
        UUID visitor1 = UUID.randomUUID();
        UUID visitor2 = UUID.randomUUID();

        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                1L, "world_sky", 0, 0, 256, 64, 256, 32, 8, 24, owner, new PermissionRegistryImpl()
        );
        index.index(island);

        assertEquals(1, index.activeIslandCount());
        index.updatePlayerPresence(owner, island.id());
        index.updatePlayerPresence(visitor1, island.id());
        index.updatePlayerPresence(visitor2, island.id());

        assertTrue(index.getCurrentIslandOf(visitor1).isPresent());
        assertEquals(island.id(), index.getCurrentIslandOf(visitor1).get().id());
        assertEquals(2, index.countVisitorsOnIsland(island)); // owner is trusted, 2 visitors

        index.updatePlayerPresence(visitor1, null);
        assertEquals(1, index.countVisitorsOnIsland(island));

        island.identity().setStatus(IslandStatus.DELETING);
        index.syncActiveStatus(island);
        assertEquals(0, index.activeIslandCount());

        index.unindex(island);
        assertTrue(index.getCurrentIslandOf(visitor2).isEmpty());
        assertEquals(0, index.countVisitorsOnIsland(island));
    }

    private static OfflinePlayer mockOfflinePlayer(UUID id) {
        return (OfflinePlayer) Proxy.newProxyInstance(
                OfflinePlayer.class.getClassLoader(),
                new Class<?>[]{OfflinePlayer.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getPlayer" -> null;
                    case "getName" -> "Tester";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> id.hashCode();
                    default -> null;
                }
        );
    }

    private static Island mockIsland(UUID islandId, UUID ownerId, String gameModeId, String name) {
        IslandImpl impl = new IslandImpl(
                islandId, gameModeId, Instant.now(), IslandStatus.ACTIVE,
                1L, "world_" + gameModeId, 0, 0, 256, 64, 256, 32, 8, 24, ownerId, new PermissionRegistryImpl()
        );
        impl.identity().setName(name);
        return impl;
    }
}
