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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboundPlaceholderPerformanceTest {

    @Test
    void globalRoutesSkipIslandLookupAndGroupInvalidationOnlyRefreshesOneIsland() {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID neighbor = UUID.randomUUID();
        Island first = mockIsland(UUID.randomUUID(), owner, "skyblock", "First");
        Island second = mockIsland(UUID.randomUUID(), neighbor, "skyblock", "Second");
        var islandReads = new java.util.concurrent.atomic.AtomicInteger();
        var evaluations = new java.util.concurrent.atomic.AtomicInteger();
        IslandContextResolver resolver = org.mockito.Mockito.mock(IslandContextResolver.class);
        org.mockito.Mockito.when(resolver.resolveForOffline(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            islandReads.incrementAndGet();
            return Optional.of(neighbor.equals(call.getArgument(0)) ? second : first);
        });

        var hub = com.aether.text.placeholder.registry.AetherPlaceholderHub.createLocal();
        var expansion = hub.register(this, "aethersky", "Aether", "1", false);
        var keys = new com.aether.sky.api.placeholder.SkyContextKeys(resolver, null, ignored -> java.util.Locale.US);
        var registry = new PlaceholderRegistryImpl(expansion, keys);
        registry.module("stat", "addon")
                .global("total", com.aether.text.placeholder.registry.CachePolicy.none(), c -> "2")
                .scoped("island_name", keys.ISLAND_ID, com.aether.text.placeholder.registry.CachePolicy.group(10_000), c -> {
                    evaluations.incrementAndGet();
                    return c.get(keys.ISLAND).identity().name();
                }).register();

        assertEquals("2", registry.resolve(mockOfflinePlayer(owner), "stat_total"));
        assertEquals(0, islandReads.get());
        assertEquals("First", registry.resolve(mockOfflinePlayer(owner), "stat_island_name"));
        assertEquals("First", registry.resolve(mockOfflinePlayer(member), "stat_island_name"));
        assertEquals("Second", registry.resolve(mockOfflinePlayer(neighbor), "stat_island_name"));
        assertEquals(2, evaluations.get());
        registry.invalidateIsland(first.id(), "stat");
        assertEquals("First", registry.resolve(mockOfflinePlayer(member), "stat_island_name"));
        assertEquals("Second", registry.resolve(mockOfflinePlayer(neighbor), "stat_island_name"));
        assertEquals(3, evaluations.get());

        assertEquals(1, registry.unregisterAll("addon"));
        assertNull(registry.resolve(mockOfflinePlayer(owner), "stat_island_name"));
        assertTrue(expansion.documents().isEmpty());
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
