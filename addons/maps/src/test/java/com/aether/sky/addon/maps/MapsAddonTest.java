package com.aether.sky.addon.maps;

import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MapsAddonTest {

    @Test
    void mapsConfigLoadsAndFormatsLabels(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        Path configPath = tempDir.resolve("config.yml");
        MapsConfig cfg = manager.load(MapsConfig.class, configPath).get();

        assertTrue(Files.exists(configPath));
        assertTrue(cfg.blueMapEnabled());
        assertEquals("AetherSky Islands", cfg.effectiveBlueMapMarkerSetLabel());
        assertEquals("Paradise (Alice)", cfg.effectiveMapMarkerLabel("Paradise", "Alice"));
        assertEquals("Bob's Island", cfg.effectiveMapMarkerLabel(null, "Bob"));
    }
}
