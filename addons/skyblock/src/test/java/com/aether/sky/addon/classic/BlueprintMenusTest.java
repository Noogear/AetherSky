package com.aether.sky.addon.classic;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintMenusTest {

    private static final Pattern LANG_PATTERN = Pattern.compile("[<{]lang:([a-zA-Z0-9._-]+)[>}]");

    private static final List<String> ACTIONS = List.of(
            "edit-bundle", "preview-bundle", "new-bundle", "reload-bundles", "back-list",
            "edit-name", "edit-icon-item", "edit-icon-text", "edit-icon",
            "cycle-overworld", "input-overworld", "edit-overworld",
            "cycle-nether", "clear-nether", "edit-nether",
            "cycle-end", "clear-end", "edit-end",
            "edit-cost", "toggle-permission", "input-permission", "edit-permission",
            "edit-slot", "edit-max-uses",
            "edit-initial-radius", "edit-max-radius", "edit-radius",
            "input-biome", "clear-biome", "edit-biome",
            "input-paste-y", "clear-paste-y", "edit-paste-y",
            "toggle-preview", "toggle-bedrock-anchor", "toggle-ignore-air",
            "toggle-copy-entities", "toggle-copy-biomes", "cycle-rotation", "delete-bundle"
    );

    @Test
    void bundledBlueprintMenusParseValidateAndResolveLangKeys() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .build();
        Set<String> zhKeys = loadFlattenedKeys(manager, "lang/zh_CN.yml");
        Set<String> enKeys = loadFlattenedKeys(manager, "lang/en_US.yml");

        MenuRegistry registry = new MenuRegistry();
        for (String action : ACTIONS) {
            registry.registerAction(action, ctx -> {});
        }
        registry.registerDataSource("skyblock:bundles", MenuDataSource.ofList(
                (p, s) -> List.of(), (p, s, o) -> EntryData.builder(s).build()
        ));

        List<String> menuIds = List.of("blueprint-manager", "blueprint-editor");
        Set<String> knownMenus = Set.copyOf(menuIds);
        List<String> warnings = new ArrayList<>();
        List<String> missingLang = new ArrayList<>();

        for (String id : menuIds) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/" + id + ".yml")) {
                assertNotNull(in, "Missing bundled resource menus/" + id + ".yml");
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection sec = manager.parseSection(id + ".yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
                assertFalse(diag.hasErrors(), () -> "YAML errors in " + id + ": " + diag.formatAll());
                MenuSpec spec = MenuParser.parse(id, sec);
                assertEquals(6, spec.layout().size());
                assertTrue(spec.layout().stream().allMatch(r -> r.length() == 9));
                if ("blueprint-manager".equals(id)) {
                    assertNotNull(spec.icon('.'));
                    assertTrue(spec.icon('.').isDataSource());
                }
                warnings.addAll(registry.validateMenuSpec(spec, knownMenus));
                checkLangReferences(id, spec, zhKeys, enKeys, missingLang);
            }
        }
        assertTrue(warnings.isEmpty(), () -> "Blueprint menu validation warnings: " + warnings);
        assertTrue(missingLang.isEmpty(), () -> "Missing lang keys: " + missingLang);
    }

    private static Set<String> loadFlattenedKeys(ConfigManager manager, String resource) throws Exception {
        try (InputStream in = BlueprintMenusTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Missing resource " + resource);
            ConfigDiagnostics diag = new ConfigDiagnostics();
            ConfigSection root = manager.parseSection(resource, new InputStreamReader(in, StandardCharsets.UTF_8), diag);
            assertFalse(diag.hasErrors(), () -> "YAML errors in " + resource + ": " + diag.formatAll());
            Set<String> keys = new HashSet<>();
            collectKeys("", root, keys);
            return keys;
        }
    }

    private static void collectKeys(String prefix, ConfigSection section, Set<String> out) {
        for (String key : section.keys()) {
            String full = prefix.isEmpty() ? key : prefix + "." + key;
            ConfigSection sub = section.section(key);
            if (sub != null && !sub.keys().isEmpty()) {
                collectKeys(full, sub, out);
            } else {
                out.add(full);
            }
        }
    }

    private static void checkLangReferences(
            String menuId,
            MenuSpec spec,
            Set<String> zhKeys,
            Set<String> enKeys,
            List<String> missing
    ) {
        for (String title : spec.titles()) {
            checkString(menuId + ".title", title, zhKeys, enKeys, missing);
        }
        for (MenuIconSpec icon : spec.icons().values()) {
            checkIcon(menuId + ".icon['" + icon.symbol() + "']", icon, zhKeys, enKeys, missing);
        }
    }

    private static void checkIcon(
            String path,
            MenuIconSpec icon,
            Set<String> zhKeys,
            Set<String> enKeys,
            List<String> missing
    ) {
        if (icon.display() != null) {
            checkString(path + ".name", icon.display().name(), zhKeys, enKeys, missing);
            for (String line : icon.display().lore()) {
                checkString(path + ".lore", line, zhKeys, enKeys, missing);
            }
        }
        for (List<String> list : icon.actions().values()) {
            for (String action : list) {
                checkString(path + ".action", action, zhKeys, enKeys, missing);
            }
        }
        for (MenuIconSpec sub : icon.subIcons()) {
            checkIcon(path + ".sub", sub, zhKeys, enKeys, missing);
        }
    }

    private static void checkString(
            String context,
            String text,
            Set<String> zhKeys,
            Set<String> enKeys,
            List<String> missing
    ) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Matcher m = LANG_PATTERN.matcher(text);
        while (m.find()) {
            String key = m.group(1);
            if (!zhKeys.contains(key)) {
                missing.add(context + " missing zh_CN key: " + key);
            }
            if (!enKeys.contains(key)) {
                missing.add(context + " missing en_US key: " + key);
            }
        }
    }
}
