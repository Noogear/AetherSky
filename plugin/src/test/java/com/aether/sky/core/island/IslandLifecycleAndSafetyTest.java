package com.aether.sky.core.island;

import com.aether.extension.OperationResult;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.api.event.IslandOperationFailedEvent;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreRadiusChangeEvent;
import com.aether.sky.api.event.IslandPreResetEvent;
import com.aether.sky.api.island.IslandLifecycleService;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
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

    private static Listener mockChargeRollbackHook(EconomyService eco, double expandPerBlock, double resetCost) {
        return new Listener() {
            private static final String RECEIPT_KEY = "test:receipt";
            record Receipt(UUID payer, double amount) {}

            @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
            public void onPreRadius(IslandPreRadiusChangeEvent event) {
                int delta = event.newRadius() - event.oldRadius();
                if (delta > 0 && expandPerBlock > 0.0) {
                    double fee = delta * expandPerBlock;
                    if (!eco.has(event.island().owner(), fee) || !eco.withdraw(event.island().owner(), fee)) {
                        event.cancel("test-eco", SkyErrorCodes.INSUFFICIENT_FUNDS);
                        return;
                    }
                    event.putAttribute(RECEIPT_KEY, new Receipt(event.island().owner(), fee));
                }
            }

            @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
            public void onPreReset(IslandPreResetEvent event) {
                if (resetCost > 0.0) {
                    UUID payer = event.actor() != null ? event.actor().getUniqueId() : event.island().owner();
                    if (!eco.has(payer, resetCost) || !eco.withdraw(payer, resetCost)) {
                        event.cancel("test-eco", SkyErrorCodes.INSUFFICIENT_FUNDS);
                        return;
                    }
                    event.putAttribute(RECEIPT_KEY, new Receipt(payer, resetCost));
                }
            }

            @EventHandler(priority = EventPriority.MONITOR)
            public void onFailed(IslandOperationFailedEvent event) {
                event.attribute(RECEIPT_KEY, Receipt.class).ifPresent(r -> eco.deposit(r.payer(), r.amount()));
            }
        };
    }

    /**
     * Real Bukkit {@code @EventHandler} dispatcher ordered by {@link EventPriority} for headless unit tests.
     */
    private static PluginManager createEventDispatcher(Listener... listeners) {
        record HandlerEntry(Listener listener, Method method, EventPriority priority, boolean ignoreCancelled, Class<?> eventType) {}
        List<HandlerEntry> handlers = new ArrayList<>();
        for (Listener listener : listeners) {
            for (Method m : listener.getClass().getMethods()) {
                EventHandler ann = m.getAnnotation(EventHandler.class);
                if (ann != null && m.getParameterCount() == 1 && Event.class.isAssignableFrom(m.getParameterTypes()[0])) {
                    m.setAccessible(true);
                    handlers.add(new HandlerEntry(listener, m, ann.priority(), ann.ignoreCancelled(), m.getParameterTypes()[0]));
                }
            }
        }
        handlers.sort(Comparator.comparingInt(h -> h.priority().getSlot()));

        PluginManager pm = mock(PluginManager.class);
        doAnswer(inv -> {
            Event ev = inv.getArgument(0);
            for (HandlerEntry h : handlers) {
                if (!h.eventType().isInstance(ev)) {
                    continue;
                }
                if (h.ignoreCancelled() && ev instanceof Cancellable c && c.isCancelled()) {
                    continue;
                }
                h.method().invoke(h.listener(), ev);
            }
            return null;
        }).when(pm).callEvent(any(Event.class));
        return pm;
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
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 1, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            // Fail 3 times (> maxConcurrentCreations = 1) to verify semaphore permits are never leaked.
            for (int i = 0; i < 3; i++) {
                UUID owner = UUID.randomUUID();
                OperationResult<Island> failed = lifecycle.createIsland(IslandCreateRequest.of(owner, gm, null)).join();
                assertTrue(failed.isFailure());
                assertTrue(spatial.getIslandByMember(owner, "classic").isEmpty());
            }

            // Now allow insert to succeed; if permit leaked, this would hang indefinitely.
            shouldFailInsert.set(false);
            UUID successOwner = UUID.randomUUID();
            OperationResult<Island> created = lifecycle.createIsland(IslandCreateRequest.of(successOwner, gm, null))
                    .get(3, TimeUnit.SECONDS);
            assertTrue(created.success());
            assertNotNull(created.value());
            assertEquals(successOwner, created.value().owner());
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
                SchematicPasteOptions.DEFAULT, List.of(), 0, 0, Map.of()
        );
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.blueprintBundles()).thenReturn(Map.of("vip", vip));
        when(gm.blueprintBundle("vip.schem")).thenReturn(Optional.empty());

        World world = mock(World.class);
        Plugin plugin = mock(Plugin.class);
        AetherScheduler scheduler = new AetherScheduler(plugin);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), scheduler,
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        Listener preCreateGate = new Listener() {
            @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
            public void onPreCreate(IslandPreCreateEvent event) {
                if (!event.adminBypass() && "vip.schem".equals(event.schematicName())) {
                    event.cancel("test-gate", SkyErrorCodes.BLUEPRINT_NOT_FOUND);
                }
            }
        };

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(preCreateGate);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            OperationResult<Island> res = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), gm, "vip.schem")).join();
            assertTrue(res.isFailure());
            assertEquals(SkyErrorCodes.BLUEPRINT_NOT_FOUND, res.errorCode());
            assertEquals("test-gate", res.deniedBySource());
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
            @Override public boolean isAvailable() { return true; }
            @Override public double balance(UUID playerId) { return balance.get(); }
            @Override public boolean has(UUID playerId, double amount) { return balance.get() >= amount; }
            @Override public boolean withdraw(UUID playerId, double amount) { balance.updateAndGet(b -> b - amount); return true; }
            @Override public boolean deposit(UUID playerId, double amount) { balance.updateAndGet(b -> b + amount); return true; }
            @Override public String format(double amount) { return "$" + amount; }
        };

        Plugin plugin = mock(Plugin.class);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        Listener ecoBridge = mockChargeRollbackHook(eco, 10.0, 0.0);

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(ecoBridge);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            Island island = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), gm, null)).join().value();
            assertNotNull(island);
            assertEquals(64, island.geometry().protectionRadius());

            CompletableFuture<Void> expand = geometry.setProtectionRadius(island, 74);
            assertThrows(CompletionException.class, expand::join);
            assertEquals(64, island.geometry().protectionRadius(), "Radius must roll back on DB failure");
            assertEquals(1000.0, balance.get(), 0.001, "Economy must refund via IslandOperationFailedEvent on DB failure");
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
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, worldManager, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(overworld);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world_nether")).thenReturn(nether);
            when(engine.paste(eq(netherSchem), eq(overworld), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 1L)));
            when(engine.paste(eq(netherSchem), eq(nether), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Sync nether paste error")));

            Island island = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), gm, null)).join().value();
            assertNotNull(island);
            CompletableFuture<Void> netherPaste = geometry.ensureDimensionPasted(island, World.Environment.NETHER);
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
        when(gm.allowBlueprintChoiceOnReset()).thenReturn(true);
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
        AetherScheduler scheduler = new AetherScheduler(plugin);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), scheduler,
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.getGameMode("classic")).thenReturn(Optional.of(gm));
        Listener resetBridgeHook = new Listener() {
            @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
            public void onPreReset(IslandPreResetEvent event) {
                if ("missing_bundle".equals(event.schematicName())) {
                    event.cancel("test-bp-bridge", SkyErrorCodes.BLUEPRINT_NOT_FOUND);
                } else if ("broken".equals(event.schematicName())) {
                    event.setSchematicPath(brokenSchem);
                    event.putAttribute(IslandLifecycleService.ATTR_FALLBACK_SCHEMATIC, defaultSchem);
                }
            }
        };
        Listener ecoBridge = mockChargeRollbackHook(eco, 0.0, 100.0);

        Player actor = mock(Player.class);
        UUID ownerId = UUID.randomUUID();
        when(actor.getUniqueId()).thenReturn(ownerId);
        when(actor.getScheduler()).thenReturn(mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(resetBridgeHook, ecoBridge);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getOnlinePlayers()).thenReturn(List.of());

            Island island = lifecycle.createIsland(IslandCreateRequest.of(ownerId, gm, null)).join().value();
            assertNotNull(island);

            // 1. Unknown bundle fails BEFORE clearRegion or charge
            OperationResult<Void> missingRes = lifecycle.resetIsland(
                    IslandResetRequest.of(island, actor, "missing_bundle")).join();
            assertTrue(missingRes.isFailure());
            assertEquals(SkyErrorCodes.BLUEPRINT_NOT_FOUND, missingRes.errorCode());
            assertEquals("test-bp-bridge", missingRes.deniedBySource());
            assertEquals(500.0, balance.get(), 0.001);
            verify(engine, never()).clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any());

            // 2. Paste failure after clear refunds economy via IslandOperationFailedEvent and pastes fallback
            OperationResult<Void> brokenRes = lifecycle.resetIsland(
                    IslandResetRequest.of(island, actor, "broken")).join();
            assertTrue(brokenRes.isFailure());
            assertEquals(SkyErrorCodes.PASTE_FAILED, brokenRes.errorCode());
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
                SchematicPasteOptions.DEFAULT, List.of(), 0, 0, Map.of()
        );
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.blueprintBundles()).thenReturn(Map.of("vip", vip));
        when(gm.blueprintBundle("vip")).thenReturn(Optional.of(vip));
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);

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
        AetherScheduler scheduler = new AetherScheduler(plugin);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), scheduler,
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        Listener offlineBypassGate = new Listener() {
            @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
            public void onPreCreate(IslandPreCreateEvent event) {
                if (!event.adminBypass() && "vip".equals(event.schematicName()) && Bukkit.getPlayer(event.ownerId()) == null) {
                    event.cancel("test-bp-bridge", SkyErrorCodes.BLUEPRINT_NO_PERMISSION);
                }
            }
        };

        UUID offlineOwner = UUID.randomUUID();
        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(offlineBypassGate);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getPlayer(offlineOwner)).thenReturn(null);

            OperationResult<Island> denied = lifecycle.createIsland(
                    IslandCreateRequest.of(offlineOwner, gm, "vip")).join();
            assertTrue(denied.isFailure());
            assertEquals(SkyErrorCodes.BLUEPRINT_NO_PERMISSION, denied.errorCode());
            assertEquals("test-bp-bridge", denied.deniedBySource());

            OperationResult<Island> adminCreated = lifecycle.createIsland(
                    IslandCreateRequest.admin(offlineOwner, gm, "vip")).join();
            assertTrue(adminCreated.success());
            assertNotNull(adminCreated.value());
            assertEquals(offlineOwner, adminCreated.value().owner());
        }
    }

    @Test
    void adminBypassFlagPropagatesThroughGeometryPreEventsAndFirstLoginCreate(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateProtectionRadius(any(), anyInt())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateHomes(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        PermissionTemplateServiceImpl templates = mockTemplates();

        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.paste(any(), any(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(new PasteResult(10, 1, 1L)));
        Path schem = Files.writeString(tempDir.resolve("classic.schem"), "stub");
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.schematicsDirectory()).thenReturn(tempDir);
        when(gm.defaultSchematic()).thenReturn(schem);
        when(gm.blueprintBundles()).thenReturn(Map.of());
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);
        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        AetherScheduler scheduler = new AetherScheduler(plugin);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), scheduler,
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        java.util.concurrent.atomic.AtomicBoolean seenRadiusBypass = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean seenHomeBypass = new java.util.concurrent.atomic.AtomicBoolean(false);
        Listener spyListener = new Listener() {
            @EventHandler(priority = EventPriority.NORMAL)
            public void onPreRadius(IslandPreRadiusChangeEvent ev) {
                seenRadiusBypass.set(ev.adminBypass());
            }

            @EventHandler(priority = EventPriority.NORMAL)
            public void onPreHome(com.aether.sky.api.event.IslandPreHomeSetEvent ev) {
                seenHomeBypass.set(ev.adminBypass());
            }
        };

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(spyListener);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            UUID ownerId = UUID.randomUUID();
            UUID adminId = UUID.randomUUID();
            Island island = lifecycle.createIsland(IslandCreateRequest.of(ownerId, gm, null)).join().value();

            geometry.setProtectionRadius(island, 74, adminId, true).join();
            assertTrue(seenRadiusBypass.get(), "Admin radius mutation must set adminBypass=true on IslandPreRadiusChangeEvent");

            geometry.setHome(island, "admin_home", com.aether.sky.api.island.IslandPoint.of("skyblock_world", 1, 100, 1), adminId, true).join();
            assertTrue(seenHomeBypass.get(), "Admin/system home mutation must set adminBypass=true on IslandPreHomeSetEvent");
        }

        // Verify PlayerLifecycleListener first-login auto-create passes adminBypass=true
        UUID newcomerId = UUID.randomUUID();
        Player newcomer = mock(Player.class);
        when(newcomer.getUniqueId()).thenReturn(newcomerId);
        when(newcomer.getName()).thenReturn("Newcomer");
        when(newcomer.isOnline()).thenReturn(false);

        HikariStorageEngine loginStorage = mock(HikariStorageEngine.class);
        when(loginStorage.consumePendingPlayerClear(newcomerId)).thenReturn(CompletableFuture.completedFuture(null));
        when(loginStorage.consumePendingPlayerAction(newcomerId)).thenReturn(CompletableFuture.completedFuture(null));
        when(loginStorage.consumeCrossServerTeleport(newcomerId)).thenReturn(CompletableFuture.completedFuture(null));

        com.aether.sky.api.island.IslandLifecycleService mockLifecycle = mock(com.aether.sky.api.island.IslandLifecycleService.class);
        when(mockLifecycle.createIsland(eq(newcomerId), eq(gm), eq(null), eq(true)))
                .thenReturn(CompletableFuture.completedFuture(mock(Island.class)));
        com.aether.sky.api.addon.AddonManager addonMgr = mock(com.aether.sky.api.addon.AddonManager.class);
        when(addonMgr.gameModes()).thenReturn(List.of(gm));
        when(addonMgr.getGameMode("classic")).thenReturn(Optional.of(gm));

        CoreConfig.PlayerLifecycleSection firstLoginCfg = new CoreConfig.PlayerLifecycleSection(
                CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE,
                false, true, 8, true, 4, false, 0, true, true, "ACTION_BAR", List.of(), List.of(),
                200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                true, true, 2.5f, "classic");
        com.aether.sky.core.listener.PlayerLifecycleListener loginListener = new com.aether.sky.core.listener.PlayerLifecycleListener(
                plugin, loginStorage, mock(com.aether.config.paper.MessageBundle.class),
                new SpatialIslandIndex(), mock(com.aether.sky.api.world.WorldManager.class),
                null, () -> firstLoginCfg, null);
        loginListener.setExtendedDependencies(null, mockLifecycle, addonMgr, null);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            loginListener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(newcomer, net.kyori.adventure.text.Component.empty()));
        }
        verify(mockLifecycle).createIsland(eq(newcomerId), eq(gm), eq(null), eq(true));
    }
}
