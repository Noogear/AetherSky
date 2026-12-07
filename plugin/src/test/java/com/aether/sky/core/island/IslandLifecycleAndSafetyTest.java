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
import com.aether.sky.api.event.IslandPreSizeChangeEvent;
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

    private static Listener coreCharges(AtomicReference<Double> balance, double expandPerBlock, double resetCost) {
        EconomyService eco = mock(EconomyService.class);
        when(eco.charge(any())).thenAnswer(invocation -> {
            EconomyService.ChargeRequest request = invocation.getArgument(0);
            double amount = request.amountScaled() / 100.0;
            if (amount == 0 || request.adminBypass()) return EconomyService.NOOP.charge(request);
            if (amount > balance.get()) {
                return new EconomyService.ChargeResult(EconomyService.ChargeStatus.INSUFFICIENT_FUNDS, null, "$" + amount);
            }
            balance.updateAndGet(value -> value - amount);
            return new EconomyService.ChargeResult(EconomyService.ChargeStatus.CHARGED,
                    new EconomyService.ChargeReceipt(request.reasonCode(), request.island().id(), request.actorId(),
                            0, request.island().owner(), request.amountScaled()), "$" + amount);
        });
        doAnswer(invocation -> {
            EconomyService.ChargeReceipt receipt = invocation.getArgument(0);
            balance.updateAndGet(value -> value + receipt.personalChargedScaled() / 100.0);
            return null;
        }).when(eco).refund(any(), anyString());
        return new com.aether.sky.core.economy.CoreEconomyChargeListener(
                () -> new com.aether.sky.core.config.CoreConfig.EconomySection(true, com.aether.economy.AetherEconomySPI.FundingPolicy.WALLET_ONLY,
                        "$", 2, false,
                        new com.aether.sky.core.config.CoreConfig.EconomySection.Costs(0, resetCost, expandPerBlock, 0, 0)),
                () -> eco, mock(com.aether.config.paper.MessageBundle.class));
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
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenAnswer(inv -> {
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
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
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
                assertTrue(spatial.getIslandByMember(owner).isEmpty());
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
    void permanentDeleteDefersWorldWorkAndCreationClearsFullSlotBeforePaste() throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        var spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.clearCoops(any())).thenReturn(CompletableFuture.completedFuture(null));
        World world = mock(World.class);
        when(world.getName()).thenReturn("sky");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.clearRegion(eq(world), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("simulated wipe failure")),
                        CompletableFuture.completedFuture(null));
        when(engine.paste(any(), eq(world), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 0)));
        GameModeAddon mode = mock(GameModeAddon.class);
        when(mode.gameModeId()).thenReturn("classic");
        when(mode.primaryWorldSpec()).thenReturn(WorldSpec.voidWorld("sky", World.Environment.NORMAL));
        when(mode.spacingChunks()).thenReturn(32);
        when(mode.minSizeChunks()).thenReturn(1);
        when(mode.defaultSizeChunks()).thenReturn(4);
        when(mode.maxSizeChunks()).thenReturn(32);
        when(mode.defaultIslandY()).thenReturn(100);
        Plugin plugin = mock(Plugin.class);
        var state = new IslandCoreState(plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, registry, mockTemplates(), () -> engine, id -> mode,
                new NoOpClusterSyncBus("test"), 1, null, null, null);
        var lifecycle = new IslandLifecycleServiceImpl(state, new IslandGeometryServiceImpl(state));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("sky")).thenReturn(world);
            Island original = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), mode, null)).join().value();
            original.dirtyChunks().markDirty("sky", 30, 29);
            assertTrue(lifecycle.hardDeleteIsland(original).join().success());
            verifyNoInteractions(engine);

            var allocator = state.allocatorFor("classic");
            var originalPending = allocator.recycledSlots().getFirst().pendingClear();
            when(mode.supportsBlueprints()).thenReturn(true);
            when(mode.defaultSchematic()).thenReturn(Path.of("starter.schem"));
            var failed = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), mode, null)).join();
            assertEquals(SkyErrorCodes.SLOT_CLEAR_FAILED, failed.errorCode());
            assertEquals(originalPending, allocator.recycledSlots().getFirst().pendingClear());
            verify(engine, never()).paste(any(), any(), anyInt(), anyInt(), anyInt(), any());

            assertTrue(lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), mode, null)).join().success());
            var ordered = inOrder(engine);
            ordered.verify(engine, times(2)).clearRegion(eq(world), eq(0), eq(511), eq(0), eq(511),
                    argThat(options -> options.dirtyChunks().contains(com.aether.sky.core.grid.GridMath.pack(30, 29))));
            ordered.verify(engine).paste(any(), eq(world), anyInt(), anyInt(), anyInt(), any());
        }
    }

    @Test
    void startupReturnsInterruptedCreationToTheRecycledPool(@TempDir Path directory) throws Exception {
        var registry = new PermissionRegistryImpl();
        var config = new com.aether.database.DatabaseConfig("SQLITE", "orphan.db", "", 0, "", "", "",
                "aethersky_", false, true, 1, 1200);
        try (var io = java.util.concurrent.Executors.newSingleThreadExecutor();
             var storage = new HikariStorageEngine(config, directory, io)) {
            var orphan = new IslandImpl(UUID.randomUUID(), "classic", java.time.Instant.now(),
                    com.aether.sky.api.island.IslandStatus.CREATING, 0, "sky", 0, 0, 256, 100, 256,
                    32, 4, 32, UUID.randomUUID(), registry);
            orphan.dirtyChunks().markDirty("sky", 31, 30);
            orphan.dirtyChunks().markBiomeDirty("sky");
            storage.insertIsland(orphan, 1, false).join();

            Plugin plugin = mock(Plugin.class);
            GameModeAddon mode = mock(GameModeAddon.class);
            when(mode.gameModeId()).thenReturn("classic");
            when(mode.spacingChunks()).thenReturn(32);
            var state = new IslandCoreState(plugin, directExecutors(), new AetherScheduler(plugin),
                    new SpatialIslandIndex(), storage, registry, mockTemplates(), () -> mock(WorldEditEngine.class),
                    id -> mode, new NoOpClusterSyncBus("test"), 1, null, null, null);
            state.loadHydrated(storage.hydrateAll(registry), mode);

            assertTrue(storage.hydrateAll(registry).islands().isEmpty());
            var recycled = state.allocatorFor("classic").recycledSlots().getFirst();
            var restored = new IslandImpl.DirtyChunksImpl();
            restored.deserialize(recycled.pendingClear().dirtyChunksBlob());
            assertEquals(0L, recycled.spiralIndex());
            assertTrue(restored.isDirty("sky", 31, 30));
            assertTrue(restored.isBiomeDirty("sky"));
        }
    }

    @Test
    void startupRejectsPersistedGameModeMismatch(@TempDir Path directory) throws Exception {
        var registry = new PermissionRegistryImpl();
        var config = new com.aether.database.DatabaseConfig("SQLITE", "mismatch.db", "", 0, "", "", "",
                "aethersky_", false, true, 1, 1200);
        try (var io = java.util.concurrent.Executors.newSingleThreadExecutor();
             var storage = new HikariStorageEngine(config, directory, io)) {
            var existing = new IslandImpl(UUID.randomUUID(), "classic", java.time.Instant.now(),
                    com.aether.sky.api.island.IslandStatus.ACTIVE, 0, "sky", 0, 0, 256, 100, 256,
                    32, 4, 32, UUID.randomUUID(), registry);
            storage.insertIsland(existing, 1, false).join();

            Plugin plugin = mock(Plugin.class);
            GameModeAddon otherMode = mock(GameModeAddon.class);
            when(otherMode.gameModeId()).thenReturn("oneblock");
            when(otherMode.spacingChunks()).thenReturn(32);
            var state = new IslandCoreState(plugin, directExecutors(), new AetherScheduler(plugin),
                    new SpatialIslandIndex(), storage, registry, mockTemplates(), () -> mock(WorldEditEngine.class),
                    id -> otherMode, new NoOpClusterSyncBus("test"), 1, null, null, null);
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> state.loadHydrated(storage.hydrateAll(registry), otherMode));
            assertTrue(ex.getMessage().contains("classic"));
            assertTrue(ex.getMessage().contains("oneblock"));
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
    void setProtectionSizeRefundsAndRollsBackOnStorageFailure(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateSizeChunks(any(), anyInt()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("DB write error")));

        PermissionTemplateServiceImpl templates = mockTemplates();
        WorldEditEngine engine = mock(WorldEditEngine.class);

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        AtomicReference<Double> balance = new AtomicReference<>(1000.0);

        Plugin plugin = mock(Plugin.class);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        Listener ecoBridge = coreCharges(balance, 10.0, 0.0);
        Listener beforeCharge = new Listener() {
            @EventHandler(priority = EventPriority.HIGH)
            public void veto(IslandPreSizeChangeEvent event) {
                if (event.newSizeChunks() == 9) {
                    assertEquals(1000.0, balance.get());
                    event.setCancelled(true);
                }
            }
        };
        Listener afterCharge = new Listener() {
            @EventHandler(priority = EventPriority.HIGHEST)
            public void veto(IslandPreSizeChangeEvent event) {
                if (event.newSizeChunks() == 10) {
                    assertEquals(980.0, balance.get());
                    event.setCancelled(true);
                }
            }
        };

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher(beforeCharge, ecoBridge, afterCharge);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            Island island = lifecycle.createIsland(IslandCreateRequest.of(UUID.randomUUID(), gm, null)).join().value();
            assertNotNull(island);
            assertEquals(8, island.geometry().sizeChunks());

            assertThrows(CompletionException.class, () -> geometry.setSizeChunks(island, 9).join());
            assertEquals(1000.0, balance.get(), 0.001, "HIGH veto must prevent the charge");
            assertThrows(CompletionException.class, () -> geometry.setSizeChunks(island, 10).join());
            assertEquals(1000.0, balance.get(), 0.001, "Late HIGHEST veto must refund the charge");

            CompletableFuture<Void> expand = geometry.setSizeChunks(island, 11);
            assertThrows(CompletionException.class, expand::join);
            assertEquals(8, island.geometry().sizeChunks(), "Size must roll back on DB failure");
            assertEquals(1000.0, balance.get(), 0.001, "Economy must refund via IslandOperationFailedEvent on DB failure");
        }
    }

    @Test
    void ensureDimensionPastedHandlesSyncFailureWithoutConcurrentMapRecursion(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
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
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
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
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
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
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);

        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        AtomicReference<Double> balance = new AtomicReference<>(500.0);

        Plugin plugin = mock(Plugin.class);
        AetherScheduler scheduler = new AetherScheduler(plugin);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), scheduler,
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.activeGameMode()).thenReturn(Optional.of(gm));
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
        Listener ecoBridge = coreCharges(balance, 0.0, 100.0);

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
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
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
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);

        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Path vipSchem = Files.writeString(schemDir.resolve("vip.schem"), "ok");
        when(gm.schematicsDirectory()).thenReturn(schemDir);
        when(gm.defaultSchematic()).thenReturn(vipSchem);

        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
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
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateSizeChunks(any(), anyInt())).thenReturn(CompletableFuture.completedFuture(null));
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
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);
        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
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

        java.util.concurrent.atomic.AtomicBoolean seenSizeBypass = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean seenHomeBypass = new java.util.concurrent.atomic.AtomicBoolean(false);
        Listener spyListener = new Listener() {
            @EventHandler(priority = EventPriority.NORMAL)
            public void onPreSize(IslandPreSizeChangeEvent ev) {
                seenSizeBypass.set(ev.adminBypass());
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

            geometry.setSizeChunks(island, 11, adminId, true).join();
            assertTrue(seenSizeBypass.get(), "Admin size mutation must set adminBypass=true on IslandPreSizeChangeEvent");

            geometry.setHome(island, "admin_home", com.aether.sky.api.island.IslandPoint.of("skyblock_world", 257, 100, 257), adminId, true).join();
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
        when(addonMgr.activeGameMode()).thenReturn(Optional.of(gm));

        CoreConfig.PlayerLifecycleSection firstLoginCfg = new CoreConfig.PlayerLifecycleSection(
                CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE, CoreConfig.ClearPolicy.NONE,
                false, true, 8, true, 4, false, 0, true, true, "ACTION_BAR", List.of(), List.of(),
                200, 1800, 400, List.of(), List.of(), "COBBLESTONE",
                true, true, 2.5f);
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

    @Test
    void sizeQuotaAllowanceCanExpandBeyondPersistedMaxAndRollsBackCleanly() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateSizes(any(), eq(28), eq(28))).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateSizes(any(), eq(32), eq(32)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("DB fail")));
        PermissionTemplateServiceImpl templates = mockTemplates();
        WorldEditEngine engine = mock(WorldEditEngine.class);

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.spacingChunks()).thenReturn(32);
        when(gm.minSizeChunks()).thenReturn(2);
        when(gm.defaultSizeChunks()).thenReturn(8);
        when(gm.maxSizeChunks()).thenReturn(24);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());

        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        UUID ownerId = UUID.randomUUID();
        Player owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(ownerId);

        Plugin plugin = mock(Plugin.class);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        com.aether.sky.api.limit.QuotaResolver quotaResolver = mock(com.aether.sky.api.limit.QuotaResolver.class);
        when(quotaResolver.resolveQuota(any(), any(), anyString(), anyString(), anyInt())).thenAnswer(inv -> {
            Player p = inv.getArgument(0);
            String addon = inv.getArgument(2);
            String key = inv.getArgument(3);
            int def = inv.getArgument(4);
            return "classic".equals(addon) && "size".equals(key) && p != null && ownerId.equals(p.getUniqueId()) ? 40 : def;
        });
        state.setQuotaResolver(quotaResolver);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        Server server = mock(Server.class);
        PluginManager pm = createEventDispatcher();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);

            Island island = lifecycle.createIsland(IslandCreateRequest.of(ownerId, gm, null)).join().value();
            assertNotNull(island);
            assertEquals(24, island.geometry().maxSizeChunks());

            bukkit.when(() -> Bukkit.getPlayer(ownerId)).thenReturn(owner);
            assertEquals(32, geometry.sizeBounds(island).maxChunks(),
                    "Quota above persisted maxSizeChunks must be honored and clamped to spacingChunks");

            geometry.setSizeChunks(island, 28, ownerId, false).join();
            assertEquals(28, island.geometry().sizeChunks());
            assertEquals(28, island.geometry().maxSizeChunks());
            verify(storage).updateSizes(island.id(), 28, 28);
            com.aether.sky.core.grid.GridMath.validateIslandGeometry(
                    island.geometry().gridX(), island.geometry().gridZ(),
                    island.geometry().centerX(), island.geometry().centerZ(),
                    island.geometry().spacingChunks(),
                    island.geometry().sizeChunks(), island.geometry().maxSizeChunks());

            assertThrows(CompletionException.class, () -> geometry.setSizeChunks(island, 32, ownerId, false).join());
            assertEquals(28, island.geometry().sizeChunks(), "sizeChunks must roll back on DB failure");
            assertEquals(28, island.geometry().maxSizeChunks(), "maxSizeChunks must roll back on DB failure");
        }
    }

    @Test
    void documentedRootPlaceholdersAllResolveWithoutOrphanKeys() {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        UUID ownerId = UUID.randomUUID();
        IslandImpl island = new IslandImpl(
                UUID.randomUUID(), "classic", java.time.Instant.now(), com.aether.sky.api.island.IslandStatus.ACTIVE,
                0L, "sky", 0, 0, 256, 100, 256, 32, 8, 24, ownerId, reg);
        spatial.index(island);

        com.aether.sky.api.AetherSkyProvider api = mock(com.aether.sky.api.AetherSkyProvider.class);
        com.aether.sky.api.player.PlayerDataService players = mock(com.aether.sky.api.player.PlayerDataService.class);
        com.aether.sky.api.player.PlayerMetaContainer meta = mock(com.aether.sky.api.player.PlayerMetaContainer.class);
        com.aether.sky.api.island.IslandGeometryService geometry = mock(com.aether.sky.api.island.IslandGeometryService.class);
        com.aether.config.paper.MessageBundle messages = mock(com.aether.config.paper.MessageBundle.class);
        com.aether.sky.api.addon.AddonManager addons = mock(com.aether.sky.api.addon.AddonManager.class);
        com.aether.sky.api.addon.GameModeAddon gm = mock(com.aether.sky.api.addon.GameModeAddon.class);

        when(api.spatial()).thenReturn(spatial);
        when(api.players()).thenReturn(players);
        when(api.geometry()).thenReturn(geometry);
        when(api.messages()).thenReturn(messages);
        when(api.addons()).thenReturn(addons);
        when(api.quotas()).thenReturn(com.aether.sky.api.limit.QuotaResolver.NOOP);
        when(addons.activeGameMode()).thenReturn(Optional.of(gm));
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.maxResets()).thenReturn(3);
        when(players.resolveName(ownerId)).thenReturn("Steve");
        when(players.getOrDefault(ownerId)).thenReturn(com.aether.sky.api.player.PlayerProfile.defaults(ownerId, "Steve"));
        when(players.meta(ownerId)).thenReturn(meta);
        when(meta.getOrDefault(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(geometry.sizeBounds(island)).thenReturn(new com.aether.sky.api.island.SizeBounds(2, 8, 24));
        when(messages.defaultLocale()).thenReturn(java.util.Locale.ENGLISH);
        when(messages.hasKey(any(), anyString())).thenReturn(false);

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(ownerId);
        when(player.getPlayer()).thenReturn(player);
        when(player.locale()).thenReturn(java.util.Locale.ENGLISH);
        when(player.isOnline()).thenReturn(false);

        var hub = com.aether.text.placeholder.registry.AetherPlaceholderHub.createLocal();
        var expansion = hub.register(this, "aethersky", "Aether", "1", false);
        var resolver = mock(com.aether.sky.api.island.IslandContextResolver.class);
        when(resolver.resolveForPlayer(player)).thenReturn(Optional.of(island));
        var keys = new com.aether.sky.api.placeholder.SkyContextKeys(resolver, spatial, p -> java.util.Locale.ENGLISH);
        var placeholders = new com.aether.sky.core.platform.PlaceholderRegistryImpl(expansion, keys);
        new com.aether.sky.hook.compat.CoreRootPlaceholders(api).register(placeholders);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(null);
            bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenReturn(null);
            for (String token : expansion.documents()) {
                if (!token.startsWith("%aethersky_") || !token.endsWith("%")) {
                    continue;
                }
                String key = token.substring("%aethersky_".length(), token.length() - 1);
                assertNotNull(placeholders.resolve(player, key),
                        "Documented placeholder must resolve: " + token);
            }
            assertNull(placeholders.resolve(player, "resets"));
            assertNull(placeholders.resolve(player, "max_resets"));
            assertNull(placeholders.resolve(player, "resets_remaining"));
        }
    }
}
