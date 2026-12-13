package com.aether.sky.addon.ui;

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
import com.aether.action.ReactionSpec;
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
            "border", "size", "homes",
            "coops", "templates", "bans", "visitors"
    );

    private static final List<String> PAGED_MENUS = List.of(
            "create", "reset", "members", "permissions", "settings",
            "homes", "coops", "templates", "bans", "visitors"
    );

    private static final List<String> REGISTERED_ACTIONS = List.of(
            "teleport-home", "open:main", "open:homes", "open:members", "open:permissions",
            "open:settings", "open:border", "open:size",
            "open:coops", "open:visitors", "open:bans", "open:templates", "open:reset",
            "promote-member", "kick-member", "toggle-permission",
            "toggle-setting",
            "create-blueprint", "reset-blueprint", "preview-blueprint",
            "teleport-named-home", "rename-home", "delete-home",
            "inspect-template", "extend-coop", "revoke-coop",
            "unban-player", "expel-visitor", "ban-visitor",
            "rename-island", "describe-island",
            "set-border-color", "apply-size", "custom-size",
            "invite-member", "switch-permission-role", "add-home",
            "reset-homes", "add-coop", "add-ban", "toggle-visitors-lock", "expel-all-visitors"
    );

    private static final List<String> REGISTERED_SOURCES = List.of(
            "sky:create", "sky:reset", "sky:members", "sky:permissions",
            "sky:settings", "sky:homes",
            "sky:coops", "sky:templates", "sky:bans", "sky:visitors"
    );

    @Test
    void allModularMenusParseValidateAndExposeExtensionSlots() throws Exception {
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
                if (spec.renderType() == MenuSpec.RenderType.DIALOG) {
                    assertTrue(spec.layouts().isEmpty(), "Pure dialog menu " + id + " should not define chest layout");
                } else {
                    assertFalse(spec.layout().isEmpty(), "Empty layout for menu " + id);
                }
                specs.put(id, spec);

                allWarnings.addAll(registry.validateMenuSpec(spec, knownMenus));
                checkLangReferences(id, spec, zhKeys, enKeys, missingLang);
            }
        }

        assertNotNull(getClass().getClassLoader().getResourceAsStream("dialogs/confirm.yml"),
                "Missing bundled dialogs/confirm.yml");
        assertTrue(allWarnings.isEmpty(), () -> "Menu validation warnings: " + allWarnings);
        assertTrue(missingLang.isEmpty(), () -> "Missing lang keys: " + missingLang);

        MenuSpec mainSpec = specs.get("main");
        assertNotNull(mainSpec);
        assertEquals("as_warps:main", mainSpec.icon('W').extensionRef());
        assertEquals("as_biomes:main", mainSpec.icon('G').extensionRef());
        assertEquals("as_perks:fly", mainSpec.icon('F').extensionRef());
        assertEquals('#', mainSpec.icon('W').emptyIcon());
        assertEquals('#', mainSpec.icon('G').emptyIcon());
        assertEquals('#', mainSpec.icon('F').emptyIcon());
        assertTrue(mainSpec.icon('+').isExtensionSource());
        assertEquals('#', mainSpec.icon('+').emptyIcon());


        for (String pagedId : PAGED_MENUS) {
            MenuSpec spec = specs.get(pagedId);
            assertNotNull(spec);
            MenuIconSpec dot = spec.icon('.');
            assertNotNull(dot, "Expected '.' entry icon template in menus/" + pagedId + ".yml");
            assertTrue(dot.isDataSource(), "Expected '.' source in menus/" + pagedId + ".yml");
            assertTrue(dot.hasActions(), "Expected '.' entry actions in menus/" + pagedId + ".yml");
        }
    }

    @Test
    void uiConfigDefaultsAreSound() {
        UiConfig cfg = UiConfig.DEFAULTS;
        assertTrue(cfg.showBlueprintCostInLore());
        assertTrue(cfg.showBlueprintPreviewHint());
        assertEquals("#,##0.##", cfg.effectiveNumberFormat());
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
