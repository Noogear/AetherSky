package com.aether.sky.ui;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.sky.core.config.CoreConfig;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class DeclarativeMenusTest {

    private static final Pattern LANG_PATTERN = Pattern.compile("[<{]lang:([a-zA-Z0-9._-]+)[>}]");

    private static final List<String> ALL_MENUS = List.of(
            "main", "create", "reset", "members", "permissions", "settings",
            "warps", "border", "radius", "homes", "biomes",
            "coops", "templates", "bans", "visitors", "confirm"
    );

    private static final List<String> PAGED_MENUS = List.of(
            "create", "reset", "members", "permissions", "settings",
            "warps", "homes", "biomes", "coops", "templates", "bans", "visitors"
    );

    private static final List<String> REGISTERED_ACTIONS = List.of(
            "teleport-home", "open:main", "open:homes", "open:members", "open:permissions",
            "open:settings", "open:warps", "open:public-warps", "open:border", "open:radius",
            "open:biomes", "open:coops", "open:visitors", "open:bans", "open:templates", "open:reset",
            "promote-member", "kick-member", "toggle_permission", "toggle-permission",
            "toggle_setting", "toggle-setting", "select_biome", "select-biome",
            "create-blueprint", "reset-blueprint", "preview-blueprint",
            "teleport-named-home", "rename-home", "delete-home",
            "teleport-warp", "toggle-warp-public", "delete-warp",
            "inspect-template", "extend-coop", "revoke-coop",
            "unban-player", "expel-visitor", "ban-visitor",
            "toggle-fly", "rename-island", "describe-island",
            "set-border-color", "apply-radius", "custom-radius", "confirm-yes",
            "invite-member", "switch-permission-role", "add-warp", "add-home",
            "reset-homes", "add-coop", "add-ban", "toggle-visitors-lock", "expel-all-visitors"
    );

    private static final List<String> REGISTERED_SOURCES = List.of(
            "sky:create", "sky:reset", "sky:members", "sky:permissions",
            "sky:settings", "sky:warps", "sky:homes", "sky:biomes",
            "sky:coops", "sky:templates", "sky:bans", "sky:visitors"
    );

    @Test
    void allBundledDeclarativeMenusParseValidateAndResolveLangKeys() throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Set<String> zhKeys = loadFlattenedKeys(manager, "lang/zh_CN.yml");
        Set<String> enKeys = loadFlattenedKeys(manager, "lang/en_US.yml");

        MenuRegistry registry = new MenuRegistry();
        for (String action : REGISTERED_ACTIONS) {
            registry.registerAction(action, ctx -> {});
        }
        for (String src : REGISTERED_SOURCES) {
            registry.registerDataSource(src, MenuDataSource.ofList((p, s) -> List.of(), (p, s, o) -> EntryData.builder(s).build()));
        }
        Set<String> knownMenus = new HashSet<>(ALL_MENUS);
        knownMenus.add("public-warps");

        Map<String, MenuSpec> specs = new LinkedHashMap<>();
        List<String> allWarnings = new ArrayList<>();
        List<String> missingLang = new ArrayList<>();

        for (String id : ALL_MENUS) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("menus/" + id + ".yml")) {
                assertNotNull(in, "Missing bundled resource menus/" + id + ".yml");
                ConfigDiagnostics diag = new ConfigDiagnostics();
                ConfigSection section = manager.parseSection(id + ".yml", new InputStreamReader(in, StandardCharsets.UTF_8), diag);
                assertFalse(diag.hasErrors(), () -> "YAML errors in " + id + ": " + diag.formatAll());
                MenuSpec spec = MenuParser.parse(id, section);
                assertNotNull(spec, "Failed to parse menu " + id);
                assertFalse(spec.layout().isEmpty(), "Empty layout for menu " + id);
                specs.put(id, spec);

                allWarnings.addAll(registry.validateMenuSpec(spec, knownMenus));
                checkLangReferences(id, spec, zhKeys, enKeys, missingLang);
            }
        }

        assertTrue(allWarnings.isEmpty(), () -> "Menu validation warnings: " + allWarnings);
        assertTrue(missingLang.isEmpty(), () -> "Missing lang keys: " + missingLang);

        MenuSpec confirmSpec = specs.get("confirm");
        assertNotNull(confirmSpec);
        assertEquals(3, confirmSpec.layout().size());
        assertTrue(confirmSpec.icon('Y').display().glow());

        for (String pagedId : PAGED_MENUS) {
            MenuSpec spec = specs.get(pagedId);
            assertNotNull(spec);
            MenuIconSpec dot = spec.icon('.');
            assertNotNull(dot, "Expected '.' entry icon template in menus/" + pagedId + ".yml");
            assertTrue(dot.isDataSource(), "Expected '.' source in menus/" + pagedId + ".yml");
            assertTrue(dot.hasActions(), "Expected '.' entry actions in menus/" + pagedId + ".yml");
        }

        MenuSpec biomesSpec = specs.get("biomes");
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

    private static Set<String> loadFlattenedKeys(ConfigManager manager, String resource) throws Exception {
        try (InputStream in = DeclarativeMenusTest.class.getClassLoader().getResourceAsStream(resource)) {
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
