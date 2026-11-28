package com.aether.sky.core.island;

import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class IslandLifecycleAndSafetyTest {

    private static AetherExecutors directExecutors() {
        Executor direct = Runnable::run;
        return new AetherExecutors() {
            @Override
            public Executor io() {
                return direct;
            }

            @Override
            public Executor compute() {
                return direct;
            }
        };
    }

    private static PermissionTemplateServiceImpl mockTemplates() {
        PermissionTemplateServiceImpl templates = mock(PermissionTemplateServiceImpl.class);
        when(templates.findTemplate(anyString(), any())).thenReturn(Optional.empty());
        return templates;
    }

    private static CoreConfig.EconomySection paidEconomyConfig(double expandPerBlock, double resetCost) {
        return new CoreConfig.EconomySection(true, 0.0, resetCost, 0.0, expandPerBlock, 0.0, 0.0,
                "aethersky.economy.bypass", "$");
    }

    @Test
    void createIslandReleasesSemaphoreAndRollsBackOnInsertFailure(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        PermissionTemplateServiceImpl templates = mockTemplates();

        AtomicBoolean shouldFailInsert = new AtomicBoolean(true);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenAnswer(inv -> {
            if (shouldFailInsert.get()) {
                return CompletableFuture.failedFuture(new RuntimeException("SQLite busy"));
            }
            return CompletableFuture.completedFuture(null);
        });
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));

        WorldEditEngine engine = mock(WorldEditEngine.class);
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 1
        );

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            // Fail 3 times (> maxConcurrentCreations = 1) to verify semaphore permits are never leaked.
            for (int i = 0; i < 3; i++) {
                UUID owner = UUID.randomUUID();
                CompletableFuture<Island> failed = mgr.createIsland(owner, gm, null);
                assertThrows(CompletionException.class, failed::join);
                assertTrue(spatial.getIslandByMember(owner, "classic").isEmpty());
            }

            // Now allow insert to succeed; if permit leaked, this would hang indefinitely.
            shouldFailInsert.set(false);
            UUID successOwner = UUID.randomUUID();
            Island created = mgr.createIsland(successOwner, gm, null).get(3, TimeUnit.SECONDS);
            assertNotNull(created);
            assertEquals(successOwner, created.owner());
        }
    }

    @Test
    void rawFilenameCannotBypassBundlePermissionOrCost(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        PermissionTemplateServiceImpl templates = mockTemplates();
        WorldEditEngine engine = mock(WorldEditEngine.class);

        BlueprintBundle vip = new BlueprintBundle(
                "vip", "VIP", List.of(), "DIAMOND_BLOCK", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                true, "aethersky.bp.vip", 500.0, 0, true,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of()
        );
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.blueprintBundles()).thenReturn(Map.of("vip", vip));
        when(gm.blueprintBundle("vip.schem")).thenReturn(Optional.empty());

        World world = mock(World.class);
        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 2
        );

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            CompletableFuture<Island> f = mgr.createIsland(UUID.randomUUID(), gm, "vip.schem");
            CompletionException ex = assertThrows(CompletionException.class, f::join);
            assertTrue(ex.getCause().getMessage().contains("BLUEPRINT_NOT_FOUND:"));
        }
    }

    @Test
    void setProtectionRadiusRefundsAndRollsBackOnStorageFailure(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateProtectionRadius(any(), anyInt()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("DB write error")));

        PermissionTemplateServiceImpl templates = mockTemplates();
        WorldEditEngine engine = mock(WorldEditEngine.class);

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        AtomicReference<Double> balance = new AtomicReference<>(1000.0);
        EconomyService eco = new EconomyService() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double balance(UUID playerId) {
                return balance.get();
            }

            @Override
            public boolean has(UUID playerId, double amount) {
                return balance.get() >= amount;
            }

            @Override
            public boolean withdraw(UUID playerId, double amount) {
                balance.updateAndGet(b -> b - amount);
                return true;
            }

            @Override
            public boolean deposit(UUID playerId, double amount) {
                balance.updateAndGet(b -> b + amount);
                return true;
            }

            @Override
            public String format(double amount) {
                return "$" + amount;
            }
        };

        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 2
        );
        mgr.setEconomyConfig(() -> paidEconomyConfig(10.0, 0.0));
        mgr.setEconomySupplier(() -> eco);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            Island island = mgr.createIsland(UUID.randomUUID(), gm, null).join();
            assertEquals(64, island.geometry().protectionRadius());

            CompletableFuture<Void> expand = mgr.setProtectionRadius(island, 74);
            assertThrows(CompletionException.class, expand::join);
            assertEquals(64, island.geometry().protectionRadius(), "Radius must roll back on DB failure");
            assertEquals(1000.0, balance.get(), 0.001, "Economy must refund on DB failure");
        }
    }

    @Test
    void ensureDimensionPastedHandlesSyncFailureWithoutConcurrentMapRecursion(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        PermissionTemplateServiceImpl templates = mockTemplates();

        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.paste(any(), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Sync paste error")));

        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Path netherSchem = Files.writeString(schemDir.resolve("nether.schem"), "stub");

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.schematicsDirectory()).thenReturn(schemDir);
        when(gm.defaultSchematic()).thenReturn(netherSchem);
        when(gm.resolveSchematic(any(), eq(World.Environment.NETHER))).thenReturn(netherSchem);
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World overworld = mock(World.class);
        when(overworld.getName()).thenReturn("skyblock_world");
        when(overworld.getMinHeight()).thenReturn(-64);
        when(overworld.getMaxHeight()).thenReturn(320);

        World nether = mock(World.class);
        when(nether.getName()).thenReturn("skyblock_world_nether");
        when(nether.getMinHeight()).thenReturn(0);
        when(nether.getMaxHeight()).thenReturn(128);

        WorldManager worldManager = mock(WorldManager.class);
        when(worldManager.worldForGameMode("classic", World.Environment.NETHER)).thenReturn(Optional.of("skyblock_world_nether"));

        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 2, new NoOpClusterSyncBus("test"),
                () -> new CoreConfig.IslandDefaultsSection(100, 0, false, "member", "roles/member",
                        "co_owner", "roles/co_owner", "roles/guest", "settings/default", Map.of()),
                () -> new CoreConfig.PlayerLifecycleSection(
                        new CoreConfig.ClearPolicy(false, false, false),
                        new CoreConfig.ClearPolicy(false, false, false),
                        new CoreConfig.ClearPolicy(false, false, false),
                        new CoreConfig.ClearPolicy(false, false, false),
                        false, true, 8),
                () -> new CoreConfig.CoopSection("roles/coop", 60, 1440, true, false, false, 10, true),
                null, worldManager, null
        );

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(overworld);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world_nether")).thenReturn(nether);
            when(engine.paste(eq(netherSchem), eq(overworld), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 1L)));
            when(engine.paste(eq(netherSchem), eq(nether), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Sync nether paste error")));

            Island island = mgr.createIsland(UUID.randomUUID(), gm, null).join();
            CompletableFuture<Void> netherPaste = mgr.ensureDimensionPasted(island, World.Environment.NETHER);
            CompletionException ex = assertThrows(CompletionException.class, netherPaste::join);
            assertFalse(ex.getCause() instanceof IllegalStateException && String.valueOf(ex.getCause().getMessage()).contains("Recursive"));
        }
    }

    @Test
    void resetIslandPreflightPreventsClearAndRestoresFallbackOnPasteFailure(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateHomes(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        PermissionTemplateServiceImpl templates = mockTemplates();

        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Path defaultSchem = Files.writeString(schemDir.resolve("default.schem"), "ok");
        Path brokenSchem = Files.writeString(schemDir.resolve("broken.schem"), "bad");

        BlueprintBundle defBundle = BlueprintBundle.simple("default", "default.schem");
        BlueprintBundle brokenBundle = BlueprintBundle.simple("broken", "broken.schem");

        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.analyzeBlockCounts(defaultSchem)).thenReturn(CompletableFuture.completedFuture(Map.of("minecraft:stone", 1)));
        when(engine.analyzeBlockCounts(brokenSchem)).thenReturn(CompletableFuture.completedFuture(Map.of("minecraft:stone", 1)));
        when(engine.clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(engine.paste(eq(defaultSchem), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 1L)));
        when(engine.paste(eq(brokenSchem), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Paste boom")));

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.schematicsDirectory()).thenReturn(schemDir);
        when(gm.defaultSchematic()).thenReturn(defaultSchem);
        when(gm.blueprintBundles()).thenReturn(Map.of("default", defBundle, "broken", brokenBundle));
        when(gm.blueprintBundle(isNull())).thenReturn(Optional.of(defBundle));
        when(gm.blueprintBundle("default")).thenReturn(Optional.of(defBundle));
        when(gm.blueprintBundle("broken")).thenReturn(Optional.of(brokenBundle));
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        AtomicReference<Double> balance = new AtomicReference<>(500.0);
        EconomyService eco = new EconomyService() {
            @Override public boolean isAvailable() { return true; }
            @Override public double balance(UUID playerId) { return balance.get(); }
            @Override public boolean has(UUID playerId, double amount) { return balance.get() >= amount; }
            @Override public boolean withdraw(UUID playerId, double amount) { balance.updateAndGet(b -> b - amount); return true; }
            @Override public boolean deposit(UUID playerId, double amount) { balance.updateAndGet(b -> b + amount); return true; }
            @Override public String format(double amount) { return "$" + amount; }
        };

        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 2
        );
        mgr.setEconomyConfig(() -> paidEconomyConfig(0.0, 100.0));
        mgr.setEconomySupplier(() -> eco);

        Player actor = mock(Player.class);
        UUID ownerId = UUID.randomUUID();
        when(actor.getUniqueId()).thenReturn(ownerId);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            Island island = mgr.createIsland(ownerId, gm, null).join();

            // 1. Unknown bundle fails BEFORE clearRegion or charge
            assertThrows(CompletionException.class, mgr.resetIsland(island, actor, "missing_bundle")::join);
            assertEquals(500.0, balance.get(), 0.001);
            verify(engine, never()).clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any());

            // 2. Paste failure after clear refunds economy and pastes fallback (defaultSchem)
            assertThrows(CompletionException.class, mgr.resetIsland(island, actor, "broken")::join);
            assertEquals(500.0, balance.get(), 0.001, "Reset fee must be refunded on paste failure");
            verify(engine, times(1)).clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any());
            // Once during createIsland, once as fallback recovery during failed reset
            verify(engine, times(2)).paste(eq(defaultSchem), eq(world), anyInt(), anyInt(), anyInt(), any());
        }
    }

    @Test
    void offlineOwnerCannotBypassPermissionUnlessAdminBypassIsTrue(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        PermissionTemplateServiceImpl templates = mockTemplates();

        WorldEditEngine engine = mock(WorldEditEngine.class);
        BlueprintBundle vip = new BlueprintBundle(
                "vip", "VIP", List.of(), "DIAMOND_BLOCK", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                true, "aethersky.bp.vip", 0.0, 0, true,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of()
        );
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.blueprintBundles()).thenReturn(Map.of("vip", vip));
        when(gm.blueprintBundle("vip")).thenReturn(Optional.of(vip));
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);

        // Enable blueprints so bundle resolution & permission check run, with null schematic to avoid paste
        when(gm.supportsBlueprints()).thenReturn(true);
        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Path vipSchem = Files.writeString(schemDir.resolve("vip.schem"), "ok");
        when(gm.schematicsDirectory()).thenReturn(schemDir);
        when(gm.defaultSchematic()).thenReturn(vipSchem);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(engine.paste(eq(vipSchem), eq(world), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 1L)));

        Plugin plugin = mock(Plugin.class);
        IslandManagerImpl mgr = new IslandManagerImpl(
                plugin, spatial, reg, templates, storage, directExecutors(),
                () -> engine, id -> gm, 2
        );

        UUID offlineOwner = UUID.randomUUID();
        org.bukkit.Server server = mock(org.bukkit.Server.class);
        org.bukkit.plugin.PluginManager pm = mock(org.bukkit.plugin.PluginManager.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getPlayer(offlineOwner)).thenReturn(null);

            CompletionException denied = assertThrows(CompletionException.class,
                    mgr.createIsland(offlineOwner, gm, "vip")::join);
            assertTrue(denied.getCause().getMessage().contains("BLUEPRINT_NO_PERMISSION:"));

            Island adminCreated = mgr.createIsland(offlineOwner, gm, "vip", true).join();
            assertNotNull(adminCreated);
            assertEquals(offlineOwner, adminCreated.owner());
        }
    }
}
