package com.aether.sky.addon.biomes;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.island.IslandMetaContainer;
import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldManager;
import com.aether.sky.api.world.WorldSpec;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BiomesAddonTest {

    private static final Pattern LANG_PATTERN = Pattern.compile("[<{]lang:(?:as_biomes:)?([a-zA-Z0-9._-]+)[>}]");

    // ------------------------------------------------------------------
    // BiomeBounds geometry & 4x4x4 cell boundary tests
    // ------------------------------------------------------------------

    @Test
    void boundsClipChunkAndRangeInsideIslandProtection() {
        IslandGeometry geom = mockGeom("skyblock_world", 100, 64, 100, 20, 100);
        // Island X/Z: [80..120]

        BiomeBounds island = BiomeBounds.forIsland(geom, -64, 319);
        assertEquals(80, island.minX());
        assertEquals(120, island.maxX());
        assertEquals(80, island.minZ());
        assertEquals(120, island.maxZ());
        assertEquals(-64, island.minY());
        assertEquals(319, island.maxY());

        // Chunk (4, 5) spans X=[64..79], Z=[80..95] -> completely outside X=[80..120]
        assertNull(BiomeBounds.forChunkClipped(geom, 4, 5, -64, 319));

        // Chunk (5, 5) spans X=[80..95], Z=[80..95] -> fully inside
        BiomeBounds insideChunk = BiomeBounds.forChunkClipped(geom, 5, 5, -64, 319);
        assertNotNull(insideChunk);
        assertEquals(80, insideChunk.minX());
        assertEquals(95, insideChunk.maxX());
        assertEquals(1, insideChunk.chunkCount());

        // Chunk (7, 7) spans X=[112..127], Z=[112..127] -> clipped to [112..120]
        BiomeBounds edgeChunk = BiomeBounds.forChunkClipped(geom, 7, 7, -64, 319);
        assertNotNull(edgeChunk);
        assertEquals(112, edgeChunk.minX());
        assertEquals(120, edgeChunk.maxX());
        assertEquals(112, edgeChunk.minZ());
        assertEquals(120, edgeChunk.maxZ());

        // Range centered near border (118, 118) with radius 10 -> [108..128] clipped to [108..120]
        BiomeBounds range = BiomeBounds.forRangeClipped(geom, 118, 118, 10, -64, 319);
        assertNotNull(range);
        assertEquals(108, range.minX());
        assertEquals(120, range.maxX());
        assertEquals(108, range.minZ());
        assertEquals(120, range.maxZ());
    }

    @Test
    void cellAlignmentCoversNonMultipleOfFourEdges() {
        // [2..5] crosses two 4x4 biome cells: cell 0 [0..3] and cell 1 [4..7]
        BiomeBounds b = new BiomeBounds(2, 5, -64, 319, 2, 5);
        assertEquals(0, b.minCellX());
        assertEquals(1, b.maxCellX());
        assertEquals(2, b.clampXForCell(0));
        assertEquals(4, b.clampXForCell(1));
        assertEquals(-16, b.minCellY());
        assertEquals(79, b.maxCellY());
    }

    // ------------------------------------------------------------------
    // BiomeCatalog & BiomesConfig pricing / dimension / namespace tests
    // ------------------------------------------------------------------

    @Test
    void catalogFiltersByDimensionSupportsCustomNamespacesAndComputesScopeCost() {
        Map<String, BiomesConfig.BiomeEntryConfig> customMap = new LinkedHashMap<>(BiomesConfig.defaultCatalog());
        customMap.put("terralith:sakura_grove", new BiomesConfig.BiomeEntryConfig(
                "<light_purple>Sakura Grove", List.of("<gray>Custom datapack biome"),
                "CHERRY_LEAVES", 1200.0, "aethersky.biomes.custom.sakura", List.of("NORMAL")
        ));
        BiomesConfig cfg = configWith(BiomesConfig.EngineMode.AUTO, 500.0, customMap);

        BiomeCatalog catalog = BiomeCatalog.fromConfig(cfg);
        assertTrue(catalog.allEntries().size() >= 26);

        var sakura = catalog.find(NamespacedKey.fromString("terralith:sakura_grove")).orElseThrow();
        assertEquals("terralith:sakura_grove", sakura.shortOrFullKey());
        assertEquals(1200.0, catalog.computeCost(cfg, sakura, BiomeScope.ISLAND), 0.001);
        assertEquals(300.0, catalog.computeCost(cfg, sakura, BiomeScope.CHUNK), 0.001);
        assertEquals(600.0, catalog.computeCost(cfg, sakura, BiomeScope.RANGE), 0.001);

        var plains = catalog.find(NamespacedKey.minecraft("plains")).orElseThrow();
        assertEquals("plains", plains.shortOrFullKey());
        assertEquals(500.0, catalog.computeCost(cfg, plains, BiomeScope.ISLAND), 0.001);
        assertEquals(125.0, catalog.computeCost(cfg, plains, BiomeScope.CHUNK), 0.001);

        // Dimension filtering separates Overworld / Nether / End biomes
        List<BiomeCatalog.CatalogEntry> netherEntries = catalog.entriesForEnvironment(World.Environment.NETHER);
        assertTrue(netherEntries.stream().anyMatch(e -> e.key().equals(NamespacedKey.minecraft("crimson_forest"))));
        assertTrue(netherEntries.stream().noneMatch(e -> e.key().equals(NamespacedKey.minecraft("plains"))));

        List<BiomeCatalog.CatalogEntry> endEntries = catalog.entriesForEnvironment(World.Environment.THE_END);
        assertTrue(endEntries.stream().anyMatch(e -> e.key().equals(NamespacedKey.minecraft("the_end"))));
        assertTrue(endEntries.stream().noneMatch(e -> e.key().equals(NamespacedKey.minecraft("crimson_forest"))));
    }

    // ------------------------------------------------------------------
    // BiomeService orchestration, cause isolation, economy & fallback tests
    // ------------------------------------------------------------------

    @Test
    void systemBlueprintAndAdminCausesNeverChargeEconomyOrSetCooldown() {
        TestHarness h = new TestHarness(configWith(BiomesConfig.EngineMode.AUTO, 1000.0, BiomesConfig.defaultCatalog()));

        // SYSTEM_BLUEPRINT bypasses economy even when owner has 0 balance
        BiomeChangeResult sysRes = h.service.applySystemDefaultBiome(
                h.island, World.Environment.NORMAL, NamespacedKey.minecraft("cherry_grove")
        ).join();
        assertTrue(sysRes.isSuccess());
        assertEquals("fawe", sysRes.backendId());
        verify(h.economy, never()).charge(any());
        verify(h.cooldowns, never()).setCooldown(any(), any(), any());
        verify(h.auditLog, never()).recordCustom(any(), any(), any(), any(), any());
        assertEquals("minecraft:cherry_grove", h.metaStore.get(BiomesFlags.BIOME_NORMAL.key().asString()));

        // ADMIN bypasses economy, cooldown, and whitelist (e.g. non-catalog biome)
        BiomeChangeResult adminRes = h.service.changeBiomeAsAdmin(
                null, h.island, World.Environment.NORMAL,
                NamespacedKey.minecraft("deep_dark"), BiomeScope.ISLAND, null, 0
        ).join();
        assertTrue(adminRes.isSuccess());
        verify(h.economy, never()).charge(any());
        verify(h.auditLog, times(1)).recordCustom(eq(h.island.id()), eq(BiomesFlags.AUDIT_BIOME_CHANGE), isNull(), isNull(), contains("deep_dark"));
    }

    @Test
    void postCreateSkipsRedundantOverwriteWhenCopyBiomesMatchesWorldDefault() {
        TestHarness h = new TestHarness(configWith(BiomesConfig.EngineMode.AUTO, 1000.0, BiomesConfig.defaultCatalog()));

        // 1. Fresh create with defaultBiome = "plains" == primaryWorldSpec.defaultBiome() and copyBiomes = true
        BlueprintBundle plainsBundle = bundleWithBiome("classic", "plains", SchematicPasteOptions.DEFAULT);
        IslandPostCreateEvent createSame = new IslandPostCreateEvent(
                UUID.randomUUID(), h.island, Map.of("blueprint:bundle", plainsBundle), false);
        h.service.onIslandPostCreate(createSame);
        assertEquals(0, h.faweCalls.get(), "Should not clobber schematic biomes when defaultBiome matches void generator biome");
        assertEquals("minecraft:plains", h.metaStore.get(BiomesFlags.BIOME_NORMAL.key().asString()));

        // 2. Fresh create with custom defaultBiome = "desert" != "plains" -> applies silently via SYSTEM_BLUEPRINT
        BlueprintBundle desertBundle = bundleWithBiome("desert_island", "desert", SchematicPasteOptions.DEFAULT);
        IslandPostCreateEvent createDesert = new IslandPostCreateEvent(
                UUID.randomUUID(), h.island, Map.of("blueprint:bundle", desertBundle), false);
        h.service.onIslandPostCreate(createDesert);
        assertEquals(1, h.faweCalls.get());
        assertEquals("minecraft:desert", h.metaStore.get(BiomesFlags.BIOME_NORMAL.key().asString()));
        verify(h.economy, never()).charge(any());

        // 3. Reset clears old biome metadata and applies new blueprint default silently
        h.metaStore.put(BiomesFlags.BIOME_NETHER.key().asString(), "minecraft:crimson_forest");
        IslandPostResetEvent resetEvent = new IslandPostResetEvent(
                UUID.randomUUID(), h.island, h.ownerId, Map.of("blueprint:bundle", plainsBundle), false);
        h.service.onIslandPostReset(resetEvent);
        assertNull(h.metaStore.get(BiomesFlags.BIOME_NETHER.key().asString()));
        assertEquals(2, h.faweCalls.get());
        verify(h.economy, never()).charge(any());
    }

    @Test
    void playerChangeChargesScopeCostAndRefundsOnEngineFailure() {
        TestHarness h = new TestHarness(configWith(BiomesConfig.EngineMode.AUTO, 1000.0, BiomesConfig.defaultCatalog()));

        // CHUNK scope costs 0.25 * 1000 = 250.0
        BiomeChangeResult ok = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("cherry_grove"), BiomeScope.CHUNK, 0
        ).join();
        assertTrue(ok.isSuccess());
        assertEquals(BiomeScope.CHUNK, ok.scope());
        verify(h.economy).charge(argThat(request -> request.amountScaled() == 25_000 && h.ownerId.equals(request.actorId())));
        // CHUNK scope should NOT overwrite whole-island biome meta
        assertNull(h.metaStore.get(BiomesFlags.BIOME_NORMAL.key().asString()));
        verify(h.cooldowns).setCooldown(eq(h.ownerId), eq("as_biomes:change"), any());

        // Engine failure must refund charged amount!
        h.failNextMutation = true;
        BiomeChangeResult failed = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("plains"), BiomeScope.RANGE, 8
        ).join();
        assertEquals(BiomeChangeResult.Status.ERROR, failed.status());
        verify(h.economy).charge(argThat(request -> request.amountScaled() == 50_000 && h.ownerId.equals(request.actorId())));
        verify(h.economy).refund(argThat(receipt -> receipt.personalChargedScaled() == 50_000 && h.ownerId.equals(receipt.personalPayerId())), anyString());
    }

    @Test
    void playerValidationBlocksDimensionMismatchInvalidRadiusAndConcurrentLock() {
        TestHarness h = new TestHarness(BiomesConfig.DEFAULTS);

        // Unknown biome key -> UNKNOWN_BIOME
        BiomeChangeResult unknownErr = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("nonexistent_biome"), BiomeScope.ISLAND, 0
        ).join();
        assertEquals(BiomeChangeResult.Status.UNKNOWN_BIOME, unknownErr.status());

        // Nether biome in Overworld -> DIMENSION_MISMATCH
        BiomeChangeResult dimErr = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("crimson_forest"), BiomeScope.ISLAND, 0
        ).join();
        assertEquals(BiomeChangeResult.Status.DIMENSION_MISMATCH, dimErr.status());

        // Radius out of range -> INVALID_RADIUS
        BiomeChangeResult radErr = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("plains"), BiomeScope.RANGE, 999
        ).join();
        assertEquals(BiomeChangeResult.Status.INVALID_RADIUS, radErr.status());

        // Concurrent lock -> IN_PROGRESS while first mutation is still running
        CompletableFuture<BiomeMutationEngine.MutationStats> gate = new CompletableFuture<>();
        h.pendingGate.set(gate);
        CompletableFuture<BiomeChangeResult> first = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("plains"), BiomeScope.ISLAND, 0
        );
        BiomeChangeResult second = h.service.changeBiomeAsPlayer(
                h.ownerPlayer, h.island, NamespacedKey.minecraft("desert"), BiomeScope.ISLAND, 0
        ).join();
        assertEquals(BiomeChangeResult.Status.IN_PROGRESS, second.status());

        gate.complete(new BiomeMutationEngine.MutationStats("fawe", 4, 5));
        assertTrue(first.join().isSuccess());
    }

    @Test
    void engineRoutingFallsBackToNativeOnFoliaOrWhenConfigured() {
        TestHarness h = new TestHarness(BiomesConfig.DEFAULTS);
        assertEquals("fawe", h.service.activeBackendId());

        // On Folia, FAWE is skipped -> falls back to native-folia
        when(h.api.isFolia()).thenReturn(true);
        assertEquals("native-folia", h.service.activeBackendId());

        // Explicit NATIVE_FOLIA mode on Paper
        when(h.api.isFolia()).thenReturn(false);
        h.configRef.set(configWith(BiomesConfig.EngineMode.NATIVE_FOLIA, 0.0, BiomesConfig.defaultCatalog()));
        assertEquals("native-folia", h.service.activeBackendId());
    }

    private static BiomesConfig configWith(
            BiomesConfig.EngineMode mode,
            double defaultCost,
            Map<String, BiomesConfig.BiomeEntryConfig> catalog
    ) {
        return new BiomesConfig(
                mode, false, false, 4, false, true,
                BiomeScope.ISLAND, 16, 64, true, 30,
                defaultCost,
                1.0, 0.25, 0.5, true, null, null, catalog
        );
    }

    private static BlueprintBundle bundleWithBiome(String id, String defaultBiome, SchematicPasteOptions pasteOptions) {
        return new BlueprintBundle(
                id, id, List.of(), "GRASS_BLOCK", -1, Map.of(),
                false, null, 0.0, 0, true,
                0.0, 0.0, 0.0, 0f, 0f, false,
                defaultBiome, pasteOptions, List.of(), 0, 0, Map.of()
        );
    }

    private static IslandGeometry mockGeom(String world, int cx, int cy, int cz, int radius, int maxRadius) {
        IslandGeometry geom = mock(IslandGeometry.class);
        when(geom.primaryWorld()).thenReturn(world);
        when(geom.centerX()).thenReturn(cx);
        when(geom.centerY()).thenReturn(cy);
        when(geom.centerZ()).thenReturn(cz);
        when(geom.protectionRadius()).thenReturn(radius);
        when(geom.maxRadius()).thenReturn(maxRadius);
        when(geom.minBlockX()).thenReturn(cx - radius);
        when(geom.maxBlockX()).thenReturn(cx + radius);
        when(geom.minBlockZ()).thenReturn(cz - radius);
        when(geom.maxBlockZ()).thenReturn(cz + radius);
        when(geom.contains(anyInt(), anyInt())).thenAnswer(inv -> {
            int bx = inv.getArgument(0);
            int bz = inv.getArgument(1);
            return Math.abs(bx - cx) <= radius && Math.abs(bz - cz) <= radius;
        });
        return geom;
    }

    // ------------------------------------------------------------------
    // Declarative GUI & Lang bundle integrity tests
    // ------------------------------------------------------------------

    @Test
    void biomesMenuYamlParsesCleanlyAndAllLangKeysExistInZhAndEn() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Set<String> zhKeys = loadFlattenedKeys(manager, "lang/zh_CN.yml");
        Set<String> enKeys = loadFlattenedKeys(manager, "lang/en_US.yml");

        // Ensure command localization keys exist in both bundles
        assertTrue(zhKeys.contains("biomes.cmd-desc"));
        assertTrue(enKeys.contains("biomes.cmd-desc"));
        assertTrue(zhKeys.contains("biomes.admin-cmd-desc"));
        assertTrue(enKeys.contains("biomes.admin-cmd-desc"));
        assertEquals(zhKeys, enKeys, "zh_CN.yml and en_US.yml must have identical key sets");

        MenuRegistry registry = new MenuRegistry();
        for (String action : List.of(
                "biomes:mode-island", "biomes:mode-chunk", "biomes:mode-range",
                "biomes:range-input", "biomes:apply", "biomes:back-main"
        )) {
            registry.registerAction(action, ctx -> {});
        }
        registry.registerDataSource("biomes:catalog",
                MenuDataSource.ofList((p, s) -> List.of(), (p, s, o) -> EntryData.builder(s).build()));

        try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/biomes.yml")) {
            assertNotNull(in, "Missing bundled resource menus/biomes.yml");
            ConfigDiagnostics diag = new ConfigDiagnostics();
            ConfigSection section = manager.parseSection("biomes.yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
            assertFalse(diag.hasErrors(), () -> "YAML errors in biomes.yml: " + diag.formatAll());
            MenuSpec spec = MenuParser.parse("biomes", section);
            assertNotNull(spec);
            assertEquals(6, spec.layout().size());

            List<String> warnings = registry.validateMenuSpec(spec, Set.of("biomes"));
            assertTrue(warnings.isEmpty(), () -> "Menu validation warnings: " + warnings);

            List<String> missing = new ArrayList<>();
            checkLangReferences(spec, zhKeys, enKeys, missing);
            assertTrue(missing.isEmpty(), () -> "Missing lang keys referenced by menus/biomes.yml: " + missing);
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static Set<String> loadFlattenedKeys(ConfigManager manager, String resource) throws Exception {
        try (InputStream in = BiomesAddonTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Missing resource: " + resource);
            ConfigDiagnostics diag = new ConfigDiagnostics();
            ConfigSection root = manager.parseSection(resource, new InputStreamReader(in, StandardCharsets.UTF_8), diag);
            assertFalse(diag.hasErrors(), () -> "YAML errors in " + resource + ": " + diag.formatAll());
            Set<String> keys = new HashSet<>();
            flatten("", root, keys);
            return keys;
        }
    }

    private static void flatten(String prefix, ConfigSection section, Set<String> out) {
        for (String key : section.keys()) {
            String full = prefix.isEmpty() ? key : prefix + "." + key;
            if (section.isSection(key)) {
                flatten(full, section.section(key), out);
            } else {
                out.add(full);
            }
        }
    }

    private static void checkLangReferences(MenuSpec spec, Set<String> zhKeys, Set<String> enKeys, List<String> missing) {
        for (String title : spec.titles()) {
            scanLang(title, zhKeys, enKeys, missing);
        }
        for (MenuIconSpec icon : spec.icons().values()) {
            scanIcon(icon, zhKeys, enKeys, missing);
        }
    }

    private static void scanIcon(MenuIconSpec icon, Set<String> zhKeys, Set<String> enKeys, List<String> missing) {
        if (icon.display() != null) {
            scanLang(icon.display().name(), zhKeys, enKeys, missing);
            for (String line : icon.display().lore()) {
                scanLang(line, zhKeys, enKeys, missing);
            }
        }
        for (MenuIconSpec sub : icon.subIcons()) {
            scanIcon(sub, zhKeys, enKeys, missing);
        }
    }

    private static void scanLang(String text, Set<String> zhKeys, Set<String> enKeys, List<String> missing) {
        if (text == null || text.isEmpty()) return;
        Matcher m = LANG_PATTERN.matcher(text);
        while (m.find()) {
            String key = m.group(1);
            if (key.startsWith("ui.")) {
                continue; // Core AS-UI shared pagination keys
            }
            if (!zhKeys.contains(key)) missing.add("zh_CN:" + key);
            if (!enKeys.contains(key)) missing.add("en_US:" + key);
        }
    }

    private static final class TestHarness {
        final AetherSkyProvider api = mock(AetherSkyProvider.class);
        final EconomyService economy = mock(EconomyService.class);
        final CooldownService cooldowns = mock(CooldownService.class);
        final AuditLogService auditLog = mock(AuditLogService.class);
        final WorldManager worlds = mock(WorldManager.class);
        final AddonManager addons = mock(AddonManager.class);
        final GameModeAddon gameMode = mock(GameModeAddon.class);
        final Island island = mock(Island.class);
        final IslandMetaContainer islandMeta = mock(IslandMetaContainer.class);
        final IslandPermissionView islandPerms = mock(IslandPermissionView.class);
        final World world = mock(World.class);
        final Player ownerPlayer = mock(Player.class);
        final UUID ownerId = UUID.randomUUID();
        final UUID islandId = UUID.randomUUID();
        final Map<String, Object> metaStore = new HashMap<>();
        final AtomicReference<BiomesConfig> configRef;
        final AtomicInteger faweCalls = new AtomicInteger();
        final AtomicInteger nativeCalls = new AtomicInteger();
        final AtomicReference<CompletableFuture<BiomeMutationEngine.MutationStats>> pendingGate = new AtomicReference<>();
        volatile boolean failNextMutation = false;
        final BiomeService service;

        @SuppressWarnings("unchecked")
        TestHarness(BiomesConfig initialConfig) {
            this.configRef = new AtomicReference<>(initialConfig);
            when(api.economy()).thenReturn(economy);
            when(api.cooldowns()).thenReturn(cooldowns);
            when(api.auditLog()).thenReturn(auditLog);
            when(api.worlds()).thenReturn(worlds);
            when(api.addons()).thenReturn(addons);
            when(api.isFolia()).thenReturn(false);
            when(api.isBypassing(any())).thenReturn(false);

            when(economy.isAvailable()).thenReturn(true);
            when(economy.formatScaled(anyLong())).thenAnswer(inv -> "$" + inv.getArgument(0));
            when(economy.charge(any())).thenAnswer(inv -> {
                EconomyService.ChargeRequest request = inv.getArgument(0);
                if (request.amountScaled() == 0 || request.adminBypass()) {
                    return new EconomyService.ChargeResult(EconomyService.ChargeStatus.FREE, null, "");
                }
                return new EconomyService.ChargeResult(EconomyService.ChargeStatus.CHARGED,
                        new EconomyService.ChargeReceipt(request.reasonCode(), request.island().id(), request.actorId(), 0,
                                request.actorId(), request.amountScaled()), "$" + request.amountScaled());
            });
            when(cooldowns.remainingSeconds(any(), any())).thenReturn(0L);
            when(worlds.worldsForGameMode(anyString())).thenReturn(Set.of("skyblock_world"));

            when(addons.getGameMode("skyblock")).thenReturn(Optional.of(gameMode));
            when(gameMode.primaryWorldSpec()).thenReturn(
                    WorldSpec.voidWorld("skyblock_world", World.Environment.NORMAL, "plains"));

            when(world.getName()).thenReturn("skyblock_world");
            when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
            when(world.getMinHeight()).thenReturn(-64);
            when(world.getMaxHeight()).thenReturn(320);

            IslandGeometry geom = mockGeom("skyblock_world", 0, 64, 0, 50, 100);
            when(island.id()).thenReturn(islandId);
            when(island.owner()).thenReturn(ownerId);
            when(island.gameModeId()).thenReturn("skyblock");
            when(island.geometry()).thenReturn(geom);
            when(island.meta()).thenReturn(islandMeta);
            when(island.permissions()).thenReturn(islandPerms);

            doAnswer(inv -> {
                IslandMetaKey<?> key = inv.getArgument(0);
                metaStore.put(key.key().asString(), inv.getArgument(1));
                return null;
            }).when(islandMeta).set(any(IslandMetaKey.class), any());
            doAnswer(inv -> {
                IslandMetaKey<?> key = inv.getArgument(0);
                metaStore.remove(key.key().asString());
                return null;
            }).when(islandMeta).remove(any(IslandMetaKey.class));
            when(islandMeta.get(any(IslandMetaKey.class))).thenAnswer(inv -> {
                IslandMetaKey<?> key = inv.getArgument(0);
                return Optional.ofNullable(metaStore.get(key.key().asString()));
            });

            when(ownerPlayer.getUniqueId()).thenReturn(ownerId);
            when(ownerPlayer.getLocation()).thenReturn(new Location(world, 0.5, 65.0, 0.5));
            when(ownerPlayer.hasPermission(anyString())).thenReturn(false);
            when(ownerPlayer.hasPermission(BiomesFlags.PERM_USE)).thenReturn(true);
            when(ownerPlayer.hasPermission(BiomesFlags.PERM_SCOPE_ISLAND)).thenReturn(true);
            when(ownerPlayer.hasPermission(BiomesFlags.PERM_SCOPE_CHUNK)).thenReturn(true);
            when(ownerPlayer.hasPermission(BiomesFlags.PERM_SCOPE_RANGE)).thenReturn(true);

            BiomeMutationEngine fakeFawe = new BiomeMutationEngine() {
                @Override
                public String backendId() {
                    return "fawe";
                }

                @Override
                public boolean isAvailable(boolean isFolia, BiomesConfig config) {
                    return !isFolia;
                }

                @Override
                public CompletableFuture<MutationStats> applyBiome(World w, BiomeBounds bounds, Biome biome, NamespacedKey key, BiomeScope scope, BiomesConfig config) {
                    faweCalls.incrementAndGet();
                    if (failNextMutation) {
                        failNextMutation = false;
                        return CompletableFuture.failedFuture(new IllegalStateException("simulated FAWE failure"));
                    }
                    CompletableFuture<MutationStats> g = pendingGate.getAndSet(null);
                    if (g != null) {
                        return g;
                    }
                    return CompletableFuture.completedFuture(new MutationStats("fawe", bounds.chunkCount(), 3));
                }
            };

            BiomeMutationEngine fakeNative = new BiomeMutationEngine() {
                @Override
                public String backendId() {
                    return "native-folia";
                }

                @Override
                public boolean isAvailable(boolean isFolia, BiomesConfig config) {
                    return true;
                }

                @Override
                public CompletableFuture<MutationStats> applyBiome(World w, BiomeBounds bounds, Biome biome, NamespacedKey key, BiomeScope scope, BiomesConfig config) {
                    nativeCalls.incrementAndGet();
                    return CompletableFuture.completedFuture(new MutationStats("native-folia", bounds.chunkCount(), 12));
                }
            };

            this.service = new BiomeService(
                    api,
                    configRef::get,
                    fakeFawe,
                    fakeNative,
                    key -> null,
                    key -> key != null && !"nonexistent_biome".equals(key.value()),
                    name -> "skyblock_world".equals(name) ? world : null
            );
        }
    }
}
