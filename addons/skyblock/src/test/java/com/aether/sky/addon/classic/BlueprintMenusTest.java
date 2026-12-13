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
import com.aether.action.ReactionSpec;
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

    private static final Pattern LANG_PATTERN = Pattern.compile("[<{]lang:(?:as_skyblock:)?([a-zA-Z0-9._-]+)[>}]");

    private static final List<String> ACTIONS = List.of(
            "skyblock:edit-bundle", "skyblock:preview-bundle", "skyblock:new-bundle",
            "skyblock:reload-bundles", "skyblock:back-list",
            "skyblock:edit-name", "skyblock:edit-icon-item", "skyblock:edit-icon-text",
            "skyblock:cycle-overworld", "skyblock:input-overworld",
            "skyblock:cycle-nether", "skyblock:clear-nether",
            "skyblock:cycle-end", "skyblock:clear-end",
            "skyblock:edit-cost", "skyblock:toggle-permission", "skyblock:input-permission",
            "skyblock:edit-slot", "skyblock:edit-max-uses",
            "skyblock:edit-initial-size", "skyblock:edit-max-size",
            "skyblock:input-biome", "skyblock:clear-biome",
            "skyblock:input-paste-y", "skyblock:clear-paste-y",
            "skyblock:toggle-preview", "skyblock:toggle-bedrock-anchor", "skyblock:toggle-ignore-air",
            "skyblock:toggle-copy-entities", "skyblock:toggle-copy-biomes",
            "skyblock:cycle-rotation", "skyblock:delete-bundle"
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
        icon.actions().values().forEach(reactions -> checkActions(path + ".action", reactions, zhKeys, enKeys, missing));
        for (MenuIconSpec sub : icon.subIcons()) {
            checkIcon(path + ".sub", sub, zhKeys, enKeys, missing);
        }
    }

    private static void checkActions(String path, List<ReactionSpec> reactions,
                                     Set<String> zhKeys, Set<String> enKeys, List<String> missing) {
        for (ReactionSpec reaction : reactions) {
            switch (reaction) {
                case ReactionSpec.ActionLine line -> checkString(path, line.raw(), zhKeys, enKeys, missing);
                case ReactionSpec.WeightedRandom random -> random.entries().forEach(entry ->
                        checkActions(path, entry.actions(), zhKeys, enKeys, missing));
                case ReactionSpec.Targeted target -> checkActions(path, target.actions(), zhKeys, enKeys, missing);
                case ReactionSpec.Conditional branch -> {
                    checkActions(path + ".actions", branch.actions(), zhKeys, enKeys, missing);
                    checkActions(path + ".deny", branch.deny(), zhKeys, enKeys, missing);
                }
            }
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
