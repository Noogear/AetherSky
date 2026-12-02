package com.aether.sky.addon.classic;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuSpec;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintMenusTest {

    @Test
    void bundledBlueprintMenusParseCleanly() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .build();
        for (String id : List.of("blueprint-manager", "blueprint-editor")) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/" + id + ".yml")) {
                assertNotNull(in, "Missing bundled resource menus/" + id + ".yml");
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection sec = manager.parseSection(id + ".yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
                assertFalse(diag.hasErrors(), () -> "YAML errors in " + id + ": " + diag.formatAll());
                MenuSpec spec = MenuParser.parse(id, sec);
                assertEquals(6, spec.layout().size());
                assertTrue(spec.layout().stream().allMatch(r -> r.length() == 9));
            }
        }
    }
}
