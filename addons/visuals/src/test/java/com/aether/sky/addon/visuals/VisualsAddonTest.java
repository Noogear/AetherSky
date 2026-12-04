package com.aether.sky.addon.visuals;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.hologram.HologramDisplayOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.BorderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class VisualsAddonTest {

    @Test
    void visualsConfigDecodesColorsAndDisplayOptions(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configPath = tempDir.resolve("config.yml");
        VisualsConfig cfg = manager.load(VisualsConfig.class, configPath).get();
        assertTrue(Files.exists(configPath));
        assertEquals("VILLAGER", cfg.npcDefaultEntityType());
        assertEquals("OWNER", cfg.npcDefaultSkinMode());
        assertEquals(220, cfg.toHologramDisplayOptions().lineWidth());

        VisualsConfig customVisual = new VisualsConfig(
                true, 5, 48.0, 20, "|", true, 3, 48.0, "is panel",
                false, "Guide", "", 2.5, 1.0, 0.5, "is panel",
                "ALLAY", "NONE", "VERTICAL", "#80112233", (byte) -1, 180, false, true, 1.5f, 4,
                0, 0
        );
        HologramDisplayOptions opts = customVisual.toHologramDisplayOptions();
        assertEquals((byte) 1, opts.billboard());
        assertEquals(180, opts.lineWidth());
        assertEquals(0x80112233, opts.backgroundColor());
        assertEquals(1.5f, opts.scaleX());
    }

    @Test
    void addonVisualServiceFallsBackToCoreBordersAndDetachesCleanly() {
        AtomicBoolean fallbackCalled = new AtomicBoolean(false);
        BorderService fallback = new BorderService() {
            @Override
            public void applyBorder(org.bukkit.entity.Player player, Island island, BorderColor color) {
                fallbackCalled.set(true);
            }

            @Override
            public void clearBorder(org.bukkit.entity.Player player) {
            }
        };

        AddonVisualService service = new AddonVisualService(() -> VisualsConfig.DEFAULTS, fallback);
        assertFalse(service.holograms().isAvailable());
        assertFalse(service.npcs().isAvailable());
        assertFalse(service.overlays().isAvailable());
        assertEquals(5, service.maxHologramsPerIsland());

        service.borders().applyBorder(mock(org.bukkit.entity.Player.class), mock(Island.class), BorderColor.BLUE);
        assertTrue(fallbackCalled.get());
    }
}
