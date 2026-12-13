package com.aether.sky.addon.advancements;

import com.aether.advancement.storage.AdvancementStorage.Owner;
import com.aether.advancement.storage.AdvancementStorage.Progress;
import com.aether.advancement.storage.RewardClaimService;
import com.aether.advancement.storage.SqlAdvancementStorage;
import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.IslandMetaContainer;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.trigger.scope.ScopeType;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SkyIslandScopeProviderTest {

    @Test
    void usesRawUuidScopeKeysExcludesRealCoopAndNonActiveIslandsAndEnforcesTeamPolicy(@TempDir Path dir) throws Exception {
        var owner = UUID.randomUUID();
        var member = UUID.randomUUID();
        var trustedBankMember = UUID.randomUUID();
        var coop = UUID.randomUUID();
        var outsider = UUID.randomUUID();

        var island = stubIsland(owner, "Sky Haven", IslandStatus.ACTIVE, 1_000L,
                Map.of(member, 1_100L, trustedBankMember, 1_200L), null);
        var destination = stubIsland(UUID.randomUUID(), null, IslandStatus.ACTIVE, 2_000L,
                Map.of(member, 2_500L), null);
        var deletedIsland = stubIsland(outsider, "Ghost Island", IslandStatus.DELETED, 500L, Map.of(), null);

        // Simulate SpatialIndex returning island even for a Coop player (isMember(coop) == false!)
        when(island.island.membership().isActiveCoop(coop)).thenReturn(true);
        var byMember = new HashMap<UUID, Island>(Map.of(
                owner, island.island,
                member, island.island,
                trustedBankMember, island.island,
                coop, island.island,
                outsider, deletedIsland.island
        ));
        var byId = Map.of(
                island.id, island.island,
                destination.id, destination.island,
                deletedIsland.id, deletedIsland.island
        );
        var index = mock(SpatialIndex.class);
        when(index.getIslandByMember(any())).thenAnswer(inv -> Optional.ofNullable(byMember.get(inv.getArgument(0))));
        when(index.getIslandById(any())).thenAnswer(inv -> Optional.ofNullable(byId.get(inv.getArgument(0))));

        var bankFlag = mock(IslandPermission.class);
        when(island.island.permissions().hasPermission(trustedBankMember, bankFlag)).thenReturn(true);
        var permissions = mock(PermissionRegistry.class);
        when(permissions.getPermission(SkyTeamAdvancementPolicy.BANK_SPEND)).thenReturn(Optional.of(bankFlag));

        var online = new HashSet<>(Set.of(owner, coop));
        var provider = new SkyIslandScopeProvider(index, online::contains, id -> id.equals(destination.island.owner()) ? "DestOwner" : null);
        var policy = new SkyTeamAdvancementPolicy(provider, permissions);

        assertEquals(ScopeType.ISLAND, provider.scopeType());
        assertEquals(ScopeType.ISLAND, policy.scopeType());

        // Raw UUID scope keys (zero UUID.toString()!)
        Object resolvedOwnerKey = provider.resolveScopeKey(owner);
        assertInstanceOf(UUID.class, resolvedOwnerKey);
        assertEquals(island.id, resolvedOwnerKey);
        assertEquals(island.id, provider.resolveScopeKey(member));

        // Real Coop exclusion & non-ACTIVE island rejection
        assertNull(provider.resolveScopeKey(coop));
        assertNull(provider.resolveScopeKey(outsider));

        // onlineMembers supports raw UUID and String fallback, excludes coop & non-ACTIVE
        assertEquals(Set.of(owner), Set.copyOf(provider.onlineMembers(island.id)));
        assertEquals(Set.of(owner), Set.copyOf(provider.onlineMembers(island.id.toString())));
        assertTrue(provider.onlineMembers(deletedIsland.id).isEmpty());
        assertTrue(provider.onlineMembers("not-a-uuid").isEmpty());

        // displayName prefers island name -> owner name -> UUID fallback
        assertEquals("Sky Haven", provider.displayName(island.id));
        assertEquals("DestOwner", provider.displayName(destination.id));
        assertEquals(deletedIsland.id.toString(), provider.displayName(deletedIsland.id));

        // TeamAdvancementPolicy: canClaimTeamReward
        assertTrue(policy.canClaimTeamReward(owner, island.id));
        assertFalse(policy.canClaimTeamReward(member, island.id));
        assertTrue(policy.canClaimTeamReward(trustedBankMember, island.id));
        assertFalse(policy.canClaimTeamReward(coop, island.id));
        assertFalse(policy.canClaimTeamReward(outsider, deletedIsland.id));
        assertFalse(policy.canClaimTeamReward(owner, destination.id));

        // TeamAdvancementPolicy: canContribute
        assertTrue(policy.canContribute(owner, island.id));
        assertTrue(policy.canContribute(member, island.id));
        assertTrue(policy.canContribute(trustedBankMember, island.id));
        assertFalse(policy.canContribute(coop, island.id));
        assertFalse(policy.canContribute(outsider, island.id));
        assertFalse(policy.canContribute(outsider, deletedIsland.id));
        assertFalse(policy.canContribute(member, destination.id));

        // TeamAdvancementPolicy: memberJoinedAtMs
        assertEquals(1_000L, policy.memberJoinedAtMs(island.id, owner));
        assertEquals(1_100L, policy.memberJoinedAtMs(island.id, member));
        assertEquals(0L, policy.memberJoinedAtMs(island.id, coop));
        assertEquals(0L, policy.memberJoinedAtMs(deletedIsland.id, outsider));

        // TeamAdvancementPolicy: onlineRatio exact fraction (owner + member + trustedBankMember = 3 formal members)
        assertEquals(1.0 / 3.0, policy.onlineRatio(island.id), 1e-9);
        online.add(member);
        assertEquals(2.0 / 3.0, policy.onlineRatio(island.id), 1e-9);
        online.add(trustedBankMember);
        assertEquals(1.0, policy.onlineRatio(island.id), 1e-9);
        online.clear();
        assertEquals(0.0, policy.onlineRatio(island.id), 1e-9);
        assertEquals(0.0, policy.onlineRatio(deletedIsland.id), 1e-9);
        assertEquals(0.0, policy.onlineRatio(UUID.randomUUID()), 1e-9);

        // Storage integration with raw UUID Owner keys & lifetime claims
        try (var db = AetherDatabase.builder(dir, DatabaseConfig.sqlite("teams.db", "")).build()) {
            db.initialize();
            try (var repo = new SqlAdvancementStorage(db)) {
                var teamA = new Owner(ScopeType.ISLAND, island.id);
                String node = "as_advancements:build_together";
                repo.update(teamA, node, _ -> new Progress(List.of(2d), 1_300L, owner, 1));
                var claim = RewardClaimService.key(member, teamA, node, false);
                assertTrue(repo.reserve(claim, member, island.id, "direct", 1_400L));

                byMember.put(member, destination.island);
                assertEquals(destination.id, provider.resolveScopeKey(member));
                assertEquals(2_500L, policy.memberJoinedAtMs(destination.id, member));
                assertFalse(repo.reserve(claim, member, destination.id, "direct", 2_600L));

                repo.reset(teamA);
                assertNull(repo.progress(teamA, node));
                assertTrue(repo.claimed(claim));
            }
        }

        // Transferred ownership honors IslandMembership.OWNER_JOINED_AT
        var nextOwner = UUID.randomUUID();
        var transferred = stubIsland(nextOwner, "Transferred", IslandStatus.ACTIVE, 1_000L, Map.of(), nextOwner + "/4500");
        assertEquals(4_500L, IslandMembership.joinedAtMs(transferred.island, nextOwner));
        var mismatched = stubIsland(owner, "Mismatched", IslandStatus.ACTIVE, 1_000L, Map.of(), nextOwner + "/4500");
        assertEquals(0L, IslandMembership.joinedAtMs(mismatched.island, owner));
    }

    private record Stub(UUID id, Island island) {}

    private static Stub stubIsland(
            UUID owner,
            String name,
            IslandStatus status,
            long createdAt,
            Map<UUID, Long> members,
            String ownerJoinedStamp
    ) {
        UUID id = UUID.randomUUID();
        var island = mock(Island.class);
        var identity = mock(IslandIdentity.class);
        var membership = mock(IslandMembership.class);
        var meta = mock(IslandMetaContainer.class);
        var perms = mock(IslandPermissionView.class);
        var memberMap = new HashMap<UUID, IslandMember>();
        members.forEach((uid, at) -> memberMap.put(uid, new IslandMember(uid, null, Instant.ofEpochMilli(at))));
        when(identity.id()).thenReturn(id);
        when(identity.name()).thenReturn(name);
        when(identity.status()).thenReturn(status);
        when(identity.createdAt()).thenReturn(Instant.ofEpochMilli(createdAt));
        when(membership.owner()).thenReturn(owner);
        when(membership.members()).thenReturn(memberMap.values());
        when(membership.member(any())).thenAnswer(inv -> Optional.ofNullable(memberMap.get(inv.getArgument(0))));
        when(membership.isOwner(any())).thenAnswer(inv -> owner.equals(inv.getArgument(0)));
        when(membership.isMember(any())).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            return owner.equals(uid) || memberMap.containsKey(uid);
        });
        when(meta.get(IslandMembership.OWNER_JOINED_AT)).thenReturn(Optional.ofNullable(ownerJoinedStamp));
        when(island.id()).thenReturn(id);
        when(island.owner()).thenReturn(owner);
        when(island.identity()).thenReturn(identity);
        when(island.membership()).thenReturn(membership);
        when(island.meta()).thenReturn(meta);
        when(island.permissions()).thenReturn(perms);
        return new Stub(id, island);
    }
}
