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
import org.bukkit.event.player.PlayerMoveEvent;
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
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, UUID.randomUUID(), registry
        );
        spatial.index(islandA);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        ProtectionHelper helper = new ProtectionHelper(spatial, worlds, mock(MessageBundle.class), 1000L);
        WorldBoundaryListener boundary = new WorldBoundaryListener(helper);

        // Water inside island edge (64, 100, 0) flowing to buffer void (65, 100, 0) must be blocked
        Block insideBlock = mock(Block.class);
        when(insideBlock.getWorld()).thenReturn(world);
        when(insideBlock.getLocation()).thenReturn(new Location(world, 64, 100, 0));

        Block outsideBlock = mock(Block.class);
        when(outsideBlock.getWorld()).thenReturn(world);
        when(outsideBlock.getLocation()).thenReturn(new Location(world, 65, 100, 0));

        BlockFromToEvent flowOut = new BlockFromToEvent(insideBlock, outsideBlock);
        boundary.onBlockFromTo(flowOut);
        assertTrue(flowOut.isCancelled());

        // Flow completely inside island must be allowed
        Block innerTarget = mock(Block.class);
        when(innerTarget.getWorld()).thenReturn(world);
        when(innerTarget.getLocation()).thenReturn(new Location(world, 63, 100, 0));
        BlockFromToEvent flowIn = new BlockFromToEvent(insideBlock, innerTarget);
        boundary.onBlockFromTo(flowIn);
        assertFalse(flowIn.isCancelled());

        // Piston on edge (64, 100, 0) pushing east into (65, 100, 0) must be blocked
        when(insideBlock.getRelative(BlockFace.EAST)).thenReturn(outsideBlock);
        BlockPistonExtendEvent pistonOut = new BlockPistonExtendEvent(insideBlock, List.of(insideBlock), BlockFace.EAST);
        boundary.onPistonExtend(pistonOut);
        assertTrue(pistonOut.isCancelled());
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
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, owner, registry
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
        when(magmaCube.getLocation()).thenReturn(new Location(world, 5, 100, 5));

        Villager villager = mock(Villager.class);
        when(villager.getWorld()).thenReturn(world);
        when(villager.getLocation()).thenReturn(new Location(world, 6, 100, 5));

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
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, owner, reg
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
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, UUID.randomUUID(), reg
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
        when(srcWater.getLocation()).thenReturn(new Location(world, 5, 100, 5));
        when(srcWater.getType()).thenReturn(Material.WATER);

        Block dstInside = mock(Block.class);
        when(dstInside.getWorld()).thenReturn(world);
        when(dstInside.getLocation()).thenReturn(new Location(world, 6, 100, 5));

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
    void restrictPlayerMovementBlocksLeavingIslandUnlessBypassed() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        UUID owner = UUID.randomUUID();
        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, owner, reg
        );
        spatial.index(island);

        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");

        VisualService visuals = mock(VisualService.class, RETURNS_DEEP_STUBS);
        AtomicBoolean restrict = new AtomicBoolean(true);
        MovementAndBorderListener listener = new MovementAndBorderListener(
                spatial, worlds, visuals, mock(MessageBundle.class), null,
                () -> new CoreConfig.ProtectionSection(false, -64, false, restrict.get(), false, 1500, BorderColor.BLUE, true, true, false, false, CoreConfig.SpawnRegion.DISABLED, Map.of(), CoreConfig.VoidRescueMode.CURRENT_OR_OWN, false, 0.0, 0, 0)
        );

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(owner);
        when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.BYPASS_PROTECTION)).thenReturn(false);

        Location inside = new Location(world, 10, 100, 10);
        Location outside = new Location(world, 80, 100, 80);

        PlayerMoveEvent enterMove = new PlayerMoveEvent(player, outside, inside);
        listener.onMove(enterMove);
        assertFalse(enterMove.isCancelled());

        PlayerMoveEvent exitBlocked = new PlayerMoveEvent(player, inside, outside);
        listener.onMove(exitBlocked);
        assertTrue(exitBlocked.isCancelled());

        restrict.set(false);
        PlayerMoveEvent exitAllowed = new PlayerMoveEvent(player, inside, outside);
        listener.onMove(exitAllowed);
        assertFalse(exitAllowed.isCancelled());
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
    void hopperBoundaryAndSafeBlockTripletAndBypassToggleWorkAsExpected() {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        WorldManager worlds = mock(WorldManager.class);
        when(worlds.isIslandWorld("sky")).thenReturn(true);

        IslandImpl islandA = new IslandImpl(
                UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 0, 100, 0, 512, 64, 200, UUID.randomUUID(), registry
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

        // Cross-island hopper move blocked
        var srcInv = mock(org.bukkit.inventory.Inventory.class);
        var dstInv = mock(org.bukkit.inventory.Inventory.class);
        when(srcInv.getLocation()).thenReturn(new Location(world, 64, 100, 0));
        when(dstInv.getLocation()).thenReturn(new Location(world, 65, 100, 0));
        var hopperEvent = new org.bukkit.event.inventory.InventoryMoveItemEvent(
                srcInv, mock(org.bukkit.inventory.ItemStack.class), dstInv, true);
        new WorldBoundaryListener(helper).onInventoryMoveItem(hopperEvent);
        assertTrue(hopperEvent.isCancelled());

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
