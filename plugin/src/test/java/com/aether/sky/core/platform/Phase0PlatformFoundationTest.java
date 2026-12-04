package com.aether.sky.core.platform;

import com.aether.config.core.ConfigManager;
import com.aether.config.yaml.YamlFormat;
import com.aether.database.DatabaseConfig;
import com.aether.extension.ServicePriority;
import com.aether.extension.ServiceRegistry;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditAction;
import com.aether.sky.api.audit.AuditEntry;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerMetaKey;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.addon.AddonManagerImpl;
import com.aether.sky.core.audit.AuditLogServiceImpl;
import com.aether.sky.core.command.CommandRegistrarImpl;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.player.PlayerDataServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.SqlClusterSyncBus;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Phase0PlatformFoundationTest {

    @Test
    void jarAddonDagDelegationServiceOverrideAndFullTeardown(@TempDir Path tmp) throws Exception {
        Path addonsDir = tmp.resolve("addons");
        Files.createDirectories(addonsDir);

        // Compile Addon A (provides public API class + registers LOWEST bank service + placeholder)
        Path jarA = buildAddonJar(tmp, "addon-a",
                """
                id: addon-a
                name: AddonA
                version: 1.0.0
                apiVersion: "1.0"
                main: test.addona.AddonAMain
                """,
                Map.of(
                        "test/addona/AddonAApi.java",
                        """
                        package test.addona;
                        public final class AddonAApi {
                            public static double baseBonus() { return 100.0; }
                        }
                        """,
                        "test/addona/AddonAMain.java",
                        """
                        package test.addona;
                        import com.aether.extension.ServicePriority;
                        import com.aether.sky.api.addon.AddonContext;
                        import com.aether.sky.api.addon.AetherAddon;
                        import com.aether.sky.api.spi.IslandBankService;
                        import java.util.UUID;
                        import java.util.concurrent.CompletableFuture;

                        public final class AddonAMain extends AetherAddon {
                            @Override
                            public void onEnable(AddonContext ctx) {
                                ctx.registerService(IslandBankService.class, new IslandBankService() {
                                    @Override public boolean isAvailable() { return true; }
                                    @Override public CompletableFuture<Double> balance(UUID id) { return CompletableFuture.completedFuture(AddonAApi.baseBonus()); }
                                    @Override public CompletableFuture<BankResult> deposit(UUID id, UUID a, double amt, String r) { return CompletableFuture.completedFuture(new BankResult(true, amt, "OK")); }
                                    @Override public CompletableFuture<BankResult> withdraw(UUID id, UUID a, double amt, String r) { return CompletableFuture.completedFuture(new BankResult(true, 0, "OK")); }
                                }, ServicePriority.LOW);
                                ctx.registerPlaceholder("bank", (p, isl, key) -> "base-" + key);
                            }
                        }
                        """
                ),
                List.of()
        );

        // Compile Addon B depending on Addon A: calls AddonAApi.baseBonus(), overrides bank at HIGH priority, registers action hint
        Path jarB = buildAddonJar(tmp, "addon-b",
                """
                id: addon-b
                name: AddonB
                version: 1.0.0
                apiVersion: "1.0"
                main: test.addonb.AddonBMain
                depend:
                  - addon-a
                """,
                Map.of(
                        "test/addonb/AddonBMain.java",
                        """
                        package test.addonb;
                        import com.aether.extension.ServicePriority;
                        import com.aether.sky.api.addon.AddonContext;
                        import com.aether.sky.api.addon.AetherAddon;
                        import com.aether.sky.api.hint.ActionHintRegistry;
                        import com.aether.sky.api.spi.IslandBankService;
                        import test.addona.AddonAApi;
                        import java.util.UUID;
                        import java.util.concurrent.CompletableFuture;

                        public final class AddonBMain extends AetherAddon {
                            @Override
                            public void onEnable(AddonContext ctx) {
                                double boosted = AddonAApi.baseBonus() + 250.0;
                                ctx.registerService(IslandBankService.class, new IslandBankService() {
                                    @Override public boolean isAvailable() { return true; }
                                    @Override public CompletableFuture<Double> balance(UUID id) { return CompletableFuture.completedFuture(boosted); }
                                    @Override public CompletableFuture<BankResult> deposit(UUID id, UUID a, double amt, String r) { return CompletableFuture.completedFuture(new BankResult(true, amt, "OK")); }
                                    @Override public CompletableFuture<BankResult> withdraw(UUID id, UUID a, double amt, String r) { return CompletableFuture.completedFuture(new BankResult(true, 0, "OK")); }
                                }, ServicePriority.HIGH);
                                ctx.registerActionHint(ActionHintRegistry.RESET_ISLAND,
                                        ac -> new ActionHintRegistry.ActionHint("addon-b", 50.0, "$50", null, null, false));
                                ctx.registerPlaceholder("boost", (p, isl, key) -> String.valueOf((int) boosted));
                            }
                        }
                        """
                ),
                List.of(jarA)
        );

        Files.copy(jarA, addonsDir.resolve("addon-a.jar"));
        Files.copy(jarB, addonsDir.resolve("addon-b.jar"));

        ServiceRegistry services = ServiceRegistry.create();
        ActionHintRegistryImpl hints = new ActionHintRegistryImpl();
        SpatialIndex spatial = mock(SpatialIndex.class);
        WorldManager worlds = mock(WorldManager.class);
        AddonManager[] mgrRef = new AddonManager[1];
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.services()).thenReturn(services);
        when(api.actionHints()).thenReturn(hints);
        when(api.syncBus()).thenReturn(new com.aether.sky.core.sync.NoOpClusterSyncBus("test"));
        when(api.worlds()).thenReturn(worlds);
        when(api.spatial()).thenReturn(spatial);

        Plugin hostPlugin = mock(Plugin.class);
        ConfigManager cm = ConfigManager.builder().format(YamlFormat.create()).build();
        AddonManagerImpl manager = new AddonManagerImpl(
                hostPlugin, addonsDir, cm, api, new CommandRegistrarImpl(), ComponentLogger.logger("Test")
        );
        mgrRef[0] = manager;
        IslandContextResolverImpl ctxResolver = new IslandContextResolverImpl(spatial, worlds, manager, () -> null);
        PlaceholderRegistryImpl placeholders = new PlaceholderRegistryImpl("1.0", ctxResolver);
        IslandCommandRegistryImpl cmdReg = new IslandCommandRegistryImpl(manager);
        when(api.placeholders()).thenReturn(placeholders);
        when(api.commandRegistry()).thenReturn(cmdReg);
        when(api.contextResolver()).thenReturn(ctxResolver);

        manager.discoverAndLoadAll();
        manager.enableAll();

        // Addon B loaded Addon A's class across DAG classloaders and overrode BankService at HIGH priority
        assertEquals(2, manager.addons().size());
        IslandBankService activeBank = services.find(IslandBankService.class).orElseThrow();
        assertEquals(350.0, activeBank.balance(UUID.randomUUID()).join());
        assertEquals("350", placeholders.resolve(null, "boost"));
        assertEquals("base-bal", placeholders.resolve(null, "bank_bal"));
        Player p = mock(Player.class);
        assertEquals(1, hints.collect(ActionHintRegistry.ActionContext.of(ActionHintRegistry.RESET_ISLAND, p, null, null)).size());

        // Unloading Addon B cleanly removes its service, placeholder, and action hint, falling back to Addon A!
        assertTrue(manager.unloadAddon("addon-b"));
        assertEquals(100.0, services.find(IslandBankService.class).orElseThrow().balance(UUID.randomUUID()).join());
        assertNull(placeholders.resolve(null, "boost"));
        assertEquals("base-bal", placeholders.resolve(null, "bank_bal"));
        assertTrue(hints.collect(ActionHintRegistry.ActionContext.of(ActionHintRegistry.RESET_ISLAND, p, null, null)).isEmpty());

        manager.disableAll();
        assertTrue(services.find(IslandBankService.class).isEmpty());
        assertTrue(placeholders.namespaces().isEmpty());
    }

    @Test
    void customClusterChannelsNamespacedMigrationsPlayerMetaAndCustomAuditWorkEndToEnd(@TempDir Path tmp) throws Exception {
        DatabaseConfig dbCfg = new DatabaseConfig(
                "SQLITE", "sky.db", "localhost", 3306, "sky", "u", "p", "asky_",
                false, true, 4, 1200L
        );
        var io = Executors.newSingleThreadExecutor();
        try (HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tmp, io)) {
            // 1. Addon isolated DDL migration via DatabaseService.migrate
            int v = storage.migrate("as_warps", List.of(
                    new DatabaseService.SchemaMigrationStep() {
                        @Override public int version() { return 1; }
                        @Override public void apply(java.sql.Connection conn, DatabaseService.SqlDialectKind dialect, String prefix) throws java.sql.SQLException {
                            try (Statement st = conn.createStatement()) {
                                st.execute("CREATE TABLE " + prefix + "custom_warps (id INT PRIMARY KEY, label VARCHAR(64))");
                            }
                        }
                    }
            ));
            assertEquals(1, v);

            // 2. PlayerMetaContainer write-behind persistence & hydration
            PlayerDataServiceImpl pds = new PlayerDataServiceImpl(storage);
            UUID pid = UUID.randomUUID();
            PlayerMetaKey<Boolean> flyKey = PlayerMetaKey.ofBoolean(new NamespacedKey("as_perks", "fly"));
            pds.meta(pid).set(flyKey, true);
            storage.flushAllSync();

            PlayerDataServiceImpl pdsReloaded = new PlayerDataServiceImpl(storage);
            pdsReloaded.loadHydrated(List.of());
            assertEquals(Optional.of(true), pdsReloaded.meta(pid).get(flyKey));

            // 3. Open NamespacedKey AuditLogService
            AuditLogServiceImpl audit = new AuditLogServiceImpl(storage);
            audit.initializeSequenceSync();
            UUID islandId = UUID.randomUUID();
            NamespacedKey bankDeposit = new NamespacedKey("as_bank", "deposit");
            audit.record(islandId, AuditAction.CREATE, pid, null, "starter").join();
            audit.recordCustom(islandId, bankDeposit, pid, null, "amount=500").join();

            List<AuditEntry> entries = audit.listRecent(islandId, 10).join();
            assertEquals(2, entries.size());
            assertEquals(bankDeposit, entries.getFirst().actionKey());
            assertEquals(AuditAction.CUSTOM, entries.getFirst().action());
            assertEquals(AuditAction.CREATE, entries.get(1).action());

            // 4. Open NamespacedKey ClusterSyncBus custom topic across nodes
            SqlClusterSyncBus node1 = new SqlClusterSyncBus(storage, "node-1", 60);
            SqlClusterSyncBus node2 = new SqlClusterSyncBus(storage, "node-2", 60);
            node1.initializeCursorSync();
            node2.initializeCursorSync();

            NamespacedKey levelChannel = new NamespacedKey("as_level", "updated");
            List<ClusterSyncBus.CustomSyncMessage> received = new CopyOnWriteArrayList<>();
            AutoCloseable sub = node2.subscribeCustom(levelChannel, received::add);

            node1.publishCustom(levelChannel, islandId, pid, "level=42").join();
            assertEquals(1, node2.pollOnce().join());
            assertEquals(1, received.size());
            assertEquals(levelChannel, received.getFirst().channel());
            assertEquals("level=42", received.getFirst().payload());
            assertEquals("node-1", received.getFirst().sourceNode());

            sub.close();
        } finally {
            io.shutdownNow();
        }
    }

    @Test
    void islandContextResolverIsDeterministicAcrossMultipleGameModes() {
        SpatialIndex spatial = mock(SpatialIndex.class);
        WorldManager worlds = mock(WorldManager.class);
        AddonManager addons = mock(AddonManager.class);

        UUID pid = UUID.randomUUID();
        Island classicIsl = mock(Island.class);
        Island oneblockIsl = mock(Island.class);
        when(classicIsl.gameModeId()).thenReturn("classic");
        when(oneblockIsl.gameModeId()).thenReturn("oneblock");
        when(spatial.getIslandByMember(pid, "classic")).thenReturn(Optional.of(classicIsl));
        when(spatial.getIslandByMember(pid, "oneblock")).thenReturn(Optional.of(oneblockIsl));
        when(spatial.getIslandsByMember(pid)).thenReturn(List.of(classicIsl, oneblockIsl));

        World obWorld = mock(World.class);
        when(obWorld.getName()).thenReturn("oneblock_world");
        World lobbyWorld = mock(World.class);
        when(lobbyWorld.getName()).thenReturn("lobby");
        when(worlds.gameModeForWorld("oneblock_world")).thenReturn(Optional.of("oneblock"));
        when(worlds.gameModeForWorld("lobby")).thenReturn(Optional.empty());

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(pid);
        when(player.getWorld()).thenReturn(obWorld);

        IslandContextResolverImpl resolver = new IslandContextResolverImpl(spatial, worlds, addons, () -> "classic");

        // 1. Explicit gameMode wins over current world
        assertEquals(Optional.of(classicIsl), resolver.resolveForPlayer(player, "classic"));
        // 2. Current world gameMode wins when no explicit mode given
        assertEquals(Optional.of(oneblockIsl), resolver.resolveForPlayer(player, null));
        // 3. Outside island worlds, configured default gameMode wins (never arbitrary findFirst)
        when(player.getWorld()).thenReturn(lobbyWorld);
        assertEquals(Optional.of(classicIsl), resolver.resolveForPlayer(player, null));

        // 4. PlaceholderRegistry honors gm_<mode>_<ns>_<key>
        PlaceholderRegistryImpl placeholders = new PlaceholderRegistryImpl("1.0", resolver);
        OfflinePlayer offline = mock(OfflinePlayer.class);
        when(offline.getPlayer()).thenReturn(player);
        when(offline.getUniqueId()).thenReturn(pid);
        placeholders.register("modecheck", "test", (op, isl, key) -> isl != null ? isl.gameModeId() + ":" + key : "none");

        assertEquals("classic:val", placeholders.resolve(offline, "modecheck_val"));
        assertEquals("oneblock:val", placeholders.resolve(offline, "gm_oneblock_modecheck_val"));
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
        assertEquals(0, compiler.run(null, null, null, args.toArray(String[]::new)), "Failed compiling " + name);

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
