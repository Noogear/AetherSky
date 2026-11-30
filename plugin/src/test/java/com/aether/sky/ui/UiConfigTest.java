package com.aether.sky.ui;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuSpec;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UiConfigTest {

    @Test
    void uiConfigGeneratesDefaultFileAndBindsCleanly(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path uiPath = tempDir.resolve("ui.yml");
        UiConfig cfg = manager.load(UiConfig.class, uiPath).get();

        assertTrue(Files.exists(uiPath));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, cfg.fillerMaterial());
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, cfg.secondaryFillerMaterial());
        assertEquals(6, cfg.mainPanelLayout().size());
        assertTrue(cfg.mainPanelLayout().stream().allMatch(row -> row.length() == 9));
        assertTrue(cfg.mainPanelLayout().stream().anyMatch(row -> row.contains("O")));
        assertTrue(cfg.mainPanelLayout().stream().anyMatch(row -> row.contains("T")));
        assertTrue(cfg.mainPanelLayout().stream().anyMatch(row -> row.contains("D")));
        assertEquals(Material.CLOCK, cfg.icon("coops", Material.BARRIER));
        assertEquals(Material.BOOKSHELF, cfg.icon("templates", Material.BARRIER));
        assertEquals(Material.PISTON, cfg.icon("radius", Material.BARRIER));
        assertEquals(Material.RED_BED, cfg.icon("homes", Material.BARRIER));
        assertFalse(cfg.curatedBiomes().isEmpty());
        assertTrue(cfg.showBlueprintCostInLore());
        assertTrue(cfg.showBlueprintPreviewHint());
    }

    @Test
    void allBundledDeclarativeMenusParseCleanly() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();
        List<String> expectedMenus = List.of(
                "main", "create", "reset", "members", "permissions", "settings",
                "warps", "border", "radius", "homes", "biomes", "blueprints",
                "coops", "templates", "bans", "visitors", "confirm"
        );
        MenuSpec confirmSpec = null;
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
                }
            }
        }
        assertNotNull(confirmSpec);
        assertEquals(3, confirmSpec.layout().size());
        assertTrue(confirmSpec.icon('Y').display().glow());
    }
}
