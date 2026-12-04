package com.aether.sky.core.platform;

import com.aether.config.paper.MessageBundle;
import com.aether.database.DatabaseConfig;
import com.aether.extension.ErrorCode;
import com.aether.extension.OperationResult;
import com.aether.extension.ServicePriority;
import com.aether.extension.ServiceRegistry;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.aether.sky.api.event.IslandPreHomeSetEvent;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.diagnostics.DiagnosticsService;
import com.aether.sky.core.island.IslandCoopServiceImpl;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandGeometryServiceImpl;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.IslandInviteServiceImpl;
import com.aether.sky.core.island.IslandLifecycleServiceImpl;
import com.aether.sky.core.island.IslandMembershipServiceImpl;
import com.aether.sky.core.island.IslandPermissionServiceImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.listener.ProtectionHelper;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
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
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * End-to-end Phase 1 verification covering:
 * <ol>
 *   <li>Clean-Slate v1 SQL schema ({@code core=v1}, normalized {@code island_coops}, slim {@code players}, no {@code island_warps})</li>
 *   <li>Split 6 domain services &amp; SQL-persisted coops across DB restart</li>
 *   <li>Multi-gamemode {@link IslandInviteServiceImpl} isolation &amp; expiry</li>
 *   <li>Decoupled {@code Pre*}/{@code Post*} event cancellation attribution ({@code addonId} + {@code ErrorCode}) + {@code /asky why} trace</li>
 *   <li>{@link CoreIslandPlayerCommands} baseline skeleton + dynamic addon attachment + permission-filtered paginated help</li>
 *   <li>Zero-addon {@code /asky doctor} microkernel diagnostics report</li>
 *   <li>Deterministic multi-gamemode {@link IslandContextResolverImpl} (with {@code defaultGameMode})</li>
 * </ol>
 */
class Phase1DomainAndCleanSlateTest {

    private static AetherExecutors directExecutors() {
        Executor direct = Runnable::run;
        return new AetherExecutors() {
            @Override public Executor io() { return direct; }
            @Override public Executor compute() { return direct; }
        };
    }

    private static DatabaseConfig sqliteConfig(String name) {
        return new DatabaseConfig(
                "SQLITE", "data/" + name + ".db", "127.0.0.1", 3306, name, "root", "", "aethersky_",
                false, true, 1, 1200L);
    }

    private static GameModeAddon mockGameMode(String id, String worldName, String primaryCmd) {
        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn(id);
        when(gm.primaryCommand()).thenReturn(primaryCmd);
        when(gm.commandAliases()).thenReturn(List.of());
        when(gm.registerCorePlayerCommands()).thenReturn(true);
        when(gm.primaryWorldSpec()).thenReturn(new WorldSpec(worldName, World.Environment.NORMAL, true, 0L, "plains"));
        when(gm.supportsBlueprints()).thenReturn(false);
        when(gm.islandSpacing()).thenReturn(512);
        when(gm.minProtectionRadius()).thenReturn(16);
        when(gm.defaultProtectionRadius()).thenReturn(64);
        when(gm.maxProtectionRadius()).thenReturn(200);
        when(gm.defaultIslandY()).thenReturn(100);
        when(gm.blueprintBundles()).thenReturn(Map.of());
        return gm;
    }

    private static World mockWorld(String name) {
        World w = mock(World.class);
        when(w.getName()).thenReturn(name);
        when(w.getMinHeight()).thenReturn(-64);
        when(w.getMaxHeight()).thenReturn(320);
        return w;
    }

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
    void cleanSlateV1SchemaHasNormalizedCoopsSlimPlayersAndNoWarpsTable(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        try (HikariStorageEngine storage = new HikariStorageEngine(sqliteConfig("clean_slate"), tempDir, io)) {
            Map<String, Integer> versions = storage.readSchemaVersionsSync();
            assertEquals(1, versions.get("core"));

            Set<String> tables = storage.queryAsync(conn -> {
                Set<String> found = new HashSet<>();
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
                    while (rs.next()) {
                        found.add(rs.getString(1));
                    }
                }
                return found;
            }).join();

            assertTrue(tables.contains("aethersky_islands"));
            assertTrue(tables.contains("aethersky_island_coops"), "Clean-Slate v1 must include island_coops");
            assertTrue(tables.contains("aethersky_player_meta"), "Clean-Slate v1 must include player_meta");
            assertTrue(tables.contains("aethersky_island_audit_log"));
            assertTrue(tables.contains("aethersky_cluster_sync_log"));
            assertFalse(tables.contains("aethersky_island_warps"), "Clean-Slate v1 Core must NOT ship island_warps");

            Set<String> playerCols = storage.queryAsync(conn -> {
                Set<String> cols = new HashSet<>();
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("PRAGMA table_info(aethersky_players)")) {
                    while (rs.next()) {
                        cols.add(rs.getString("name").toLowerCase(Locale.ROOT));
                    }
                }
                return cols;
            }).join();

            assertEquals(Set.of("player_uuid", "last_name", "locale", "last_seen"), playerCols);
        } finally {
            io.shutdownNow();
        }
    }

    @Test
    void splitDomainServicesCoopSqlPersistenceAndMultiGameModeInvitesWorkEndToEnd(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        PermissionTemplateServiceImpl templates = mock(PermissionTemplateServiceImpl.class);
        when(templates.findTemplate(anyString(), any())).thenReturn(Optional.empty());
        com.aether.sky.api.permission.PermissionTemplate coopTpl = mock(com.aether.sky.api.permission.PermissionTemplate.class);
        when(coopTpl.id()).thenReturn(UUID.randomUUID());
        when(templates.findTemplate(eq("roles/coop"), any())).thenReturn(Optional.of(coopTpl));

        GameModeAddon classic = mockGameMode("classic", "sky_classic", "island");
        GameModeAddon oneblock = mockGameMode("oneblock", "sky_oneblock", "ob");
        Map<String, GameModeAddon> gmMap = Map.of("classic", classic, "oneblock", oneblock);
        World wClassic = mockWorld("sky_classic");
        World wOneblock = mockWorld("sky_oneblock");
        WorldEditEngine engine = mock(WorldEditEngine.class);
        Plugin plugin = mock(Plugin.class);

        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        UUID friend = UUID.randomUUID();
        UUID helper = UUID.randomUUID();
        UUID islandClassicId;

        DatabaseConfig dbCfg = sqliteConfig("split_services");
        try (HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io)) {
            storage.persistRegistryEntries(reg.snapshotEntries()).join();
            IslandCoreState state = new IslandCoreState(
                    plugin, directExecutors(), new AetherScheduler(plugin),
                    spatial, storage, reg, templates, () -> engine, gmMap::get,
                    new NoOpClusterSyncBus("test"), 4, null, null, null);

            IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
            IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
            IslandMembershipServiceImpl membership = new IslandMembershipServiceImpl(state);
            IslandCoopServiceImpl coops = new IslandCoopServiceImpl(state);
            IslandInviteServiceImpl invites = new IslandInviteServiceImpl(state, membership);
            IslandPermissionServiceImpl permissions = new IslandPermissionServiceImpl(state, membership);

            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getWorld("sky_classic")).thenReturn(wClassic);
                bukkit.when(() -> Bukkit.getWorld("sky_oneblock")).thenReturn(wOneblock);

                // 1. Lifecycle: create in two game modes
                Island islClassic = lifecycle.createIsland(IslandCreateRequest.of(ownerA, classic, null)).join().value();
                Island islOneblock = lifecycle.createIsland(IslandCreateRequest.of(ownerB, oneblock, null)).join().value();
                assertNotNull(islClassic);
                assertNotNull(islOneblock);
                islandClassicId = islClassic.id();

                // 2. Geometry & Permissions
                geometry.setHome(islClassic, "farm", IslandPoint.of("sky_classic", 5.5, 101.0, 5.5)).join();
                assertTrue(islClassic.geometry().home("farm").isPresent());
                assertTrue(geometry.renameHome(islClassic, "farm", "base").join());
                assertTrue(islClassic.geometry().home("base").isPresent());
                permissions.setSetting(islClassic, BuiltInSettings.VISITOR_ALLOW, false).join();
                assertFalse(islClassic.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW));

                // 3. Multi-gamemode isolated invites for the exact same target player
                OperationResult<IslandInvite> invClassic = invites.sendInvite(islClassic, ownerA, friend, Duration.ofSeconds(60));
                OperationResult<IslandInvite> invOneblock = invites.sendInvite(islOneblock, ownerB, friend, Duration.ofSeconds(60));
                assertTrue(invClassic.success());
                assertTrue(invOneblock.success());
                assertEquals(2, invites.pendingInvitesForTarget(friend).size());
                assertEquals(islClassic.id(), invites.findPendingInvite(friend, "classic").orElseThrow().islandId());
                assertEquals(islOneblock.id(), invites.findPendingInvite(friend, "oneblock").orElseThrow().islandId());

                // Accept oneblock invite, decline classic invite
                OperationResult<Island> joined = invites.acceptInvite(friend, "oneblock").join();
                assertTrue(joined.success());
                assertTrue(islOneblock.membership().isMember(friend));
                assertTrue(invites.declineInvite(friend, "classic"));
                assertTrue(invites.pendingInvitesForTarget(friend).isEmpty());

                // 4. SQL-persisted Coops
                coops.addCoop(islClassic, helper, ownerA,
                        new CoopGrantOptions(null, Duration.ofHours(2), false, false, false)).join();
                assertTrue(islClassic.membership().isActiveCoop(helper));

                // 5. Soft-delete & Restore lifecycle
                OperationResult<Void> softDel = lifecycle.deleteIsland(islOneblock).join();
                assertTrue(softDel.success());
                assertTrue(spatial.getIslandById(islOneblock.id()).isEmpty());
                assertEquals(1, lifecycle.softDeletedSnapshot().size());
                assertTrue(lifecycle.undeleteIsland(islOneblock.id()).join());
                assertTrue(spatial.getIslandById(islOneblock.id()).isPresent());

                storage.flushAllSync();
            }
        }

        // Reopen DB and verify island_coops survived server restart!
        try (HikariStorageEngine reopened = new HikariStorageEngine(dbCfg, tempDir, io)) {
            HikariStorageEngine.HydratedData hydrated = reopened.hydrateAll(new PermissionRegistryImpl());
            IslandImpl reloadedClassic = hydrated.islands().stream()
                    .filter(i -> i.id().equals(islandClassicId))
                    .findFirst().orElseThrow();
            assertTrue(reloadedClassic.membership().isActiveCoop(helper),
                    "Normalized island_coops must survive DB close & reopen");
            assertEquals(ownerA, reloadedClassic.membership().coop(helper).orElseThrow().grantedBy());
            assertTrue(reloadedClassic.geometry().home("base").isPresent());
        } finally {
            io.shutdownNow();
        }
    }

    @Test
    void addonCancellationAttributionWhyTraceAndResetLimitListenerWorkDecoupled(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        PermissionTemplateServiceImpl templates = mock(PermissionTemplateServiceImpl.class);
        when(templates.findTemplate(anyString(), any())).thenReturn(Optional.empty());
        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        GameModeAddon gm = mockGameMode("classic", "sky", "island");
        World world = mockWorld("sky");
        Plugin plugin = mock(Plugin.class);

        try (HikariStorageEngine storage = new HikariStorageEngine(sqliteConfig("events_why"), tempDir, io)) {
            storage.persistRegistryEntries(reg.snapshotEntries()).join();
            PlayerDataServiceImpl pds = new PlayerDataServiceImpl(storage);

            IslandCoreState state = new IslandCoreState(
                    plugin, directExecutors(), new AetherScheduler(plugin),
                    spatial, storage, reg, templates, () -> engine, id -> gm,
                    new NoOpClusterSyncBus("test"), 2, null, null, null);
            IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
            IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

            ProtectionHelper protectionHelper = new ProtectionHelper(
                    spatial, mock(WorldManager.class), mock(MessageBundle.class), 0L);
            state.setOperationDeniedTracer(protectionHelper::emitOperationDeniedTrace);

            UUID blockedOwner = UUID.randomUUID();
            UUID normalOwner = UUID.randomUUID();

            // Custom addon listener cancelling PreCreate for blockedOwner & PreHomeSet for "forbidden"
            Listener customAddon = new Listener() {
                @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
                public void onPreCreate(IslandPreCreateEvent ev) {
                    if (ev.ownerId().equals(blockedOwner)) {
                        ev.cancel("as-vip-gate", ErrorCode.of("as_vip", "tier_required"),
                                Map.of("required", "VIP+"), null);
                    }
                }

                @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
                public void onPreHomeSet(IslandPreHomeSetEvent ev) {
                    if ("forbidden".equalsIgnoreCase(ev.homeName())) {
                        ev.cancel("as-homes-guard", ErrorCode.of("as_homes", "reserved_name"),
                                Map.of("name", ev.homeName()), null);
                    }
                }
            };

            Player blockedPlayer = mock(Player.class);
            when(blockedPlayer.getUniqueId()).thenReturn(blockedOwner);
            when(blockedPlayer.isOnline()).thenReturn(true);
            Player normalPlayer = mock(Player.class);
            when(normalPlayer.getUniqueId()).thenReturn(normalOwner);
            when(normalPlayer.isOnline()).thenReturn(true);
            when(normalPlayer.hasPermission("aethersky.admin.bypass")).thenReturn(false);
            io.papermc.paper.threadedregions.scheduler.EntityScheduler entitySched =
                    mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class);
            when(normalPlayer.getScheduler()).thenReturn(entitySched);
            when(blockedPlayer.getScheduler()).thenReturn(entitySched);

            // Enable /asky why diagnostic mode on blockedPlayer
            assertTrue(protectionHelper.toggleDiagnostic(blockedPlayer));

            Server server = mock(Server.class);
            PluginManager pm = createEventDispatcher(customAddon);
            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(Bukkit::getServer).thenReturn(server);
                bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
                bukkit.when(() -> Bukkit.getWorld("sky")).thenReturn(world);
                bukkit.when(() -> Bukkit.getPlayer(blockedOwner)).thenReturn(blockedPlayer);
                bukkit.when(() -> Bukkit.getPlayer(normalOwner)).thenReturn(normalPlayer);
                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());

                // 1. Addon denies PreCreate -> structured OperationResult + /asky why message
                OperationResult<Island> denied = lifecycle.createIsland(
                        IslandCreateRequest.of(blockedOwner, gm, null)).join();
                assertTrue(denied.isFailure());
                assertEquals("as-vip-gate", denied.deniedBySource());
                assertEquals("as_vip:tier_required", denied.errorCode().asString());

                ArgumentCaptor<Component> msgCap = ArgumentCaptor.forClass(Component.class);
                verify(blockedPlayer, atLeastOnce()).sendMessage(msgCap.capture());
                String traceText = PlainTextComponentSerializer.plainText().serialize(msgCap.getValue());
                assertTrue(traceText.contains("as-vip-gate"), "why trace must attribute addonId: " + traceText);
                assertTrue(traceText.contains("as_vip:tier_required"), "why trace must show ErrorCode: " + traceText);

                // 2. Normal owner creates island -> PreHomeSet cancellation works
                Island isl = lifecycle.createIsland(IslandCreateRequest.of(normalOwner, gm, null)).join().value();
                assertNotNull(isl);
                CompletionException homeDenied = assertThrows(CompletionException.class,
                        () -> geometry.setHome(isl, "forbidden", IslandPoint.of("sky", 1, 100, 1), normalOwner).join());
                assertInstanceOf(IslandOperationException.class, homeDenied.getCause());
                IslandOperationException opEx = (IslandOperationException) homeDenied.getCause();
                assertEquals("as-homes-guard", opEx.result().deniedBySource());
                assertEquals("as_homes:reserved_name", opEx.result().errorCode().asString());
            }
        } finally {
            io.shutdownNow();
        }
    }

    @Test
    void coreCommandSkeletonDynamicAttachmentAndPermissionFilteredPaginatedHelp() {
        GameModeAddon gm = mockGameMode("classic", "sky", "island");
        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.getGameMode("classic")).thenReturn(Optional.of(gm));
        IslandCommandRegistryImpl registry = new IslandCommandRegistryImpl(addonMgr);
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        MessageBundle messages = mock(MessageBundle.class);
        when(api.commandRegistry()).thenReturn(registry);
        when(api.messages()).thenReturn(messages);
        when(messages.defaultLocale()).thenReturn(Locale.US);
        when(messages.hasKey(any(), anyString())).thenReturn(false);

        List<AutoCloseable> baseline = CoreIslandPlayerCommands.installBaselineSubcommands(registry, api);
        assertEquals(50, baseline.size());

        // Addon attaches an extra subcommand into the same command tree
        registry.attachGameModeSubcommand(
                candidate -> "classic".equals(candidate.gameModeId()),
                new IslandCommandRegistry.SubcommandMeta("shop", "shop", "cmd.shop", "addon.shop.use", "economy", "as-shop"),
                mode -> Commands.literal("shop")
        );

        // Sender WITH only island.home + help (null perm) + addon.shop.use
        CommandSender limitedSender = mock(CommandSender.class);
        when(limitedSender.hasPermission(anyString())).thenReturn(false);
        when(limitedSender.hasPermission("aethersky.island.home")).thenReturn(true);
        when(limitedSender.hasPermission("addon.shop.use")).thenReturn(true);

        IslandCommandRegistry.HelpPage page = registry.helpPage("classic", limitedSender, 1, 10, null);
        List<String> visibleLiterals = page.entries().stream().map(IslandCommandRegistry.SubcommandMeta::literal).toList();
        assertEquals(3, visibleLiterals.size(), "Expected home, help, shop: " + visibleLiterals);
        assertTrue(visibleLiterals.containsAll(List.of("home", "help", "shop")));

        // Admin sender with all permissions sees paginated results across multiple pages
        CommandSender adminSender = mock(CommandSender.class);
        when(adminSender.hasPermission(anyString())).thenReturn(true);
        IslandCommandRegistry.HelpPage adminPage1 = registry.helpPage("classic", adminSender, 1, 8, null);
        assertEquals(51, adminPage1.totalEntries());
        assertEquals(7, adminPage1.totalPages());
        assertEquals(8, adminPage1.entries().size());

        // Render help sends header + entries to sender
        CoreIslandPlayerCommands.renderHelp(api, gm, limitedSender, 1, null);
        verify(limitedSender, times(4)).sendMessage(any(Component.class));
    }

    @Test
    void zeroAddonDoctorReportAndDeterministicContextResolver(@TempDir Path tempDir) throws Exception {
        ExecutorService io = Executors.newSingleThreadExecutor();
        try (HikariStorageEngine storage = new HikariStorageEngine(sqliteConfig("doctor_ctx"), tempDir, io)) {
            ServiceRegistry services = ServiceRegistry.create();
            services.register(EconomyService.class, EconomyService.NOOP, "core", ServicePriority.LOWEST);
            SpatialIslandIndex spatial = new SpatialIslandIndex();
            AddonManager addonManager = mock(AddonManager.class);
            when(addonManager.addons()).thenReturn(List.of());
            when(addonManager.gameModes()).thenReturn(List.of());
            WorldManager wm = mock(WorldManager.class);
            IslandContextResolverImpl initialResolver = new IslandContextResolverImpl(
                    spatial, wm, addonManager, () -> "");
            PlaceholderRegistryImpl placeholders = new PlaceholderRegistryImpl("aethersky", initialResolver);
            IslandCommandRegistryImpl cmdRegistry = new IslandCommandRegistryImpl(addonManager);

            IslandLifecycleServiceImpl mockLifecycle = mock(IslandLifecycleServiceImpl.class);
            when(mockLifecycle.softDeletedSnapshot()).thenReturn(List.of());

            AetherSkyCore core = mock(AetherSkyCore.class);
            WorldEditEngine we = mock(WorldEditEngine.class);
            when(we.engineId()).thenReturn("native-folia");
            when(core.worldEdit()).thenReturn(we);
            when(core.database()).thenReturn(storage);
            when(core.mutableStorage()).thenReturn(storage);
            when(core.syncBus()).thenReturn(new NoOpClusterSyncBus("local"));
            when(core.addons()).thenReturn(addonManager);
            when(core.services()).thenReturn(services);
            when(core.placeholders()).thenReturn(placeholders);
            when(core.commandRegistryImpl()).thenReturn(cmdRegistry);
            when(core.spatial()).thenReturn(spatial);
            when(core.lifecycle()).thenReturn(mockLifecycle);
            when(core.economy()).thenReturn(EconomyService.NOOP);
            when(core.ui()).thenReturn(UiService.NOOP);

            DiagnosticsService diagnostics = new DiagnosticsService(core, tempDir);
            String doctor = diagnostics.buildDoctorReport();
            assertTrue(doctor.contains("core = v1"), "Doctor must show Clean-Slate v1 schema: " + doctor);
            assertTrue(doctor.contains("pure Core microkernel mode"), "Doctor must show zero-addon state: " + doctor);
            assertTrue(doctor.contains("EconomyService -> core"), "Doctor must show ServiceRegistry: " + doctor);
            assertTrue(doctor.contains("No GameModeAddon loaded"), "Doctor must emit actionable zero-addon warning: " + doctor);

            // Multi-gamemode deterministic context resolution
            GameModeAddon classic = mockGameMode("classic", "sky_classic", "island");
            GameModeAddon oneblock = mockGameMode("oneblock", "sky_oneblock", "ob");
            when(addonManager.gameModes()).thenReturn(List.of(classic, oneblock));
            when(addonManager.getGameMode("classic")).thenReturn(Optional.of(classic));
            when(addonManager.getGameMode("oneblock")).thenReturn(Optional.of(oneblock));

            when(wm.gameModeForWorld("sky_classic")).thenReturn(Optional.of("classic"));
            when(wm.gameModeForWorld("sky_oneblock")).thenReturn(Optional.of("oneblock"));
            when(wm.gameModeForWorld("lobby")).thenReturn(Optional.empty());

            PermissionRegistryImpl reg = new PermissionRegistryImpl();
            UUID playerId = UUID.randomUUID();
            IslandImpl islClassic = new IslandImpl(
                    UUID.randomUUID(), "classic", java.time.Instant.now(), com.aether.sky.api.island.IslandStatus.ACTIVE,
                    0L, "sky_classic", 0, 0, 0, 100, 0, 512, 64, 200, playerId, reg);
            IslandImpl islOneblock = new IslandImpl(
                    UUID.randomUUID(), "oneblock", java.time.Instant.now(), com.aether.sky.api.island.IslandStatus.ACTIVE,
                    0L, "sky_oneblock", 0, 0, 0, 100, 0, 512, 64, 200, playerId, reg);
            spatial.index(islClassic);
            spatial.index(islOneblock);

            IslandContextResolverImpl resolver = new IslandContextResolverImpl(
                    spatial, wm, addonManager, () -> "oneblock");

            World wClassic = mockWorld("sky_classic");
            World wLobby = mockWorld("lobby");
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(playerId);

            // In lobby -> deterministic defaultGameMode ("oneblock") wins over classic
            when(player.getWorld()).thenReturn(wLobby);
            when(player.getLocation()).thenReturn(new Location(wLobby, 0, 64, 0));
            assertEquals(islOneblock.id(), resolver.resolveForPlayer(player).orElseThrow().id());

            // Explicit gameModeId always overrides defaultGameMode
            assertEquals(islClassic.id(), resolver.resolveForPlayer(player, "classic").orElseThrow().id());

            // Standing in sky_classic -> current world overrides defaultGameMode
            when(player.getWorld()).thenReturn(wClassic);
            when(player.getLocation()).thenReturn(new Location(wClassic, 0, 100, 0));
            assertEquals(islClassic.id(), resolver.resolveForPlayer(player).orElseThrow().id());
        } finally {
            io.shutdownNow();
        }
    }
}
