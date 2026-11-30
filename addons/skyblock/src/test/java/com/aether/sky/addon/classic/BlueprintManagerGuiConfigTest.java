package com.aether.sky.addon.classic;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintManagerGuiConfigTest {

    @Test
    void blueprintGuiConfigGeneratesDefaultsAndRoundTripsCustomLayout(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path guiPath = tempDir.resolve("blueprint-gui.yml");
        ConfigHandle<BlueprintManagerGuiConfig> handle = manager.load(BlueprintManagerGuiConfig.class, guiPath);
        BlueprintManagerGuiConfig cfg = handle.get();

        assertTrue(Files.exists(guiPath));
        assertNotNull(cfg.listMenu());
        assertEquals(6, cfg.listMenu().layout().size());
        assertTrue(cfg.listMenu().layout().stream().allMatch(row -> row.length() == 9));
        String listJoined = String.join("", cfg.listMenu().layout());
        for (String sym : List.of(".", "N", "<", "R", ">", "X")) {
            assertTrue(listJoined.contains(sym), "listMenu missing symbol " + sym);
        }

        assertNotNull(cfg.editorMenu());
        assertEquals(6, cfg.editorMenu().layout().size());
        assertTrue(cfg.editorMenu().layout().stream().allMatch(row -> row.length() == 9));
        String editorJoined = String.join("", cfg.editorMenu().layout());
        for (String sym : List.of("F", "N", "I", "O", "H", "E", "C", "P", "S", "U", "D", "G", "Y", "V", "A", "W", "K", "T", "J", "Q", "M", "B")) {
            assertTrue(editorJoined.contains(sym), "editorMenu missing symbol " + sym);
        }

        BlueprintManagerGuiConfig.GuiLayoutSection customList = new BlueprintManagerGuiConfig.GuiLayoutSection(
                "<gold>Custom Blueprint List",
                cfg.listMenu().layout(),
                Map.of("N", new BlueprintManagerGuiConfig.GuiItemSpec(
                        "DIAMOND", 2, "<aqua>New", List.of("<gray>Custom line"),
                        true, false, "custom:new_icon", 1042, null, null,
                        List.of("HIDE_ATTRIBUTES"), "minecraft:entity.experience_orb.pickup"
                ))
        );
        handle.save(new BlueprintManagerGuiConfig(customList, cfg.editorMenu()));
        handle.reload();
        BlueprintManagerGuiConfig reloaded = handle.get();

        assertEquals("<gold>Custom Blueprint List", reloaded.listMenu().title());
        BlueprintManagerGuiConfig.GuiItemSpec itemN = reloaded.listMenu().item("N");
        assertNotNull(itemN);
        assertEquals("DIAMOND", itemN.material());
        assertEquals(2, itemN.amount());
        assertEquals("<aqua>New", itemN.name());
        assertEquals(List.of("<gray>Custom line"), itemN.lore());
        assertTrue(itemN.glow());
        assertEquals("custom:new_icon", itemN.itemModel());
        assertEquals(1042, itemN.customModelData());
        assertEquals("minecraft:entity.experience_orb.pickup", itemN.clickSound());
    }
}
