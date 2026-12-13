package com.aether.sky.core.platform;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigNode;
import com.aether.config.yaml.YamlFormat;
import java.nio.charset.StandardCharsets;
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
    private static final Pattern NODE = Pattern.compile("([A-Z][A-Za-z0-9_]*Permissions)\\.([A-Z_]+)");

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

        // SkyPermissions in api must contain ONLY core permissions + shared bundles/roles (zero addon leakage)
        var coreConstants = new HashSet<String>();
        for (var field : SkyPermissions.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && !field.getName().endsWith("_PREFIX")) {
                coreConstants.add((String) field.get(null));
            }
        }
        assertEquals(coreConstants, coreOnly.defaults().keySet(),
                "SkyPermissions in api must strictly match core paper-plugin.yml with zero addon permissions");

        // Every addon-declared permission must live exclusively in addon.yml and start with aethersky.<addon>.
        for (var entry : merged.ownerByNode().entrySet()) {
            String node = entry.getKey();
            String owner = entry.getValue();
            if (!"core".equals(owner)) {
                assertFalse(coreOnly.defaults().containsKey(node),
                        () -> "Addon permission leaked into core paper-plugin.yml: " + node);
                assertTrue(node.startsWith("aethersky." + owner + "."),
                        () -> "Addon permission must start with aethersky." + owner + ".: " + node);
            }
        }

        var known = merged.defaults().keySet();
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
                        String permClassName = names.group(1);
                        String fieldName = names.group(2);
                        String node = resolvePermissionConstant(moduleOwner, permClassName, fieldName);
                        assertTrue(known.contains(node), node);
                        String declaredOwner = merged.ownerByNode().get(node);
                        if ("core".equals(moduleOwner)) {
                            assertEquals("core", declaredOwner, () -> "Core command references addon permission: " + node);
                        } else {
                            assertTrue("core".equals(declaredOwner) || moduleOwner.equals(declaredOwner),
                                    () -> moduleOwner + " command references permission owned by " + declaredOwner + ": " + node);
                        }
                        boolean isAdminPerm = node.startsWith("aethersky.admin.")
                                || node.contains(".admin.")
                                || node.endsWith(".admin");
                        if (isAdminPerm) {
                            assertTrue(adminLeaves.contains(node), node);
                            assertFalse(annotation.contains("hideWithoutPerm = false"), node);
                        } else {
                            assertTrue(merged.hasChild(BUNDLE_PLAYER, node) || merged.hasChild(BUNDLE_PERKS, node), node);
                            if (node.startsWith("aethersky.perk.")) {
                                assertTrue(merged.hasChild(BUNDLE_PERKS, node), node);
                            }
                            assertTrue(annotation.contains("def = PermissionDefault.FALSE"), node);
                            assertTrue(annotation.contains("hideWithoutPerm = false"), node);
                        }
                    }
                }
            }
        }
        assertTrue(count > 100);
    }

    private static String resolvePermissionConstant(String moduleOwner, String className, String fieldName) throws Exception {
        if ("SkyPermissions".equals(className)) {
            return (String) SkyPermissions.class.getField(fieldName).get(null);
        }
        Path addonSrc = Path.of("../addons", moduleOwner, "src/main/java");
        try (var files = Files.walk(addonSrc)) {
            Path permFile = files
                    .filter(p -> p.getFileName().toString().equals(className + ".java"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Missing " + className + ".java in addon " + moduleOwner));
            String src = Files.readString(permFile);
            var matcher = Pattern.compile(
                    "static\\s+final\\s+String\\s+" + Pattern.quote(fieldName) + "\\s*=\\s*\"([^\"]+)\"\\s*;")
                    .matcher(src);
            if (!matcher.find()) {
                throw new AssertionError("Constant " + className + "." + fieldName + " not found in " + permFile);
            }
            return matcher.group(1);
        }
    }

    @Test
    void nonOpDefaultsVipOptInAndStaffRolesKeepTheirBoundaries() throws Exception {
        var coreOnly = loadCoreOnly();
        var coreOrdinary = new HashSet<String>();
        for (var entry : coreOnly.defaults().entrySet()) {
            if ("true".equals(entry.getValue())) expand(coreOnly, entry.getKey(), coreOrdinary);
        }
        assertTrue(coreOrdinary.containsAll(Set.of(PLAYER_CREATE, PLAYER_HOME, PLAYER_PANEL, PERK_RENAME)));
        assertFalse(coreOrdinary.contains("aethersky.perks.fly"));
        assertFalse(coreOrdinary.contains("aethersky.bank.use"));

        var permissions = loadCoreAndAddons();
        var ordinary = new HashSet<String>();
        for (var entry : permissions.defaults().entrySet()) {
            if ("true".equals(entry.getValue())) expand(permissions, entry.getKey(), ordinary);
        }
        assertTrue(ordinary.containsAll(Set.of(PLAYER_CREATE, PLAYER_HOME, PLAYER_PANEL,
                "aethersky.biomes.use", "aethersky.perks.fly", "aethersky.bank.use")));
        assertFalse(ordinary.contains(ADMIN_INFO));
        var commercial = new HashSet<String>();
        expand(permissions, BUNDLE_PLAYER, commercial);
        assertTrue(commercial.contains(PLAYER_CREATE));
        assertTrue(commercial.contains("aethersky.bank.use"));
        assertFalse(commercial.contains("aethersky.perks.fly"));
        commercial.add("aethersky.perks.fly");
        assertFalse(commercial.contains("aethersky.visuals.npc"));

        checkRole(permissions, ROLE_MOD, Set.of(ADMIN_TP, "aethersky.chat.admin.spy", "aethersky.bank.admin.view"),
                Set.of("aethersky.blueprints.admin.schem", "aethersky.bank.admin.edit", ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_BUILDER, Set.of(
                        "aethersky.blueprints.admin.schem", "aethersky.blueprints.admin.manage",
                        BYPASS_PROTECTION, "aethersky.perks.fly.bypass", "aethersky.blueprints.bypass"),
                Set.of("aethersky.bank.admin.edit", BYPASS_COST, ADMIN_SYSTEM_RELOAD));
        checkRole(permissions, ROLE_ADMIN, Set.of(
                        "aethersky.blueprints.admin.schem", ADMIN_AUDIT, "aethersky.bank.admin.edit", "aethersky.visuals.admin"),
                Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_OPS, Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE, "aethersky.bank.admin.edit"),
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
            ConfigNode.MapNode section,
            Map<String, String> defaults,
            Map<String, Map<String, Boolean>> children,
            Map<String, String> owners
    ) {
        for (var entry : section.entries().entrySet()) {
            String node = entry.getKey();
            assertNull(owners.put(node, owner), () -> "Duplicate permission declaration for " + node + " in " + owner);
            ConfigNode.MapNode spec = entry.getValue().value() instanceof ConfigNode.MapNode m ? m : ConfigNode.MapNode.EMPTY;
            String def = spec.child("default") instanceof ConfigNode.ScalarNode s && s.value() != null
                    ? s.value().toString() : "op";
            defaults.put(node, def);
            if (spec.child("children") instanceof ConfigNode.MapNode childSec) {
                var map = children.computeIfAbsent(node, ignored -> new LinkedHashMap<>());
                for (var childEntry : childSec.entries().entrySet()) {
                    boolean val = childEntry.getValue().value() instanceof ConfigNode.ScalarNode s
                            && s.value() != null && Boolean.parseBoolean(s.value().toString());
                    map.put(childEntry.getKey(), val);
                }
            }
            if (spec.child("bundles") instanceof ConfigNode.ListNode bundleList) {
                for (ConfigNode bNode : bundleList.elements()) {
                    if (bNode instanceof ConfigNode.ScalarNode s && s.value() != null) {
                        String bundle = s.value().toString();
                        assertTrue(defaults.containsKey(bundle) || section.entry(bundle) != null,
                                () -> "Unknown bundle '" + bundle + "' referenced by " + node + " in " + owner);
                        children.computeIfAbsent(bundle, ignored -> new LinkedHashMap<>()).put(node, true);
                    }
                }
            }
        }
    }

    private static ConfigNode.MapNode loadYamlPermissions(Path path) throws Exception {
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            ConfigNode.MapNode root = YamlFormat.create().parse(path.toString(), reader, new ConfigDiagnostics());
            return root.child("permissions") instanceof ConfigNode.MapNode m ? m : null;
        }
    }
}
