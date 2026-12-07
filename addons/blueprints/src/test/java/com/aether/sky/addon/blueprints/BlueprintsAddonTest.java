package com.aether.sky.addon.blueprints;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.SchematicParser;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlueprintsAddonTest {

    @Test
    void configDefaultsAndBlueprintServiceLifecycle(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        BlueprintsConfig cfg = manager.load(BlueprintsConfig.class, tempDir.resolve("config.yml")).get();
        assertTrue(cfg.previewEnabled());
        assertEquals(60, cfg.previewDurationSeconds());
        assertTrue(cfg.previewUseHologramModel());
        assertEquals(4, cfg.previewModelTargetSize());
        assertTrue(cfg.previewModelRotate());

        AddonManager addonMgr = mock(AddonManager.class);
        when(addonMgr.activeGameMode()).thenReturn(Optional.empty());

        WorldEditEngine engine = mock(WorldEditEngine.class);
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.addons()).thenReturn(addonMgr);
        when(api.worldEdit()).thenReturn(engine);

        BlueprintServiceImpl service = new BlueprintServiceImpl(api, tempDir, () -> cfg, null);

        BlueprintBundle custom = BlueprintBundle.simple("sky_oak", "sky_oak.schem");
        service.registerBundle(custom);
        assertEquals(1, service.listBundles().size());
        assertTrue(service.getBundle("sky_oak").isPresent());

        Path schemDir = tempDir.resolve("schematics");
        Files.createDirectories(schemDir);
        Files.writeString(schemDir.resolve("one.schem"), "dummy");
        assertTrue(service.resolveSchematicFile("one").isPresent());
        assertEquals(1, service.listSchematicFiles().size());
        assertTrue(service.renameSchematicFile("one.schem", "two.schem"));
        assertTrue(service.resolveSchematicFile("two").isPresent());
        assertTrue(service.deleteSchematicFile("two"));
        assertEquals(0, service.listSchematicFiles().size());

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
                    Path schematicFile, World world, int ox, int oy, int oz, SchematicPasteOptions opts
            ) {
                return CompletableFuture.completedFuture(new PasteResult(0, 0, 0L));
            }
        };
        service.registerParser(parser);
        assertTrue(service.findParser(Path.of("island.custom")).isPresent());
        service.unregisterBundle("sky_oak");
        assertTrue(service.getBundle("sky_oak").isEmpty());
    }

    @Test
    void startPreviewDetailedEnforcesPermissionsAndReportsDistinctReasons(@TempDir Path tempDir) {
        AddonManager addonMgr = mock(AddonManager.class);
        WorldEditEngine engine = mock(WorldEditEngine.class);
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.addons()).thenReturn(addonMgr);
        when(api.worldEdit()).thenReturn(engine);

        BlueprintServiceImpl service = new BlueprintServiceImpl(api, tempDir, () -> BlueprintsConfig.DEFAULTS, null);
        com.aether.sky.api.addon.GameModeAddon gm = mock(com.aether.sky.api.addon.GameModeAddon.class);
        when(gm.gameModeId()).thenReturn("skyblock");
        when(gm.supportsBlueprints()).thenReturn(true);
        when(gm.resolveSchematic("vip", World.Environment.NORMAL)).thenReturn(tempDir.resolve("nonexistent.schem"));
        when(addonMgr.activeGameMode()).thenReturn(Optional.of(gm));

        BlueprintBundle vip = new BlueprintBundle(
                "vip", "VIP", List.of(), "DIAMOND_BLOCK", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                true, "aethersky.bp.vip", 0.0, 0, true,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of(), 0, 0, java.util.Map.of()
        );
        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.hasPermission(BlueprintsPermissions.BYPASS)).thenReturn(false);
        when(player.hasPermission("aethersky.admin")).thenReturn(false);
        when(player.hasPermission("aethersky.bp.vip")).thenReturn(false);

        assertEquals(com.aether.sky.api.blueprint.PreviewResult.NO_PERMISSION,
                service.startPreviewDetailed(player, vip).join());

        when(player.hasPermission("aethersky.bp.vip")).thenReturn(true);
        assertEquals(com.aether.sky.api.blueprint.PreviewResult.SCHEMATIC_MISSING,
                service.startPreviewDetailed(player, vip).join());

        BlueprintBundle noPreview = new BlueprintBundle(
                "noprev", "NoPrev", List.of(), "STONE", 0,
                Map.of(World.Environment.NORMAL, "vip.schem"),
                false, null, 0.0, 0, false,
                0.0, 1.0, 0.0, 0.0f, 0.0f, true, null,
                SchematicPasteOptions.DEFAULT, List.of(), 0, 0, java.util.Map.of()
        );
        assertEquals(com.aether.sky.api.blueprint.PreviewResult.DISABLED,
                service.startPreviewDetailed(player, noPreview).join());
    }

    @Test
    void postCreateSetsDefaultHomeWithAdminBypass(@TempDir Path tempDir) {
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        com.aether.sky.api.island.IslandGeometryService geometrySvc = mock(com.aether.sky.api.island.IslandGeometryService.class);
        when(api.geometry()).thenReturn(geometrySvc);
        when(geometrySvc.setHome(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(CompletableFuture.completedFuture(null));

        BlueprintServiceImpl bpService = new BlueprintServiceImpl(api, tempDir, () -> BlueprintsConfig.DEFAULTS, null);
        BlueprintBridgeListener listener = new BlueprintBridgeListener(api, bpService, () -> BlueprintsConfig.DEFAULTS);

        com.aether.sky.api.island.Island island = mock(com.aether.sky.api.island.Island.class);
        com.aether.sky.api.island.IslandGeometry geom = mock(com.aether.sky.api.island.IslandGeometry.class);
        java.util.UUID ownerId = java.util.UUID.randomUUID();
        when(island.owner()).thenReturn(ownerId);
        when(island.geometry()).thenReturn(geom);
        when(geom.centerX()).thenReturn(0);
        when(geom.centerY()).thenReturn(100);
        when(geom.centerZ()).thenReturn(0);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        BlueprintBundle bundle = BlueprintBundle.simple("classic", "classic.schem");
        com.aether.sky.api.event.IslandPostCreateEvent ev = new com.aether.sky.api.event.IslandPostCreateEvent(
                java.util.UUID.randomUUID(),
                island,
                Map.of(
                        "blueprint:bundle", bundle,
                        com.aether.sky.api.island.IslandLifecycleService.ATTR_PASTE_WORLD, world,
                        com.aether.sky.api.island.IslandLifecycleService.ATTR_PASTE_RESULT, new PasteResult(10, 1, 1L)
                ),
                false
        );

        listener.onPostCreate(ev);

        org.mockito.Mockito.verify(geometrySvc).setHome(
                org.mockito.ArgumentMatchers.eq(island),
                org.mockito.ArgumentMatchers.eq("default"),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(ownerId),
                org.mockito.ArgumentMatchers.eq(true)
        );
    }
}
