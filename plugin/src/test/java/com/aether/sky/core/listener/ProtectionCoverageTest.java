package com.aether.sky.core.listener;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.VisualService;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.config.ProtectionRulesConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.permission.TriStateBitSet;
import com.aether.sky.core.protection.ProtectionRuleRegistryImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Villager;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProtectionCoverageTest {

    @Test
    void worldBoundaryBlocksCrossIslandLiquidFlowAndPistonExtension() {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        IslandImpl islandA = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, UUID.randomUUID(), registry
        );
        spatial.index(islandA);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        ProtectionHelper helper = new ProtectionHelper(spatial, worlds, mock(MessageBundle.class), 1000L);
        WorldBoundaryListener boundary = new WorldBoundaryListener(helper);

        // Water inside island edge (319, 100, 256) flowing to buffer void (320, 100, 256) must be blocked
        Block insideBlock = mock(Block.class);
        when(insideBlock.getWorld()).thenReturn(world);
        when(insideBlock.getX()).thenReturn(319);
        when(insideBlock.getZ()).thenReturn(256);

        Block outsideBlock = mock(Block.class);
        when(outsideBlock.getWorld()).thenReturn(world);
        when(outsideBlock.getX()).thenReturn(320);
        when(outsideBlock.getZ()).thenReturn(256);

        BlockFromToEvent flowOut = new BlockFromToEvent(insideBlock, outsideBlock);
        boundary.onBlockFromTo(flowOut);
        assertTrue(flowOut.isCancelled());

        // Flow completely inside island must be allowed
        Block innerTarget = mock(Block.class);
        when(innerTarget.getWorld()).thenReturn(world);
        when(innerTarget.getX()).thenReturn(318);
        when(innerTarget.getZ()).thenReturn(256);
        BlockFromToEvent flowIn = new BlockFromToEvent(insideBlock, innerTarget);
        boundary.onBlockFromTo(flowIn);
        assertFalse(flowIn.isCancelled());

        // Piston on edge (319, 100, 256) pushing east into (320, 100, 256) must be blocked
        when(insideBlock.getRelative(BlockFace.EAST)).thenReturn(outsideBlock);
        BlockPistonExtendEvent pistonOut = new BlockPistonExtendEvent(insideBlock, List.of(insideBlock), BlockFace.EAST);
        boundary.onPistonExtend(pistonOut);
        assertTrue(pistonOut.isCancelled());
    }

    @Test
    void boundaryMachinesAndJoinedChestsCannotCrossWholeChunkBorders() {
        var spatial = new SpatialIslandIndex();
        spatial.index(new IslandImpl(UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, UUID.randomUUID(),
                new PermissionRegistryImpl()));
        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);
        var listener = new WorldBoundaryListener(new ProtectionHelper(spatial, worlds, mock(MessageBundle.class), 1000L));
        var event = mock(org.bukkit.event.block.BlockPlaceEvent.class);
        Block block = mock(Block.class);
        when(event.getBlockPlaced()).thenReturn(block);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(318);
        when(block.getZ()).thenReturn(257);
        when(block.getType()).thenReturn(Material.HOPPER);
        listener.onBoundaryMachinePlace(event);
        verify(block, never()).getBlockData();
        verify(event, never()).setCancelled(true);

        when(block.getX()).thenReturn(319);
        var directional = mock(org.bukkit.block.data.Directional.class);
        when(directional.getFacing()).thenReturn(BlockFace.EAST);
        when(block.getBlockData()).thenReturn(directional);
        for (Material material : List.of(Material.HOPPER, Material.DROPPER, Material.DISPENSER)) {
            when(block.getType()).thenReturn(material);
            listener.onBoundaryMachinePlace(event);
        }
        var crafter = mock(org.bukkit.block.data.type.Crafter.class);
        when(crafter.getOrientation()).thenReturn(org.bukkit.block.Orientation.EAST_UP);
        when(block.getBlockData()).thenReturn(crafter);
        when(block.getType()).thenReturn(Material.CRAFTER);
        listener.onBoundaryMachinePlace(event);

        var chest = mock(org.bukkit.block.data.type.Chest.class);
        when(chest.getFacing()).thenReturn(BlockFace.NORTH);
        when(chest.getType()).thenReturn(org.bukkit.block.data.type.Chest.Type.LEFT);
        when(block.getBlockData()).thenReturn(chest);
        for (Material material : List.of(Material.CHEST, Material.TRAPPED_CHEST)) {
            when(block.getType()).thenReturn(material);
            listener.onBoundaryMachinePlace(event);
        }
        when(chest.getType()).thenReturn(org.bukkit.block.data.type.Chest.Type.SINGLE);
        listener.onBoundaryMachinePlace(event);
        verify(event, times(6)).setCancelled(true);
    }

    @Test
    void entityProtectionClassifiesHostileEnemySeparateFromPassiveLivingEntity() {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        UUID owner = UUID.randomUUID();
        UUID visitorId = UUID.randomUUID();
        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, owner, registry
        );
        // Allow visitor to hit hostile mobs (e.g. MagmaCube implementing Enemy), deny passive mobs (Villager)
        int hostileId = registry.permissionId(BuiltInPermissions.DAMAGE_HOSTILE);
        int passiveId = registry.permissionId(BuiltInPermissions.DAMAGE_PASSIVE);
        island.setGuestOverrideBits(
                island.guestOverrideBits().with(hostileId, TriState.ALLOW).with(passiveId, TriState.DENY)
        );
        island.recompilePermissions(id -> null);
        spatial.index(island);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        Player visitor = mock(Player.class);
        when(visitor.getUniqueId()).thenReturn(visitorId);
        when(visitor.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(false);

        MagmaCube magmaCube = mock(MagmaCube.class);
        when(magmaCube.getWorld()).thenReturn(world);
        when(magmaCube.getLocation()).thenReturn(new Location(world, 261, 100, 261));

        Villager villager = mock(Villager.class);
        when(villager.getWorld()).thenReturn(world);
        when(villager.getLocation()).thenReturn(new Location(world, 262, 100, 261));

        ProtectionHelper helper = new ProtectionHelper(spatial, worlds, mock(MessageBundle.class), 1000L);
        EntityProtectionListener entityListener = new EntityProtectionListener(helper);

        var hitHostile = mock(org.bukkit.event.Cancellable.class);
        entityListener.handlePlayerDamageEntity(hitHostile, visitor, magmaCube);
        verify(hitHostile, never()).setCancelled(true);

        var hitPassive = mock(org.bukkit.event.Cancellable.class);
        entityListener.handlePlayerDamageEntity(hitPassive, visitor, villager);
        verify(hitPassive).setCancelled(true);
    }

    @Test
    void protectionRuleRegistryResolvesDefaultsAndOverridesInO1() {
        ProtectionRuleRegistryImpl rules = new ProtectionRuleRegistryImpl();

        assertEquals(BuiltInPermissions.LEVER, rules.resolveInteract(Material.LEVER));
        assertEquals(BuiltInPermissions.REDSTONE_COMPONENTS, rules.resolveInteract(Material.WAXED_COPPER_BULB));
        assertEquals(BuiltInPermissions.BED, rules.resolveInteract(Material.RED_BED));
        assertEquals(BuiltInPermissions.FLOWER_POT, rules.resolveInteract(Material.FLOWER_POT));
        assertEquals(BuiltInPermissions.CHEST, rules.resolveInteract(Material.CHEST));
        assertEquals(BuiltInPermissions.BEACON, rules.resolveInteract(Material.BEACON));
        assertEquals(BuiltInPermissions.BLOCK_BREAK, rules.resolveProjectileHit(Material.TNT));
        assertEquals(BuiltInPermissions.REDSTONE_COMPONENTS, rules.resolveProjectileHit(Material.TARGET));

        rules.registerInteractBlock(Material.BEACON, BuiltInPermissions.ADMIN_OVERRIDE);
        assertEquals(BuiltInPermissions.ADMIN_OVERRIDE, rules.resolveInteract(Material.BEACON));

        rules.unregisterInteractBlock(Material.BEACON);
        assertNotEquals(BuiltInPermissions.ADMIN_OVERRIDE, rules.resolveInteract(Material.BEACON));
    }

    @Test
    void offIslandInteractSettingAndClusterSyncBusPublishBehavior() {
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");
        Location voidLoc = new Location(world, 300, 100, 300);

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(false);

        AtomicBoolean allowOffIsland = new AtomicBoolean(false);
        ProtectionHelper helper = new ProtectionHelper(
                spatial, worlds, mock(MessageBundle.class), 1000L,
                new ProtectionRuleRegistryImpl(), allowOffIsland::get
        );

        assertFalse(helper.isAllowed(player, voidLoc, BuiltInPermissions.INTERACT_BLOCK));
        assertFalse(helper.isAllowed(player, voidLoc, BuiltInPermissions.BLOCK_BREAK));

        allowOffIsland.set(true);
        assertTrue(helper.isAllowed(player, voidLoc, BuiltInPermissions.INTERACT_BLOCK));
        assertFalse(helper.isAllowed(player, voidLoc, BuiltInPermissions.BLOCK_BREAK));

        List<ClusterSyncBus.SyncMessage> sent = new CopyOnWriteArrayList<>();
        ClusterSyncBus spyBus = new ClusterSyncBus() {
            @Override
            public String nodeId() {
                return "node-test";
            }

            @Override
            public boolean isDistributed() {
                return true;
            }

            @Override
            public CompletableFuture<Void> publish(SyncMessage message) {
                sent.add(message);
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public AutoCloseable subscribe(Consumer<SyncMessage> listener) {
                return () -> {
                };
            }
        };

        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.upsertTemplate(any())).thenReturn(CompletableFuture.completedFuture(null));
        var tplService = new PermissionTemplateServiceImpl(
                reg, spatial, storage, Runnable::run, spyBus, null, null, null
        );
        var created = tplService.createTemplate(
                "custom", "Custom",
                com.aether.sky.api.permission.TemplateScope.ROLE,
                com.aether.sky.api.permission.TemplateSource.PLAYER_CUSTOM,
                UUID.randomUUID(),
                java.util.Map.of(BuiltInPermissions.BLOCK_BREAK.key(), TriState.ALLOW)
        ).join();
        tplService.updateTemplate(created.id(), java.util.Map.of(BuiltInPermissions.REDSTONE.key(), TriState.ALLOW)).join();

        assertEquals(1, sent.size());
        assertEquals(ClusterSyncBus.SyncAction.TEMPLATE_UPDATED, sent.getFirst().action());
        assertEquals(created.id(), sent.getFirst().templateId());
    }

    @Test
    void protectionRuleRegistryAppliesYamlOverridesAndCleanlyResetsOnReload() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        ProtectionRuleRegistryImpl rules = new ProtectionRuleRegistryImpl();

        ProtectionRulesConfig cfg = new ProtectionRulesConfig(
                Map.of("BEACON", "admin-override", "LEVER", "none"),
                Map.of("TARGET", "none"),
                List.of("RED_BED"),
                List.of()
        );
        rules.applyConfigOverrides(cfg, reg, null);

        assertEquals(BuiltInPermissions.ADMIN_OVERRIDE, rules.resolveInteract(Material.BEACON));
        assertNull(rules.resolveInteract(Material.LEVER));
        assertNull(rules.resolveInteract(Material.RED_BED));
        assertNull(rules.resolveProjectileHit(Material.TARGET));

        // Reloading empty config must cleanly restore built-in fine-grained defaults
        rules.applyConfigOverrides(new ProtectionRulesConfig(Map.of(), Map.of(), List.of(), List.of()), reg, null);
        assertEquals(BuiltInPermissions.LEVER, rules.resolveInteract(Material.LEVER));
        assertEquals(BuiltInPermissions.BED, rules.resolveInteract(Material.RED_BED));
        assertEquals(BuiltInPermissions.REDSTONE_COMPONENTS, rules.resolveProjectileHit(Material.TARGET));
        assertEquals(BuiltInPermissions.BEACON, rules.resolveInteract(Material.BEACON));
    }

    @Test
    void hierarchicalPermissionsAndSettingsInheritFromParentWithChildOverrides() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID guest = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();

        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, owner, reg
        );
        island.membership().putRole(new IslandRole(roleId, "helper", 10, null));
        island.membership().putMember(new IslandMember(member, roleId, Instant.now()));

        // Role grants parent CONTAINER_OPEN = ALLOW, member overrides child CHEST = DENY
        int containerOpenId = reg.permissionId(BuiltInPermissions.CONTAINER_OPEN);
        int chestId = reg.permissionId(BuiltInPermissions.CHEST);
        island.roleOverrideBitsMap().put(roleId, TriStateBitSet.EMPTY.with(containerOpenId, TriState.ALLOW));
        island.memberOverrideBitsMap().put(member, TriStateBitSet.EMPTY.with(chestId, TriState.DENY));

        // Guest denies parent INTERACT_BLOCK = DENY, allows child DOOR = ALLOW
        int interactBlockId = reg.permissionId(BuiltInPermissions.INTERACT_BLOCK);
        int doorId = reg.permissionId(BuiltInPermissions.DOOR);
        island.setGuestOverrideBits(TriStateBitSet.EMPTY
                .with(interactBlockId, TriState.DENY)
                .with(doorId, TriState.ALLOW));

        // Settings deny EXPLOSION_BLOCK_DAMAGE, allow TNT_EXPLOSION specifically
        int expParentId = reg.settingId(BuiltInSettings.EXPLOSION_BLOCK_DAMAGE);
        int tntId = reg.settingId(BuiltInSettings.TNT_EXPLOSION);
        island.setSettingOverrideBits(TriStateBitSet.EMPTY
                .with(expParentId, TriState.DENY)
                .with(tntId, TriState.ALLOW));

        island.recompilePermissions(id -> null);

        // Member inherits BARREL from CONTAINER_OPEN, but CHEST is blocked by member override
        assertTrue(island.permissions().hasPermission(member, BuiltInPermissions.BARREL));
        assertFalse(island.permissions().hasPermission(member, BuiltInPermissions.CHEST));

        // Guest child override DOOR = ALLOW beats parent INTERACT_BLOCK = DENY; BED still denied
        assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.DOOR));
        assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.BED));

        // Settings hierarchy: TNT allowed, Creeper inherits DENY
        assertTrue(island.permissions().getSetting(BuiltInSettings.TNT_EXPLOSION));
        assertFalse(island.permissions().getSetting(BuiltInSettings.CREEPER_EXPLOSION));
    }

    @Test
    void environmentAndBoundaryListenersEnforceFineSettings() {
        assertEquals(BuiltInSettings.CREEPER_EXPLOSION,
                EnvironmentProtectionListener.classifyExplosionSetting(mock(Creeper.class)));
        assertEquals(BuiltInSettings.TNT_EXPLOSION,
                EnvironmentProtectionListener.classifyExplosionSetting(mock(TNTPrimed.class)));

        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, UUID.randomUUID(), reg
        );
        int waterFlowId = reg.settingId(BuiltInSettings.WATER_FLOW);
        int pistonUseId = reg.settingId(BuiltInSettings.PISTON_USE);
        island.setSettingOverrideBits(TriStateBitSet.EMPTY
                .with(waterFlowId, TriState.DENY)
                .with(pistonUseId, TriState.DENY));
        island.recompilePermissions(id -> null);
        spatial.index(island);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        Block srcWater = mock(Block.class);
        when(srcWater.getWorld()).thenReturn(world);
        when(srcWater.getX()).thenReturn(261);
        when(srcWater.getZ()).thenReturn(261);
        when(srcWater.getType()).thenReturn(Material.WATER);

        Block dstInside = mock(Block.class);
        when(dstInside.getWorld()).thenReturn(world);
        when(dstInside.getX()).thenReturn(262);
        when(dstInside.getZ()).thenReturn(261);

        ProtectionHelper helper = new ProtectionHelper(spatial, worlds, mock(MessageBundle.class), 1000L);
        WorldBoundaryListener boundary = new WorldBoundaryListener(helper);

        BlockFromToEvent intraWater = new BlockFromToEvent(srcWater, dstInside);
        boundary.onBlockFromTo(intraWater);
        assertTrue(intraWater.isCancelled());

        BlockPistonExtendEvent intraPiston = new BlockPistonExtendEvent(srcWater, List.of(), BlockFace.EAST);
        boundary.onPistonExtend(intraPiston);
        assertTrue(intraPiston.isCancelled());
    }

    @Test
    void explosionChecksEachConsecutiveChunkOnceAndFiltersDeniedBlocks() {
        World world = mock(World.class);
        var spatial = mock(com.aether.sky.api.island.SpatialIndex.class);
        var helper = mock(ProtectionHelper.class);
        when(helper.spatial()).thenReturn(spatial);
        Island denied = mock(Island.class);
        when(spatial.findIslandAtChunk(world, 16, 16)).thenReturn(denied);
        when(helper.isSettingAllowed(world, null, BuiltInSettings.BED_ANCHOR_EXPLOSION)).thenReturn(true);

        Block first = mock(Block.class);
        Block second = mock(Block.class);
        Block allowed = mock(Block.class);
        when(first.getWorld()).thenReturn(world);
        when(first.getX()).thenReturn(256);
        when(first.getZ()).thenReturn(256);
        when(second.getX()).thenReturn(257);
        when(second.getZ()).thenReturn(257);
        when(allowed.getX()).thenReturn(272);
        when(allowed.getZ()).thenReturn(256);
        var blocks = new java.util.ArrayList<>(List.of(first, second, allowed));
        var event = mock(org.bukkit.event.block.BlockExplodeEvent.class);
        when(event.getBlock()).thenReturn(first);
        when(event.blockList()).thenReturn(blocks);

        new EnvironmentProtectionListener(helper).onBlockExplode(event);

        assertEquals(List.of(allowed), blocks);
        verify(spatial).findIslandAtChunk(world, 16, 16);
        verify(spatial).findIslandAtChunk(world, 17, 16);
    }

    @Test
    void poseReusesTheSameChunkOnlyUntilTheWorldEpochChanges() {
        var spatial = mock(com.aether.sky.api.island.SpatialIndex.class);
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);
        when(spatial.worldGeometryEpoch("sky")).thenReturn(1);
        var listener = new MovementAndBorderListener(spatial, worlds, mock(VisualService.class),
                mock(MessageBundle.class));
        var engine = mock(com.aether.runtime.spatial.AsyncSpatialEngine.class);
        UUID player = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        listener.onAsyncPose(engine, new com.aether.runtime.spatial.PlayerPose(player, world, "sky",
                256, 100, 256, 0, 0, 0, 1));
        listener.onAsyncPose(engine, new com.aether.runtime.spatial.PlayerPose(player, world, "sky",
                257, 100, 257, 0, 0, 0, 2));
        verify(spatial).findIslandAtChunk("sky", 16, 16);

        when(spatial.worldGeometryEpoch("sky")).thenReturn(2);
        listener.onAsyncPose(engine, new com.aether.runtime.spatial.PlayerPose(player, world, "sky",
                258, 100, 258, 0, 0, 0, 3));
        verify(spatial, times(2)).findIslandAtChunk("sky", 16, 16);
    }

    @Test
    void restrictPlayerMovementBlocksLeavingIslandUnlessBypassed() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        UUID owner = UUID.randomUUID();
        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, owner, reg
        );
        spatial.index(island);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        VisualService visuals = mock(VisualService.class, RETURNS_DEEP_STUBS);
        AtomicBoolean restrict = new AtomicBoolean(true);
        MovementAndBorderListener listener = new MovementAndBorderListener(
                spatial, worlds, visuals, mock(MessageBundle.class), null,
                () -> new CoreConfig.ProtectionSection(false, -64, false, restrict.get(), false, 1500, BorderColor.BLUE, true, true, false, false, CoreConfig.SpawnRegion.DISABLED, Map.of(), CoreConfig.VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0, 0, CoreConfig.PersistentChunkProtection.DEFAULTS)
        );

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(owner);
        when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.BYPASS_PROTECTION)).thenReturn(false);

        Location inside = new Location(world, 266, 100, 266);
        Location outside = new Location(world, 336, 100, 336);

        assertTrue(listener.evaluatePosition(player, inside));
        var returned = java.util.concurrent.CompletableFuture.completedFuture(true);
        when(player.teleportAsync(inside)).thenReturn(returned);
        assertFalse(listener.evaluatePosition(player, outside));
        verify(player).teleportAsync(inside);

        restrict.set(false);
        assertTrue(listener.evaluatePosition(player, outside));
    }

    @Test
    void coreConfigsBindCleanlyAndLangBundlesCoverAllBuiltInFlags(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        CoreConfig coreCfg = manager.load(CoreConfig.class, tempDir.resolve("config.yml")).get();
        assertEquals(BorderColor.BLUE, coreCfg.protection().defaultBorderColor());
        assertEquals(1500, coreCfg.protection().portalCooldownMs());
        assertEquals(100, coreCfg.islandDefaults().defaultCenterY());
        assertEquals("member", coreCfg.islandDefaults().defaultMemberRoleName());
        assertEquals("roles/member", coreCfg.islandDefaults().defaultMemberPreset());
        assertEquals("co-owner", coreCfg.islandDefaults().defaultAdminRoleName());
        assertEquals("roles/co-owner", coreCfg.islandDefaults().defaultAdminPreset());
        assertEquals("roles/guest", coreCfg.islandDefaults().defaultGuestTemplate());
        assertEquals("settings/default", coreCfg.islandDefaults().defaultSettingTemplate());
        assertEquals("roles/coop", coreCfg.coop().defaultTemplate());
        assertEquals(60, coreCfg.coop().defaultDurationMinutes());
        assertTrue(coreCfg.coop().revokeOnOwnerOffline());
        assertFalse(coreCfg.coop().revokeOnAllMembersOffline());
        assertTrue(coreCfg.playerLifecycle().teleportOnRespawnToIsland());
        assertEquals(8, coreCfg.playerLifecycle().safeTeleportSearchRadiusY());

        // Verify packaged protection-rules.yml matches ProtectionRulesConfig schema with zero diagnostics warnings/errors (DEFECT-004)
        Path rulesPath = tempDir.resolve("settings/protection-rules.yml");
        try (var in = CoreConfig.class.getClassLoader().getResourceAsStream("settings/protection-rules.yml")) {
            assertNotNull(in, "Missing packaged protection-rules.yml resource");
            Files.createDirectories(rulesPath.getParent()); Files.copy(in, rulesPath);
        }
        var rulesHandle = manager.load(ProtectionRulesConfig.class, rulesPath);
        assertTrue(rulesHandle.lastDiagnostics().isEmpty(),
                "protection-rules.yml produced schema diagnostics: " + rulesHandle.lastDiagnostics());
        ProtectionRulesConfig rulesCfg = rulesHandle.get();
        assertNotNull(rulesCfg.interactBlocks());
        assertNotNull(rulesCfg.projectileHits());

        Path langDir = tempDir.resolve("lang");
        MessageBundle bundle = MessageBundle.builder(manager, langDir)
                .defaultLocale(Locale.US)
                .defaults(ResourceProvider.fromClassLoader(CoreConfig.class.getClassLoader()),
                        DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        for (IslandPermission perm : BuiltInPermissions.all()) {
            String key = "permissions." + perm.key().getKey();
            assertTrue(bundle.hasKey(Locale.US, key), "Missing en_US key: " + key);
            assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, key), "Missing zh_CN key: " + key);
        }
        for (IslandSetting setting : BuiltInSettings.all()) {
            String key = "settings." + setting.key().getKey();
            assertTrue(bundle.hasKey(Locale.US, key), "Missing en_US key: " + key);
            assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, key), "Missing zh_CN key: " + key);
        }
        for (var group : com.aether.sky.api.permission.BuiltInFlagGroups.all()) {
            assertTrue(bundle.hasKey(Locale.US, group.displayKey()), "Missing en_US group key: " + group.displayKey());
            assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, group.displayKey()), "Missing zh_CN group key: " + group.displayKey());
        }
        assertTrue(bundle.hasKey(Locale.US, "coop.revoked-team-offline"));
        assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, "coop.revoked-team-offline"));

        Map<String, Object> enRaw = new org.yaml.snakeyaml.Yaml().load(Files.readString(langDir.resolve("en_US.yml")));
        Map<String, Object> zhRaw = new org.yaml.snakeyaml.Yaml().load(Files.readString(langDir.resolve("zh_CN.yml")));
        assertEquals(flattenKeys("", enRaw), flattenKeys("", zhRaw), "Core en_US.yml and zh_CN.yml must have matching keys");
    }

    @SuppressWarnings("unchecked")
    private static Set<String> flattenKeys(String prefix, Map<String, Object> map) {
        Set<String> out = new HashSet<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> nested) {
                out.addAll(flattenKeys(path, (Map<String, Object>) nested));
            } else {
                out.add(path);
            }
        }
        return out;
    }

    @Test
    void safeBlockTripletAndBypassToggleWorkAsExpected() {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        IslandImpl islandA = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, UUID.randomUUID(), registry
        );
        spatial.index(islandA);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        AtomicBoolean requireToggle = new AtomicBoolean(false);
        MessageBundle msgBundle = mock(MessageBundle.class);
        ProtectionHelper helper = new ProtectionHelper(
                spatial, worlds, msgBundle, 1000L,
                new ProtectionRuleRegistryImpl(), () -> false, requireToggle::get
        );

        // Safe block triplet hazard checks
        assertTrue(com.aether.sky.core.world.TeleportServiceImpl.isSafeBlockTriplet(
                Material.GRASS_BLOCK, true, Material.AIR, false, Material.AIR, false));
        assertFalse(com.aether.sky.core.world.TeleportServiceImpl.isSafeBlockTriplet(
                Material.MAGMA_BLOCK, true, Material.AIR, false, Material.AIR, false));
        assertFalse(com.aether.sky.core.world.TeleportServiceImpl.isSafeBlockTriplet(
                Material.STONE, true, Material.LAVA, false, Material.AIR, false));
        assertFalse(com.aether.sky.core.world.TeleportServiceImpl.isSafeBlockTriplet(
                Material.STONE, true, Material.SWEET_BERRY_BUSH, false, Material.AIR, false));

        // Toggleable bypass & why diagnostics
        Player admin = mock(Player.class);
        UUID adminId = UUID.randomUUID();
        when(admin.getUniqueId()).thenReturn(adminId);
        when(admin.hasPermission(ProtectionHelper.BYPASS_PERMISSION)).thenReturn(true);

        assertTrue(helper.hasEffectiveBypass(admin));
        assertFalse(helper.toggleBypass(admin));
        assertFalse(helper.hasEffectiveBypass(admin));
        assertTrue(helper.toggleBypass(admin));
        assertTrue(helper.hasEffectiveBypass(admin));

        requireToggle.set(true);
        helper.clearPlayerSession(adminId);
        assertFalse(helper.hasEffectiveBypass(admin));
        assertTrue(helper.toggleBypass(admin));
        assertTrue(helper.hasEffectiveBypass(admin));

        assertTrue(helper.toggleDiagnostic(admin));
        assertTrue(helper.isAllowed(admin, new Location(world, 500, 100, 500), BuiltInPermissions.BLOCK_BREAK));
        verify(msgBundle, atLeastOnce()).send(eq(admin), eq("admin.why-result"), any(), any(), any(), any());
    }
}
