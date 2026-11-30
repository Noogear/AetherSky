package com.aether.sky.core.blueprint;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.blueprint.SchematicParser;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.config.ProtectionRulesConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlueprintAndConfigCoverageTest {

    @Test
    void coreAndProtectionConfigsExposeNewSectionsWithDefaults(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path configPath = tempDir.resolve("config.yml");
        CoreConfig cfg = manager.load(CoreConfig.class, configPath).get();
        assertTrue(Files.exists(configPath));
        assertTrue(cfg.effectiveEconomy().enabled());
        assertEquals(0.0, cfg.effectiveEconomy().createIslandCost());
        assertTrue(cfg.effectiveBlueprints().previewEnabled());
        assertEquals(60, cfg.effectiveBlueprints().previewDurationSeconds());
        assertTrue(cfg.effectiveBlueprints().previewUseHologramModel());
        assertEquals(4, cfg.effectiveBlueprints().previewModelTargetSize());
        assertTrue(cfg.effectiveBlueprints().previewModelRotate());
        assertEquals(8, cfg.worldEngine().nativePasteTimeBudgetMs());
        assertEquals(48.0, cfg.effectiveVisuals().hologramViewDistance());
        assertEquals(48.0, cfg.effectiveVisuals().npcViewDistance());
        assertTrue(cfg.effectiveAddons().extractBundledAddons());

        Path rulesPath = tempDir.resolve("settings/protection_rules.yml");
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("settings/protection_rules.yml")) {
            assertNotNull(in, "Default protection-rules.yml resource must exist");
            Files.createDirectories(rulesPath.getParent()); Files.copy(in, rulesPath);
        }
        ProtectionRulesConfig rules = manager.load(ProtectionRulesConfig.class, rulesPath).get();
        assertNotNull(rules.interactTags());
        assertNotNull(rules.projectileTags());
        assertNotNull(rules.disabledInteractTags());
        assertNotNull(rules.disabledProjectileTags());

        try (InputStream enIn = getClass().getClassLoader().getResourceAsStream("lang/en_US.yml");
             InputStream zhIn = getClass().getClassLoader().getResourceAsStream("lang/zh_CN.yml")) {
            assertNotNull(enIn);
            assertNotNull(zhIn);
            org.yaml.snakeyaml.Yaml yaml = new org.yaml.snakeyaml.Yaml();
            Map<String, Object> enRaw = yaml.load(enIn);
            Map<String, Object> zhRaw = yaml.load(zhIn);
            assertEquals(flattenKeys("", enRaw), flattenKeys("", zhRaw),
                    "Core en_US.yml and zh_CN.yml must have identical flattened keys");
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.Set<String> flattenKeys(String prefix, Map<String, Object> map) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            if (e.getValue() instanceof Map<?, ?> nested) {
                out.addAll(flattenKeys(path, (Map<String, Object>) nested));
            } else {
                out.add(path);
            }
        }
        return out;
    }

    @Test
    void blueprintServiceManagesBundlesSchematicsAndCustomParsers(@TempDir Path tempDir) throws Exception {
        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.gameModes()).thenReturn(List.of());
        when(addonMgr.getGameMode("classic")).thenReturn(Optional.empty());

        WorldEditEngine engine = mock(WorldEditEngine.class);
        Plugin plugin = mock(Plugin.class);

        BlueprintServiceImpl service = new BlueprintServiceImpl(
                plugin,
                tempDir,
                addonMgr,
                () -> engine,
                () -> CoreConfig.BlueprintSection.DEFAULTS,
                null
        );

        BlueprintBundle custom = BlueprintBundle.simple("sky_oak", "sky_oak.schem");
        service.registerBundle("classic", custom);
        assertEquals(1, service.listBundles("classic").size());
        assertTrue(service.getBundle("classic", "sky_oak").isPresent());

        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Files.writeString(schemDir.resolve("one.schem"), "dummy");
        assertTrue(service.resolveSchematicFile(null, "one").isPresent());
        assertEquals(1, service.listSchematicFiles(null).size());
        assertTrue(service.renameSchematicFile(null, "one.schem", "two.schem"));
        assertTrue(service.resolveSchematicFile(null, "two").isPresent());
        assertTrue(service.deleteSchematicFile(null, "two"));
        assertEquals(0, service.listSchematicFiles(null).size());

        SchematicParser parser = new SchematicParser() {
            @Override
            public String id() {
                return "test-parser";
            }

            @Override
            public boolean supports(Path schematicFile) {
                return schematicFile.getFileName().toString().endsWith(".custom");
            }

            @Override
            public CompletableFuture<PasteResult> paste(
                    Path schematicFile,
                    World world,
                    int originX,
                    int originY,
                    int originZ,
                    SchematicPasteOptions options
            ) {
                return CompletableFuture.completedFuture(new PasteResult(0, 0, 0L));
            }
        };
        service.registerParser(parser);
        assertEquals(1, service.parsers().size());
        assertEquals("test-parser", service.parsers().getFirst().id());

        service.unregisterBundle("classic", "sky_oak");
        assertTrue(service.getBundle("classic", "sky_oak").isEmpty());
    }

    @Test
    void radiusBoundsResolveClampsAndGeometryMaxShrinksCurrentRadius() {
        assertEquals(255, RadiusBounds.spacingCap(512));
        RadiusBounds resolved = RadiusBounds.resolve(16, 400, 300, 512);
        assertEquals(16, resolved.min());
        assertEquals(255, resolved.max());
        assertEquals(255, resolved.initial());
        assertTrue(resolved.contains(16));
        assertTrue(resolved.contains(255));
        assertFalse(resolved.contains(15));
        assertFalse(resolved.contains(256));
        assertEquals(16, resolved.clamp(4));
        assertEquals(255, resolved.clamp(300));

        RadiusBounds swapped = RadiusBounds.resolve(100, 10, 64, 512);
        assertEquals(64, swapped.min());
        assertEquals(64, swapped.max());
        assertEquals(64, swapped.initial());

        IslandImpl island = new IslandImpl(
                UUID.randomUUID(),
                "classic",
                Instant.now(),
                IslandStatus.ACTIVE,
                0L,
                "skyblock_world",
                0,
                0,
                0,
                100,
                0,
                512,
                120,
                200,
                UUID.randomUUID(),
                new PermissionRegistryImpl()
        );
        assertEquals(120, island.geometry().protectionRadius());
        assertEquals(200, island.geometry().maxRadius());
        island.geometry().setMaxRadius(90);
        assertEquals(90, island.geometry().maxRadius());
        assertEquals(90, island.geometry().protectionRadius());

        BlueprintBundle richBundle = new BlueprintBundle(
                "sky", "Sky", List.of("Line"), "GRASS_BLOCK", 0,
                Map.of(World.Environment.NORMAL, "sky.schem"),
                false, null, 0.0, 0, true,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, "plains",
                SchematicPasteOptions.DEFAULT.withSignPlaceholders(Map.of("<owner>", "Steve")),
                List.of(), 32, 128,
                Map.of(World.Environment.NORMAL, 96, World.Environment.NETHER, 72)
        );
        assertEquals(96, richBundle.heightFor(World.Environment.NORMAL));
        assertEquals(72, richBundle.heightFor(World.Environment.NETHER));
        assertNull(richBundle.heightFor(World.Environment.THE_END));
        assertEquals("Steve", richBundle.pasteOptions().signPlaceholders().get("<owner>"));

        PasteResult pasteResult = new PasteResult(
                10, 1, 5L, java.util.Set.of(), new int[]{0, 0, 0},
                Map.of("minecraft:stone", 8, "minecraft:dirt", 2),
                new PasteResult.PasteBounds(-2, 95, -2, 2, 105, 2)
        );
        assertEquals(8, pasteResult.blockCounts().get("minecraft:stone"));
        assertNotNull(pasteResult.pastedBounds());
        assertEquals(105, pasteResult.pastedBounds().maxY());

        // 3D ClipBounds containment and 4-arg backwards compatibility
        SchematicPasteOptions.ClipBounds bounds2d = new SchematicPasteOptions.ClipBounds(-10, 10, -10, 10);
        assertTrue(bounds2d.contains(0, 500, 0));
        SchematicPasteOptions.ClipBounds bounds3d = new SchematicPasteOptions.ClipBounds(-10, 10, 0, 100, -10, 10);
        assertTrue(bounds3d.contains(0, 50, 0));
        assertFalse(bounds3d.contains(0, 101, 0));
        assertFalse(bounds3d.contains(0, -1, 0));
    }

    @Test
    void startPreviewDetailedEnforcesPermissionsAndReportsDistinctReasons(@TempDir Path tempDir) throws Exception {
        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.gameModes()).thenReturn(List.of());
        WorldEditEngine engine = mock(WorldEditEngine.class);
        Plugin plugin = mock(Plugin.class);

        BlueprintServiceImpl service = new BlueprintServiceImpl(
                plugin, tempDir, addonMgr, () -> engine, () -> CoreConfig.BlueprintSection.DEFAULTS, null
        );

        GameModeAddon gm = mock(GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("classic");
        when(gm.supportsBlueprints()).thenReturn(true);

        BlueprintBundle vip = new BlueprintBundle(
                "vip", "VIP", List.of(), "DIAMOND_BLOCK", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                true, "aethersky.bp.vip", 0.0, 0, true,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of()
        );
        Player player = mock(Player.class);
        when(player.hasPermission("aethersky.admin.bypass")).thenReturn(false);
        when(player.hasPermission("aethersky.admin")).thenReturn(false);
        when(player.hasPermission("aethersky.bp.vip")).thenReturn(false);

        assertEquals(PreviewResult.NO_PERMISSION, service.startPreviewDetailed(player, gm, vip).join());

        when(player.hasPermission("aethersky.bp.vip")).thenReturn(true);
        when(gm.resolveSchematic("vip", World.Environment.NORMAL)).thenReturn(tempDir.resolve("nonexistent.schem"));
        assertEquals(PreviewResult.SCHEMATIC_MISSING, service.startPreviewDetailed(player, gm, vip).join());

        BlueprintBundle noPreview = new BlueprintBundle(
                "noprev", "NoPrev", List.of(), "STONE", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                false, null, 0.0, 0, false,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of()
        );
        assertEquals(PreviewResult.DISABLED, service.startPreviewDetailed(player, gm, noPreview).join());
    }
}
