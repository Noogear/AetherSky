package com.aether.sky.core.platform;

import com.aether.sky.api.permission.SkyPermissions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.aether.sky.api.permission.SkyPermissions.*;
import static org.junit.jupiter.api.Assertions.*;

class PermissionAuditTest {
    private static final Pattern ANNOTATION = Pattern.compile("@Perm\\(([^\\n]*)\\)");
    private static final Pattern NODE = Pattern.compile("SkyPermissions\\.([A-Z_]+)");

    private record MergedPermissions(
            Map<String, String> defaults,
            Map<String, Map<String, Boolean>> children,
            Map<String, String> ownerByNode
    ) {
        boolean hasChild(String parent, String child) {
            return Boolean.TRUE.equals(children.getOrDefault(parent, Map.of()).get(child));
        }
    }

    @Test
    void allCommandPermissionsUseTheRegisteredHierarchyAndVisibilityPolicy() throws Exception {
        var coreOnly = loadCoreOnly();
        var merged = loadCoreAndAddons();

        // Core paper-plugin.yml must not carry addon-exclusive ghost permissions
        for (String addonOnly : Set.of(PLAYER_UI, PLAYER_CHAT, PLAYER_PREVIEW, PLAYER_WARP_USE, PLAYER_BANK_USE,
                PERK_FLY, PERK_HOLOGRAM, PERK_NPC, PERK_BIOME, BYPASS_FLY, BYPASS_BLUEPRINTS,
                ADMIN_SPY, ADMIN_SCHEM, ADMIN_BLUEPRINT, ADMIN_BIOME, ADMIN_BANK_VIEW, ADMIN_BANK_EDIT, ADMIN_VISUALS)) {
            assertFalse(coreOnly.defaults().containsKey(addonOnly), "Addon permission leaked into core paper-plugin.yml: " + addonOnly);
        }

        var known = new HashSet<String>();
        for (var field : SkyPermissions.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && !field.getName().endsWith("_PREFIX")) {
                known.add((String) field.get(null));
            }
        }
        assertEquals(known, merged.defaults().keySet());

        var adminLeaves = new HashSet<String>();
        expand(merged, ROLE_OPS, adminLeaves);
        int count = 0;
        for (Path root : Set.of(Path.of("src/main/java"), Path.of("../addons"))) {
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String normalized = file.toString().replace('\\', '/');
                    if (!normalized.contains("src/main/java/")) continue;
                    String moduleOwner = normalized.startsWith("../addons/")
                            ? normalized.substring("../addons/".length()).split("/")[0]
                            : "core";
                    var annotations = ANNOTATION.matcher(Files.readString(file));
                    while (annotations.find()) {
                        count++;
                        String annotation = annotations.group(1);
                        var names = NODE.matcher(annotation);
                        assertTrue(names.find(), () -> file + " " + annotation);
                        String node = (String) SkyPermissions.class.getField(names.group(1)).get(null);
                        assertTrue(known.contains(node), node);
                        String declaredOwner = merged.ownerByNode().get(node);
                        if ("core".equals(moduleOwner)) {
                            assertEquals("core", declaredOwner, () -> "Core command references addon permission: " + node);
                        } else {
                            assertTrue("core".equals(declaredOwner) || moduleOwner.equals(declaredOwner),
                                    () -> moduleOwner + " command references permission owned by " + declaredOwner + ": " + node);
                        }
                        if (node.startsWith("aethersky.admin.")) {
                            assertTrue(adminLeaves.contains(node), node);
                            assertFalse(annotation.contains("hideWithoutPerm = false"), node);
                        } else {
                            String bundle = node.startsWith("aethersky.perk.") ? BUNDLE_PERKS : BUNDLE_PLAYER;
                            assertTrue(merged.hasChild(bundle, node), node);
                            assertTrue(annotation.contains("def = PermissionDefault.FALSE"), node);
                            assertTrue(annotation.contains("hideWithoutPerm = false"), node);
                        }
                    }
                }
            }
        }
        assertTrue(count > 100);
    }

    @Test
    void nonOpDefaultsVipOptInAndStaffRolesKeepTheirBoundaries() throws Exception {
        var coreOnly = loadCoreOnly();
        var coreOrdinary = new HashSet<String>();
        for (var entry : coreOnly.defaults().entrySet()) {
            if ("true".equals(entry.getValue())) expand(coreOnly, entry.getKey(), coreOrdinary);
        }
        assertTrue(coreOrdinary.containsAll(Set.of(PLAYER_CREATE, PLAYER_HOME, PLAYER_PANEL, PERK_RENAME)));
        assertFalse(coreOrdinary.contains(PERK_FLY));
        assertFalse(coreOrdinary.contains(PLAYER_BANK_USE));

        var permissions = loadCoreAndAddons();
        var ordinary = new HashSet<String>();
        for (var entry : permissions.defaults().entrySet()) {
            if ("true".equals(entry.getValue())) expand(permissions, entry.getKey(), ordinary);
        }
        assertTrue(ordinary.containsAll(Set.of(PLAYER_CREATE, PLAYER_HOME, PLAYER_PANEL, PERK_BIOME, PERK_FLY, PLAYER_BANK_USE)));
        assertFalse(ordinary.contains(ADMIN_INFO));
        var commercial = new HashSet<String>();
        expand(permissions, BUNDLE_PLAYER, commercial);
        assertTrue(commercial.contains(PLAYER_CREATE));
        assertTrue(commercial.contains(PLAYER_BANK_USE));
        assertFalse(commercial.contains(PERK_FLY));
        commercial.add(PERK_FLY);
        assertFalse(commercial.contains(PERK_NPC));

        checkRole(permissions, ROLE_MOD, Set.of(ADMIN_TP, ADMIN_SPY, ADMIN_BANK_VIEW),
                Set.of(ADMIN_SCHEM, ADMIN_BANK_EDIT, ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_BUILDER, Set.of(ADMIN_SCHEM, ADMIN_BLUEPRINT, BYPASS_PROTECTION, BYPASS_FLY, BYPASS_BLUEPRINTS),
                Set.of(ADMIN_BANK_EDIT, BYPASS_COST, ADMIN_SYSTEM_RELOAD));
        checkRole(permissions, ROLE_ADMIN, Set.of(ADMIN_SCHEM, ADMIN_AUDIT, ADMIN_BANK_EDIT, ADMIN_VISUALS),
                Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_OPS, Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE, ADMIN_BANK_EDIT),
                Set.of(BYPASS_COST, ADMIN));
    }

    private static void checkRole(MergedPermissions permissions, String role, Set<String> allowed, Set<String> denied) {
        var effective = new HashSet<String>();
        expand(permissions, role, effective);
        assertTrue(effective.containsAll(allowed), role);
        assertTrue(java.util.Collections.disjoint(effective, denied), role);
    }

    private static void expand(MergedPermissions permissions, String node, Set<String> effective) {
        if (!effective.add(node)) return;
        for (var child : permissions.children().getOrDefault(node, Map.of()).entrySet()) {
            if (Boolean.TRUE.equals(child.getValue())) expand(permissions, child.getKey(), effective);
        }
    }

    private static MergedPermissions loadCoreOnly() throws Exception {
        var defaults = new LinkedHashMap<String, String>();
        var children = new LinkedHashMap<String, Map<String, Boolean>>();
        var owners = new LinkedHashMap<String, String>();
        var coreSection = loadYamlPermissions(Path.of("src/main/resources/paper-plugin.yml"));
        assertNotNull(coreSection);
        mergeSection("core", coreSection, defaults, children, owners);
        return new MergedPermissions(defaults, children, owners);
    }

    private static MergedPermissions loadCoreAndAddons() throws Exception {
        var defaults = new LinkedHashMap<String, String>();
        var children = new LinkedHashMap<String, Map<String, Boolean>>();
        var owners = new LinkedHashMap<String, String>();
        var coreSection = loadYamlPermissions(Path.of("src/main/resources/paper-plugin.yml"));
        assertNotNull(coreSection);
        mergeSection("core", coreSection, defaults, children, owners);
        try (var dirs = Files.list(Path.of("../addons"))) {
            for (Path dir : dirs.filter(Files::isDirectory).sorted().toList()) {
                Path manifest = dir.resolve("src/main/resources/addon.yml");
                if (!Files.exists(manifest)) continue;
                var section = loadYamlPermissions(manifest);
                if (section != null) {
                    mergeSection(dir.getFileName().toString(), section, defaults, children, owners);
                }
            }
        }
        return new MergedPermissions(defaults, children, owners);
    }

    private static void mergeSection(
            String owner,
            ConfigurationSection section,
            Map<String, String> defaults,
            Map<String, Map<String, Boolean>> children,
            Map<String, String> owners
    ) {
        for (String node : section.getKeys(false)) {
            assertNull(owners.put(node, owner), () -> "Duplicate permission declaration for " + node + " in " + owner);
            String def = section.getString(node + "/default", "op");
            defaults.put(node, def);
            var childSec = section.getConfigurationSection(node + "/children");
            if (childSec != null) {
                var map = children.computeIfAbsent(node, ignored -> new LinkedHashMap<>());
                for (String child : childSec.getKeys(false)) {
                    map.put(child, childSec.getBoolean(child));
                }
            }
            for (String bundle : section.getStringList(node + "/bundles")) {
                assertTrue(defaults.containsKey(bundle) || section.contains(bundle),
                        () -> "Unknown bundle '" + bundle + "' referenced by " + node + " in " + owner);
                children.computeIfAbsent(bundle, ignored -> new LinkedHashMap<>()).put(node, true);
            }
        }
    }

    private static ConfigurationSection loadYamlPermissions(Path path) throws Exception {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.load(path.toFile());
        return yaml.getConfigurationSection("permissions");
    }
}
