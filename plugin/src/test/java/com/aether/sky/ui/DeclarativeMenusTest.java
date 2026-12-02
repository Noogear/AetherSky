package com.aether.sky.ui;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuSpec;
import com.aether.sky.core.config.CoreConfig;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DeclarativeMenusTest {

    @Test
    void allBundledDeclarativeMenusParseCleanly() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();
        List<String> expectedMenus = List.of(
                "main", "create", "reset", "members", "permissions", "settings",
                "warps", "border", "radius", "homes", "biomes",
                "coops", "templates", "bans", "visitors", "confirm"
        );
        MenuSpec confirmSpec = null;
        MenuSpec biomesSpec = null;
        for (String id : expectedMenus) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/" + id + ".yml")) {
                assertNotNull(in, "Missing bundled resource menus/" + id + ".yml");
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection section = manager.parseSection(id + ".yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
                assertFalse(diag.hasErrors(), () -> "YAML errors in " + id + ": " + diag.formatAll());
                MenuSpec spec = MenuParser.parse(id, section);
                assertNotNull(spec, "Failed to parse menu " + id);
                assertFalse(spec.layout().isEmpty(), "Empty layout for menu " + id);
                if ("confirm".equals(id)) {
                    confirmSpec = spec;
                } else if ("biomes".equals(id)) {
                    biomesSpec = spec;
                }
            }
        }
        assertNotNull(confirmSpec);
        assertEquals(3, confirmSpec.layout().size());
        assertTrue(confirmSpec.icon('Y').display().glow());

        for (String pagedId : List.of("create", "reset", "members", "permissions", "settings",
                "warps", "homes", "biomes", "coops", "templates", "bans", "visitors")) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/" + pagedId + ".yml")) {
                assertNotNull(in);
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection section = manager.parseSection(pagedId + ".yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
                MenuSpec spec = MenuParser.parse(pagedId, section);
                assertNotNull(spec.icon('.'), "Expected '.' entry icon template in menus/" + pagedId + ".yml");
                assertTrue(spec.icon('.').hasActions(), "Expected '.' entry actions in menus/" + pagedId + ".yml");
            }
        }

        assertNotNull(biomesSpec);
        List<String> curatedBiomes = biomesSpec.extraStringList("curated-biomes");
        Map<String, String> biomeIcons = biomesSpec.extraStringMap("biome-icons");
        assertFalse(curatedBiomes.isEmpty());
        assertTrue(curatedBiomes.contains("plains"));
        assertTrue(curatedBiomes.contains("cherry_grove"));
        assertEquals("GRASS_BLOCK", biomeIcons.get("PLAINS"));
        assertEquals("CHERRY_SAPLING", biomeIcons.get("CHERRY_GROVE"));
    }

    @Test
    void blueprintGuiLoreTogglesDefaultToTrueInCoreConfig() {
        CoreConfig.BlueprintSection bp = CoreConfig.BlueprintSection.DEFAULTS;
        assertTrue(bp.showBlueprintCostInLore());
        assertTrue(bp.showBlueprintPreviewHint());
    }
}
