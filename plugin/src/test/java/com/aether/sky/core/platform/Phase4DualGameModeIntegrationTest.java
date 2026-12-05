package com.aether.sky.core.platform;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.database.DatabaseConfig;
import com.aether.extension.OperationResult;
import com.aether.extension.ServicePriority;
import com.aether.extension.ServiceRegistry;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.spi.IslandScannerService;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.addon.AddonManagerImpl;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.diagnostics.DiagnosticsService;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandGeometryServiceImpl;
import com.aether.sky.core.island.IslandLifecycleServiceImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.listener.ProtectionHelper;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * End-to-end Phase 4 verification validating:
 * <ol>
 *   <li>Dual {@link GameModeAddon} coexistence ({@code classic} {@code /is} + compact &lt;100-line {@code oneblock} {@code /ob})</li>
 *   <li>Cross-addon DAG classloading ({@code as_demo_level} depends on {@code as_oneblock}'s public API with zero relocation hacks)</li>
 *   <li>Deterministic multi-mode {@link IslandContextResolverImpl} &amp; {@link PlaceholderRegistryImpl}</li>
 *   <li>Full-chain {@code /asky why} denial attribution ({@code Source=as_demo_level Code=as_demo_level:tier_locked})</li>
 *   <li>Full {@code /asky doctor} platform report across all addons, services, placeholders, and command slots</li>
 *   <li>Zero-leak hot-unload of {@code as_demo_level} (service, command, placeholder, action hint, and listener teardown)</li>
 * </ol>
 */
class Phase4DualGameModeIntegrationTest {

    private static final String CLASSIC_STUB_SOURCE = """
            package demo.classic;
            import com.aether.sky.api.addon.AddonContext;
            import com.aether.sky.api.addon.GameModeAddon;
            import com.aether.sky.api.world.WorldSpec;
            import org.bukkit.World;
            import java.util.List;

            public final class ClassicStubAddon extends GameModeAddon {
                @Override public void onEnable(AddonContext ctx) {}
                @Override public String gameModeId() { return "classic"; }
                @Override public String primaryCommand() { return "is"; }
                @Override public List<String> commandAliases() { return List.of("island"); }
                @Override public WorldSpec primaryWorldSpec() {
                    return new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains");
                }
                @Override public int islandSpacing() { return 512; }
                @Override public int defaultProtectionRadius() { return 64; }
                @Override public int maxProtectionRadius() { return 200; }
                @Override public int defaultIslandY() { return 100; }
                @Override public boolean supportsBlueprints() { return false; }
            }
            """;

    private static final String ONEBLOCK_PUBLIC_API_SOURCE = """
            package demo.oneblock;
            public final class OneBlockPublicApi {
                private OneBlockPublicApi() {}
                public static int tierBonus() { return 42; }
            }
            """;

    private static final String ONEBLOCK_ADDON_SOURCE = """
            package demo.oneblock;
            import com.aether.sky.api.addon.AddonContext;
            import com.aether.sky.api.addon.GameModeAddon;
            import com.aether.sky.api.world.WorldSpec;
            import org.bukkit.World;
            import java.util.List;

            public final class OneBlockDemoAddon extends GameModeAddon {
                @Override public void onEnable(AddonContext ctx) {}
                @Override public String gameModeId() { return "oneblock"; }
                @Override public String primaryCommand() { return "ob"; }
                @Override public List<String> commandAliases() { return List.of("oneblock"); }
                @Override public WorldSpec primaryWorldSpec() {
                    return new WorldSpec("oneblock_world", World.Environment.NORMAL, true, 0L, "plains");
                }
                @Override public int islandSpacing() { return 512; }
                @Override public int defaultProtectionRadius() { return 48; }
                @Override public int maxProtectionRadius() { return 160; }
                @Override public int defaultIslandY() { return 80; }
                @Override public boolean supportsBlueprints() { return false; }
            }
            """;

    private static final String DEMO_LEVEL_ADDON_SOURCE = """
            package demo.level;
            import com.aether.extension.ErrorCode;
            import com.aether.extension.ServicePriority;
            import com.aether.sky.api.addon.AddonContext;
            import com.aether.sky.api.addon.AetherAddon;
            import com.aether.sky.api.event.IslandPreResetEvent;
            import com.aether.sky.api.hint.ActionHintRegistry;
            import com.aether.sky.api.island.Island;
            import com.aether.sky.api.spi.IslandScannerService;
            import demo.oneblock.OneBlockPublicApi;
            import net.kyori.adventure.text.Component;
            import org.bukkit.event.EventHandler;
            import org.bukkit.event.EventPriority;
            import org.bukkit.event.Listener;
            import java.util.Map;
            import java.util.concurrent.CompletableFuture;

            public final class DemoLevelAddon extends AetherAddon {
                @Override
                public void onEnable(AddonContext ctx) {
                    int bonus = OneBlockPublicApi.tierBonus();
                    ctx.registerService(IslandScannerService.class, new IslandScannerService() {
                        @Override public boolean isAvailable() { return true; }
                        @Override public CompletableFuture<ScanSnapshot> scanIsland(Island island) {
                            long lvl = "oneblock".equals(island.gameModeId()) ? 100L + bonus : 100L;
                            return CompletableFuture.completedFuture(
                                    new ScanSnapshot(island.id(), Map.of(), lvl * 10.0, lvl, 1L));
                        }
                        @Override public java.util.OptionalDouble cachedWorth(java.util.UUID id) {
                            return java.util.OptionalDouble.empty();
                        }
                        @Override public java.util.OptionalLong cachedLevel(java.util.UUID id) {
                            return java.util.OptionalLong.empty();
                        }
                    }, ServicePriority.HIGH);

                    ctx.registerPlaceholder("level", (op, island, subKey) -> {
                        if (island == null) return "0";
                        if ("score".equalsIgnoreCase(subKey)) {
                            return String.valueOf("oneblock".equals(island.gameModeId()) ? 100 + bonus : 100);
                        }
                        return null;
                    });

                    ctx.registerActionHint(ActionHintRegistry.RESET_ISLAND, ac ->
                            new ActionHintRegistry.ActionHint(ctx.description().id(), null, null, null,
                                    Component.text("Tier lock active (bonus=" + bonus + ")"), true));

                    ctx.commandRegistry().attachGameModeSpec(null, com.aether.command.dsl.CommandSpec.route("level")
                            .desc("demo.level.desc").category("progression").owner(ctx.description().id())
                            .exec(command -> 1));

                    ctx.registerListener(new Listener() {
                        @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
                        public void onPreReset(IslandPreResetEvent event) {
                            if ("oneblock".equals(event.island().gameModeId())) {
                                event.cancel(
                                        ctx.description().id(),
                                        ErrorCode.of("as_demo_level", "tier_locked"),
                                        Map.of("bonus", String.valueOf(bonus)),
                                        Component.text("Reset blocked while OneBlock tier lock is active")
                                );
                            }
                        }
                    });
                }
            }
            """;

    @Test
    void dualGameModeCrossAddonClassloadingWhyDoctorAndHotUnload(@TempDir Path tempDir) throws Exception {
        assertTrue(ONEBLOCK_ADDON_SOURCE.lines().count() < 100,
                "Second GameModeAddon must remain compact (< 100 lines)");

        Path addonsDir = tempDir.resolve("addons");
        Files.createDirectories(addonsDir);

        Path classicJar = buildAddonJar(tempDir, "as_classic",
                """
                id: as_classic
                name: AS-ClassicDemo
                version: 1.0.0
                api-version: "1.0"
                spi-version: 2
                core-min-version: "1.0.0-SNAPSHOT"
                main: demo.classic.ClassicStubAddon
                """,
                Map.of("demo/classic/ClassicStubAddon.java", CLASSIC_STUB_SOURCE),
                List.of());

        Path oneBlockJar = buildAddonJar(tempDir, "as_oneblock",
                """
                id: as_oneblock
                name: AS-OneBlockDemo
                version: 1.0.0
                api-version: "1.0"
                spi-version: 2
                core-min-version: "1.0.0-SNAPSHOT"
                main: demo.oneblock.OneBlockDemoAddon
                """,
                Map.of(
                        "demo/oneblock/OneBlockPublicApi.java", ONEBLOCK_PUBLIC_API_SOURCE,
                        "demo/oneblock/OneBlockDemoAddon.java", ONEBLOCK_ADDON_SOURCE
                ),
                List.of());

        Path levelJar = buildAddonJar(tempDir, "as_demo_level",
                """
                id: as_demo_level
                name: AS-DemoLevel
                version: 1.0.0
                api-version: "1.0"
                spi-version: 2
                core-min-version: "1.0.0-SNAPSHOT"
                main: demo.level.DemoLevelAddon
                depend:
                  - as_oneblock
                """,
                Map.of("demo/level/DemoLevelAddon.java", DEMO_LEVEL_ADDON_SOURCE),
                List.of(oneBlockJar));

        Files.copy(classicJar, addonsDir.resolve("as_classic.jar"));
        Files.copy(oneBlockJar, addonsDir.resolve("as_oneblock.jar"));
        Files.copy(levelJar, addonsDir.resolve("as_demo_level.jar"));

        ExecutorService io = Executors.newSingleThreadExecutor();
        AetherExecutors directExec = new AetherExecutors() {
            @Override public Executor io() { return Runnable::run; }
            @Override public Executor compute() { return Runnable::run; }
        };

        try (HikariStorageEngine storage = new HikariStorageEngine(sqliteConfig("phase4_dual"), tempDir, io)) {
            ServiceRegistry services = ServiceRegistry.create();
            services.register(IslandScannerService.class, IslandScannerService.NOOP, "core", ServicePriority.LOWEST);
            ActionHintRegistryImpl hints = new ActionHintRegistryImpl();
            SpatialIslandIndex spatial = new SpatialIslandIndex();
            PermissionRegistryImpl permReg = new PermissionRegistryImpl();
            storage.persistRegistryEntries(permReg.snapshotEntries()).join();
            PermissionTemplateServiceImpl tplSvc = mock(PermissionTemplateServiceImpl.class);
            when(tplSvc.findTemplate(anyString(), any())).thenReturn(Optional.empty());
            PlayerDataServiceImpl playerData = new PlayerDataServiceImpl(storage);

            Map<String, String> worldToMode = new ConcurrentHashMap<>();
            World wClassic = mockWorld("skyblock_world");
            World wOneBlock = mockWorld("oneblock_world");
            World wLobby = mockWorld("lobby");

            WorldManager worlds = mock(WorldManager.class);
            doAnswer(inv -> {
                worldToMode.put(inv.getArgument(0), inv.getArgument(1));
                return null;
            }).when(worlds).registerGameModeWorld(anyString(), anyString(), any());
            when(worlds.gameModeForWorld(anyString())).thenAnswer(inv -> Optional.ofNullable(worldToMode.get(inv.getArgument(0))));
            when(worlds.isIslandWorld(anyString())).thenAnswer(inv -> worldToMode.containsKey(inv.getArgument(0)));

            WorldEditEngine worldEdit = mock(WorldEditEngine.class);
            when(worldEdit.engineId()).thenReturn("native-folia");
            when(worldEdit.clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.completedFuture(null));
            when(worldEdit.paste(any(), any(), anyInt(), anyInt(), anyInt(), any()))
                    .thenReturn(CompletableFuture.completedFuture(new PasteResult(1, 0, 1L)));

            MessageBundle messages = mock(MessageBundle.class);
            when(messages.defaultLocale()).thenReturn(Locale.US);
            when(messages.hasKey(any(), anyString())).thenReturn(false);

            // Construct ProtectionHelper before mocking Bukkit so Material.isBlock() skips live registry init
            ProtectionHelper protectionHelper = new ProtectionHelper(spatial, worlds, messages, 0L);

            List<Listener> activeListeners = new CopyOnWriteArrayList<>();
            PluginManager pm = createDynamicEventDispatcher(activeListeners);

            Plugin hostPlugin = mock(Plugin.class);
            when(hostPlugin.isEnabled()).thenReturn(true);
            Server server = mock(Server.class);
            when(server.getPluginManager()).thenReturn(pm);
            when(server.getWorld("skyblock_world")).thenReturn(wClassic);
            when(server.getWorld("oneblock_world")).thenReturn(wOneBlock);
            when(server.getWorld("lobby")).thenReturn(wLobby);
            when(server.getOnlinePlayers()).thenReturn(List.of());

            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
                 MockedStatic<HandlerList> handlerList = mockStatic(HandlerList.class)) {
                bukkit.when(Bukkit::getServer).thenReturn(server);
                bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
                bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(wClassic);
                bukkit.when(() -> Bukkit.getWorld("oneblock_world")).thenReturn(wOneBlock);
                bukkit.when(() -> Bukkit.getWorld("lobby")).thenReturn(wLobby);
                bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());

                handlerList.when(() -> HandlerList.unregisterAll(any(Listener.class))).thenAnswer(inv -> {
                    activeListeners.remove(inv.getArgument(0, Listener.class));
                    return null;
                });

                AetherSkyProvider api = mock(AetherSkyProvider.class);
                when(api.services()).thenReturn(services);
                when(api.actionHints()).thenReturn(hints);
                when(api.syncBus()).thenReturn(new NoOpClusterSyncBus("local"));
                when(api.worlds()).thenReturn(worlds);
                when(api.spatial()).thenReturn(spatial);
                when(api.worldEdit()).thenReturn(worldEdit);
                when(api.messages()).thenReturn(messages);
                when(api.players()).thenReturn(playerData);
                when(api.database()).thenReturn(storage);
                when(api.executors()).thenReturn(directExec);
                when(api.plugin()).thenReturn(hostPlugin);

                ConfigManager cm = ConfigManager.builder().format(YamlFormat.create()).build();
                AddonManagerImpl manager = new AddonManagerImpl(
                        hostPlugin, addonsDir, cm, api, ComponentLogger.logger("Phase4Test"));
                IslandContextResolverImpl resolver = new IslandContextResolverImpl(spatial, worlds, manager, () -> "oneblock");
                PlaceholderRegistryImpl placeholders = new PlaceholderRegistryImpl("1.0", resolver);
                IslandCommandRegistryImpl cmdReg = new IslandCommandRegistryImpl(manager);

                when(api.addons()).thenReturn(manager);
                when(api.contextResolver()).thenReturn(resolver);
                when(api.placeholders()).thenReturn(placeholders);
                when(api.commandRegistry()).thenReturn(cmdReg);

                // Discover, load, enable, attach baseline command skeleton + dual GameMode roots
                manager.discoverAndLoadAll();
                try {
                CoreIslandPlayerCommands.installBaselineSubcommands(cmdReg, api);
                manager.enableAll();
                for (GameModeAddon gm : manager.gameModes()) {
                    CoreIslandPlayerCommands.registerGameModeRoot(cmdReg, api, gm);
                }
                manager.markReadyAll();

                assertEquals(3, manager.addons().size());
                assertEquals(2, manager.gameModes().size());
                GameModeAddon classicGm = manager.getGameMode("classic").orElseThrow();
                GameModeAddon oneBlockGm = manager.getGameMode("oneblock").orElseThrow();

                // Verify cross-addon DAG classloading & HIGH priority service override
                IslandScannerService activeScanner = services.find(IslandScannerService.class).orElseThrow();
                assertTrue(activeScanner.isAvailable());

                // Wire real lifecycle service + ProtectionHelper (/asky why tracer)
                IslandCoreState state = new IslandCoreState(
                        hostPlugin, directExec, new AetherScheduler(hostPlugin),
                        spatial, storage, permReg, tplSvc, () -> worldEdit,
                        id -> manager.getGameMode(id).orElse(null),
                        new NoOpClusterSyncBus("local"), 4, messages, worlds, null
                );
                state.setPlayerDataService(playerData);
                state.setOperationDeniedTracer(protectionHelper::emitOperationDeniedTrace);

                IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
                IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

                UUID playerId = UUID.randomUUID();
                Player player = mock(Player.class);
                when(player.getUniqueId()).thenReturn(playerId);
                when(player.getName()).thenReturn("DualPlayer");
                when(player.isOnline()).thenReturn(true);
                when(player.getScheduler()).thenReturn(mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));
                when(player.hasPermission(anyString())).thenReturn(true);
                when(server.getPlayer(playerId)).thenReturn(player);
                bukkit.when(() -> Bukkit.getPlayer(playerId)).thenReturn(player);

                // Create BOTH islands for the same player across both GameModes
                OperationResult<Island> classicRes = lifecycle.createIsland(IslandCreateRequest.of(playerId, classicGm)).join();
                assertTrue(classicRes.success());
                Island classicIsland = classicRes.value();
                OperationResult<Island> oneBlockRes = lifecycle.createIsland(IslandCreateRequest.of(playerId, oneBlockGm)).join();
                assertTrue(oneBlockRes.success());
                Island oneBlockIsland = oneBlockRes.value();
                assertEquals("classic", classicIsland.gameModeId());
                assertEquals("oneblock", oneBlockIsland.gameModeId());
                assertEquals(142L, activeScanner.scanIsland(oneBlockIsland).join().computedLevel());
                assertEquals(100L, activeScanner.scanIsland(classicIsland).join().computedLevel());

                // Deterministic context resolution + multi-mode placeholders
                OfflinePlayer offline = mock(OfflinePlayer.class);
                when(offline.getPlayer()).thenReturn(player);
                when(offline.getUniqueId()).thenReturn(playerId);

                when(player.getWorld()).thenReturn(wOneBlock);
                when(player.getLocation()).thenReturn(new Location(wOneBlock, 0, 80, 0));
                assertEquals(oneBlockIsland.id(), resolver.resolveForPlayer(player).orElseThrow().id());
                assertEquals("142", placeholders.resolve(offline, "level_score"));

                when(player.getWorld()).thenReturn(wClassic);
                when(player.getLocation()).thenReturn(new Location(wClassic, 0, 100, 0));
                assertEquals(classicIsland.id(), resolver.resolveForPlayer(player).orElseThrow().id());
                assertEquals("100", placeholders.resolve(offline, "level_score"));

                // In lobby, configured defaultGameMode ("oneblock") wins deterministically
                when(player.getWorld()).thenReturn(wLobby);
                when(player.getLocation()).thenReturn(new Location(wLobby, 0, 64, 0));
                assertEquals(oneBlockIsland.id(), resolver.resolveForPlayer(player).orElseThrow().id());
                assertEquals("100", placeholders.resolve(offline, "gm_classic_level_score"));
                assertEquals("142", placeholders.resolve(offline, "gm_oneblock_level_score"));

                // Both /is and /ob command trees include dynamically attached `level` subcommand
                CommandSender adminSender = mock(CommandSender.class);
                when(adminSender.hasPermission(anyString())).thenReturn(true);
                assertTrue(cmdReg.helpPage("classic", adminSender, 1, 100, null).entries().stream()
                        .anyMatch(e -> "level".equals(e.literal())));
                assertTrue(cmdReg.helpPage("oneblock", adminSender, 1, 100, null).entries().stream()
                        .anyMatch(e -> "level".equals(e.literal())));

                var commandSource = mock(CommandSourceStack.class);
                when(commandSource.getSender()).thenReturn(adminSender);
                var dispatcher = new CommandDispatcher<CommandSourceStack>();
                dispatcher.getRoot().addChild(cmdReg.buildGameModeRoot("classic").orElseThrow());
                dispatcher.getRoot().addChild(cmdReg.buildGameModeRoot("oneblock").orElseThrow());
                assertEquals(1, dispatcher.execute("is level", commandSource));
                assertEquals(1, dispatcher.execute("ob level", commandSource));
                var parsedBeforeUnload = dispatcher.parse("ob level", commandSource);

                // Full-chain /asky why attribution when as_demo_level cancels OneBlock reset
                assertTrue(protectionHelper.toggleDiagnostic(player));
                OperationResult<Void> denied = lifecycle.resetIsland(IslandResetRequest.of(oneBlockIsland, player, null)).join();
                assertTrue(denied.isFailure());
                assertEquals("as_demo_level", denied.deniedBySource());
                assertEquals("as_demo_level:tier_locked", denied.errorCode().asString());

                ArgumentCaptor<Component> whyCap = ArgumentCaptor.forClass(Component.class);
                verify(player, atLeastOnce()).sendMessage(whyCap.capture());
                String whyPlain = whyCap.getAllValues().stream()
                        .map(PlainTextComponentSerializer.plainText()::serialize)
                        .filter(s -> s.contains("[WHY-OP]"))
                        .findFirst()
                        .orElse("");
                assertTrue(whyPlain.contains("Source=as_demo_level"), "Expected addonId in /asky why: " + whyPlain);
                assertTrue(whyPlain.contains("Code=as_demo_level:tier_locked"), "Expected ErrorCode in /asky why: " + whyPlain);

                // /asky doctor report shows both GameModes, cross-addon dependency, HIGH scanner, and placeholder namespace
                AetherSkyCore coreMock = mock(AetherSkyCore.class);
                when(coreMock.worldEdit()).thenReturn(worldEdit);
                when(coreMock.database()).thenReturn(storage);
                when(coreMock.mutableStorage()).thenReturn(storage);
                when(coreMock.syncBus()).thenReturn(new NoOpClusterSyncBus("local"));
                when(coreMock.addons()).thenReturn(manager);
                when(coreMock.services()).thenReturn(services);
                when(coreMock.placeholders()).thenReturn(placeholders);
                when(coreMock.commandRegistryImpl()).thenReturn(cmdReg);
                when(coreMock.spatial()).thenReturn(spatial);
                when(coreMock.lifecycle()).thenReturn(lifecycle);
                when(coreMock.economy()).thenReturn(EconomyService.NOOP);
                when(coreMock.ui()).thenReturn(UiService.NOOP);

                String doctor = new DiagnosticsService(coreMock, tempDir).buildDoctorReport();
                assertTrue(doctor.contains("as_classic"), doctor);
                assertTrue(doctor.contains("as_oneblock"), doctor);
                assertTrue(doctor.contains("as_demo_level"), doctor);
                assertTrue(doctor.contains("GameMode=classic, cmd=/is"), doctor);
                assertTrue(doctor.contains("GameMode=oneblock, cmd=/ob"), doctor);
                assertTrue(doctor.contains("IslandScannerService -> as_demo_level [HIGH]"), doctor);
                assertTrue(doctor.contains("level"), doctor);

                // Hot-unload as_demo_level -> service, command, placeholder, action hint, and listener all disappear cleanly
                assertTrue(manager.unloadAddon("as_demo_level"));
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("is level", commandSource));
                assertEquals(0, dispatcher.execute(parsedBeforeUnload));
                assertTrue(dispatcher.getCompletionSuggestions(dispatcher.parse("ob ", commandSource)).join()
                        .getList().stream().noneMatch(suggestion -> "level".equals(suggestion.getText())));
                assertFalse(services.find(IslandScannerService.class).orElseThrow().isAvailable());
                assertNull(placeholders.resolve(offline, "level_score"));
                assertTrue(hints.collect(ActionHintRegistry.ActionContext.of(
                        ActionHintRegistry.RESET_ISLAND, player, oneBlockIsland, oneBlockGm)).isEmpty());
                assertTrue(cmdReg.helpPage("oneblock", adminSender, 1, 100, null).entries().stream()
                        .noneMatch(e -> "level".equals(e.literal())));

                // Reset now succeeds cleanly after unloading the blocking addon
                OperationResult<Void> resetOk = lifecycle.resetIsland(IslandResetRequest.of(oneBlockIsland, player, null)).join();
                assertTrue(resetOk.success(), "Reset should succeed after unloading as_demo_level: " + resetOk);
                } finally {
                    manager.disableAll();
                }
            }
        } finally {
            io.shutdownNow();
        }
    }

    private static DatabaseConfig sqliteConfig(String name) {
        return new DatabaseConfig(
                "SQLITE", "data/" + name + ".db", "127.0.0.1", 3306, name, "root", "", "aethersky_",
                false, true, 1, 1200L);
    }

    private static World mockWorld(String name) {
        World w = mock(World.class);
        when(w.getName()).thenReturn(name);
        when(w.getMinHeight()).thenReturn(-64);
        when(w.getMaxHeight()).thenReturn(320);
        return w;
    }

    private static PluginManager createDynamicEventDispatcher(List<Listener> listeners) {
        PluginManager pm = mock(PluginManager.class);
        doAnswer(inv -> {
            Listener l = inv.getArgument(0, Listener.class);
            listeners.add(l);
            return null;
        }).when(pm).registerEvents(any(Listener.class), any(Plugin.class));

        doAnswer(inv -> {
            Event ev = inv.getArgument(0, Event.class);
            record Handler(Listener listener, Method method, EventPriority priority, boolean ignoreCancelled) {}
            List<Handler> matched = new ArrayList<>();
            for (Listener l : listeners) {
                for (Method m : l.getClass().getMethods()) {
                    EventHandler ann = m.getAnnotation(EventHandler.class);
                    if (ann != null && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(ev)) {
                        m.setAccessible(true);
                        matched.add(new Handler(l, m, ann.priority(), ann.ignoreCancelled()));
                    }
                }
            }
            matched.sort(Comparator.comparingInt(h -> h.priority().getSlot()));
            for (Handler h : matched) {
                if (h.ignoreCancelled() && ev instanceof Cancellable c && c.isCancelled()) {
                    continue;
                }
                h.method().invoke(h.listener(), ev);
            }
            return null;
        }).when(pm).callEvent(any(Event.class));
        return pm;
    }

    private static Path buildAddonJar(
            Path root,
            String name,
            String addonYml,
            Map<String, String> sources,
            List<Path> extraClasspath
    ) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK javac required");
        Path srcDir = root.resolve(name + "-src");
        Path classesDir = root.resolve(name + "-classes");
        Files.createDirectories(classesDir);

        List<String> cp = new ArrayList<>();
        cp.add(System.getProperty("java.class.path"));
        for (Path p : extraClasspath) {
            cp.add(p.toString());
        }

        List<String> args = new ArrayList<>();
        args.add("-d");
        args.add(classesDir.toString());
        args.add("-cp");
        args.add(String.join(System.getProperty("path.separator"), cp));
        for (Map.Entry<String, String> e : sources.entrySet()) {
            Path f = srcDir.resolve(e.getKey());
            Files.createDirectories(f.getParent());
            Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
            args.add(f.toString());
        }
        java.io.ByteArrayOutputStream errOut = new java.io.ByteArrayOutputStream();
        int rc = compiler.run(null, null, errOut, args.toArray(String[]::new));
        assertEquals(0, rc, "Failed compiling " + name + ":\n" + errOut.toString(StandardCharsets.UTF_8));

        Path jarPath = root.resolve(name + ".jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
            jos.putNextEntry(new JarEntry("addon.yml"));
            jos.write(addonYml.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
            try (var stream = Files.walk(classesDir)) {
                for (Path p : stream.filter(Files::isRegularFile).toList()) {
                    String entry = classesDir.relativize(p).toString().replace('\\', '/');
                    jos.putNextEntry(new JarEntry(entry));
                    jos.write(Files.readAllBytes(p));
                    jos.closeEntry();
                }
            }
        }
        return jarPath;
    }
}
