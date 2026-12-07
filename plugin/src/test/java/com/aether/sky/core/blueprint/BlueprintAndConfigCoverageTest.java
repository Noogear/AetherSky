package com.aether.sky.core.blueprint;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SizeBounds;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.config.ProtectionRulesConfig;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import org.bukkit.World;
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
        assertEquals(8, cfg.worldEngine().writeTimeBudgetMs());
        assertTrue(cfg.effectiveAddons().logConfigDiagnostics());

        Path rulesPath = tempDir.resolve("settings/protection-rules.yml");
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("settings/protection-rules.yml")) {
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
    void sizeBoundsResolveClampsAndGeometryMaxShrinksCurrentSize() {
        SizeBounds resolved = SizeBounds.resolve(2, 40, 30, 24);
        assertEquals(2, resolved.minChunks());
        assertEquals(24, resolved.maxChunks());
        assertEquals(24, resolved.initialChunks());
        assertTrue(resolved.contains(2));
        assertTrue(resolved.contains(24));
        assertFalse(resolved.contains(1));
        assertFalse(resolved.contains(25));
        assertEquals(2, resolved.clamp(0));
        assertEquals(24, resolved.clamp(300));

        SizeBounds swapped = SizeBounds.resolve(10, 1, 6, 32);
        assertEquals(6, swapped.minChunks());
        assertEquals(6, swapped.maxChunks());
        assertEquals(6, swapped.initialChunks());

        IslandImpl island = new IslandImpl(
                UUID.randomUUID(),
                "classic",
                Instant.now(),
                IslandStatus.ACTIVE,
                0L,
                "skyblock_world",
                0,
                0,
                256,
                100,
                256,
                32,
                12,
                24,
                UUID.randomUUID(),
                new PermissionRegistryImpl()
        );
        assertEquals(12, island.geometry().sizeChunks());
        assertEquals(24, island.geometry().maxSizeChunks());
        island.geometry().setMaxSizeChunks(9);
        assertEquals(9, island.geometry().maxSizeChunks());
        assertEquals(9, island.geometry().sizeChunks());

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

        // 3D ClipBounds containment
        SchematicPasteOptions.ClipBounds bounds3d = new SchematicPasteOptions.ClipBounds(-10, 10, 0, 100, -10, 10);
        assertTrue(bounds3d.contains(0, 50, 0));
        assertFalse(bounds3d.contains(0, 101, 0));
        assertFalse(bounds3d.contains(0, -1, 0));
    }
}
