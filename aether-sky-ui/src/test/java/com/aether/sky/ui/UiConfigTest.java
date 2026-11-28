package com.aether.sky.ui;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

        List<String> expectedMenus = List.of(
                "main", "create", "reset", "members", "permissions", "settings",
                "warps", "border", "radius", "homes", "biome", "coops",
                "templates", "bans", "visitors", "confirm"
        );
        for (String id : expectedMenus) {
            assertNotNull(cfg.menu(id), "Missing menu config for " + id);
        }
        assertEquals(3, cfg.menu("confirm").layout().size());
        assertTrue(cfg.menuItem("confirm", "Y").glow());
    }

    @Test
    void menusConfigRoundTripsCustomTitleLayoutAndItems(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path uiPath = tempDir.resolve("ui-custom.yml");
        ConfigHandle<UiConfig> handle = manager.load(UiConfig.class, uiPath);
        UiConfig base = handle.get();

        Map<String, MenuConfig> updatedMenus = new LinkedHashMap<>(base.menus());
        updatedMenus.put("confirm", new MenuConfig(
                "<red>Custom Confirm",
                List.of("#########", "#Y#####N#", "#########"),
                Map.of(
                        "#", new MenuItemConfig("BLACK_STAINED_GLASS_PANE", 1, " ", List.of(), false, true, null, null, null, null, List.of(), null),
                        "Y", new MenuItemConfig("EMERALD_BLOCK", 3, "<green>Go", List.of("<gray>Confirm action"), true, false,
                                "my_pack:yes_icon", 2001, "base64:dGVzdA==", "#11AA22", List.of("HIDE_ATTRIBUTES"), "minecraft:ui.button.click"),
                        "N", MenuItemConfig.simple("BARRIER")
                )
        ));

        handle.save(new UiConfig(
                base.fillerMaterial(),
                base.secondaryFillerMaterial(),
                base.mainPanelLayout(),
                base.mainPanelIcons(),
                base.curatedBiomes(),
                base.biomeIcons(),
                base.showBlueprintCostInLore(),
                base.showBlueprintPreviewHint(),
                updatedMenus
        ));
        handle.reload();
        UiConfig reloaded = handle.get();

        MenuConfig confirm = reloaded.menu("confirm");
        assertNotNull(confirm);
        assertEquals("<red>Custom Confirm", confirm.title());
        assertEquals(List.of("#########", "#Y#####N#", "#########"), confirm.layout());
        MenuItemConfig yes = confirm.item("Y");
        assertNotNull(yes);
        assertEquals("EMERALD_BLOCK", yes.material());
        assertEquals(3, yes.amount());
        assertEquals("<green>Go", yes.name());
        assertEquals(List.of("<gray>Confirm action"), yes.lore());
        assertTrue(yes.glow());
        assertEquals("my_pack:yes_icon", yes.itemModel());
        assertEquals(2001, yes.customModelData());
        assertEquals("base64:dGVzdA==", yes.head());
        assertEquals("#11AA22", yes.color());
        assertEquals(List.of("HIDE_ATTRIBUTES"), yes.itemFlags());
        assertEquals("minecraft:ui.button.click", yes.clickSound());
    }
}
