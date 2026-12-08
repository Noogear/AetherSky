package com.aether.sky.hook.compat;

import com.aether.config.paper.MessageBundle;
import com.aether.protection.ProtectionAction;
import com.aether.protection.ProtectionProbeEvent;
import com.aether.protection.ProviderDecision;
import com.aether.protection.RegionIdentity;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.listener.ProtectionHelper;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AetherSkyProtectionProviderTest {

    private static final class TestBreakProbe extends BlockBreakEvent implements ProtectionProbeEvent {
        TestBreakProbe(Block block, Player player) {
            super(block, player);
        }

        @Override
        public ProtectionAction protectionAction() {
            return ProtectionAction.BREAK;
        }
    }

    @Test
    void providerHandlesOnlineOfflineAndRegionIdentity() {
        World islandWorld = mock(World.class);
        when(islandWorld.getName()).thenReturn("skyblock");
        World normalWorld = mock(World.class);
        when(normalWorld.getName()).thenReturn("world");

        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("skyblock")).thenReturn(true);
        when(worlds.isIslandWorld("world")).thenReturn(false);

        UUID islandId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();

        Island island = mock(Island.class);
        IslandPermissionView permView = mock(IslandPermissionView.class);
        com.aether.sky.api.island.IslandMembership membership = mock(com.aether.sky.api.island.IslandMembership.class);
        when(island.id()).thenReturn(islandId);
        when(island.permissions()).thenReturn(permView);
        when(island.membership()).thenReturn(membership);
        when(permView.hasPermission(ownerId, BuiltInPermissions.BLOCK_BREAK)).thenReturn(true);
        when(permView.hasPermission(strangerId, BuiltInPermissions.BLOCK_BREAK)).thenReturn(false);
        when(permView.hasPermission(ownerId, BuiltInPermissions.BLOCK_PLACE)).thenReturn(true);
        when(permView.hasPermission(strangerId, BuiltInPermissions.BLOCK_PLACE)).thenReturn(false);
        UUID bannedId = UUID.randomUUID();
        when(membership.isBanned(strangerId)).thenReturn(false);
        when(membership.isBanned(bannedId)).thenReturn(true);

        Location islandLoc = new Location(islandWorld, 10, 100, 10);
        Location normalLoc = new Location(normalWorld, 10, 100, 10);

        SpatialIndex spatial = mock(SpatialIndex.class);
        when(spatial.getIslandAt(islandLoc)).thenReturn(Optional.of(island));

        ProtectionHelper helper = new ProtectionHelper(
                spatial, worlds, MessageBundle.inMemory(Map.of()), 0L);
        AetherSkyProtectionProvider provider = new AetherSkyProtectionProvider(helper, worlds, spatial);

        Player owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(ownerId);
        when(owner.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(false);

        Player stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(strangerId);
        when(stranger.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(false);

        // Non-island world returns ABSTAIN and null region
        assertEquals(ProviderDecision.ABSTAIN, provider.check(ProtectionAction.BREAK, owner, normalLoc));
        assertEquals(ProviderDecision.ABSTAIN, provider.checkOffline(ProtectionAction.BREAK, ownerId, normalLoc));
        assertNull(provider.resolveRegion(normalLoc));

        // Island world online + offline evaluation
        assertEquals(ProviderDecision.ALLOW, provider.check(ProtectionAction.BREAK, owner, islandLoc));
        assertEquals(ProviderDecision.DENY, provider.check(ProtectionAction.BREAK, stranger, islandLoc));
        assertEquals(ProviderDecision.ALLOW, provider.checkOffline(ProtectionAction.BREAK, ownerId, islandLoc));
        assertEquals(ProviderDecision.DENY, provider.checkOffline(ProtectionAction.BREAK, strangerId, islandLoc));

        // Shop permissions: CREATE_SHOP requires build, TRADE_SHOP allows non-banned visitors and denies banned players
        assertEquals(ProviderDecision.ALLOW, provider.check(ProtectionAction.CREATE_SHOP, owner, islandLoc));
        assertEquals(ProviderDecision.DENY, provider.check(ProtectionAction.CREATE_SHOP, stranger, islandLoc));
        assertEquals(ProviderDecision.ALLOW, provider.check(ProtectionAction.TRADE_SHOP, stranger, islandLoc));
        assertEquals(ProviderDecision.DENY, provider.checkOffline(ProtectionAction.TRADE_SHOP, bannedId, islandLoc));

        // Region identity
        RegionIdentity region = provider.resolveRegion(islandLoc);
        assertNotNull(region);
        assertEquals("AetherSky", region.provider());
        assertEquals(islandId.toString(), region.id());
    }

    @Test
    void probeEventCancelsSilentlyWithoutFeedback() {
        World islandWorld = mock(World.class);
        when(islandWorld.getName()).thenReturn("skyblock");
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("skyblock")).thenReturn(true);

        UUID strangerId = UUID.randomUUID();
        Player stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(strangerId);
        when(stranger.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(false);

        Location loc = new Location(islandWorld, 5, 100, 5);
        Block block = mock(Block.class);
        when(block.getLocation()).thenReturn(loc);

        Island island = mock(Island.class);
        IslandPermissionView permView = mock(IslandPermissionView.class);
        when(island.permissions()).thenReturn(permView);
        when(permView.hasPermission(strangerId, BuiltInPermissions.BLOCK_BREAK)).thenReturn(false);

        SpatialIndex spatial = mock(SpatialIndex.class);
        when(spatial.getIslandAt(loc)).thenReturn(Optional.of(island));

        ProtectionHelper helper = new ProtectionHelper(
                spatial, worlds, MessageBundle.inMemory(Map.of("protection.denied", "Denied!")), 0L);

        TestBreakProbe probe = new TestBreakProbe(block, stranger);
        helper.checkPlayerAction(probe, stranger, loc, BuiltInPermissions.BLOCK_BREAK);

        assertTrue(probe.isCancelled());
        verify(stranger, never()).sendMessage(any(net.kyori.adventure.text.Component.class));
    }
}
