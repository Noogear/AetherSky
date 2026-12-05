package com.aether.sky.core.platform;

import com.aether.sky.api.permission.SkyPermissions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static com.aether.sky.api.permission.SkyPermissions.*;
import static org.junit.jupiter.api.Assertions.*;

class PermissionAuditTest {
    private static final Pattern ANNOTATION = Pattern.compile("@Perm\\(([^\\n]*)\\)");
    private static final Pattern NODE = Pattern.compile("SkyPermissions\\.([A-Z_]+)");

    @Test
    void allCommandPermissionsUseTheRegisteredHierarchyAndVisibilityPolicy() throws Exception {
        var permissions = permissions();
        var known = new HashSet<String>();
        for (var field : SkyPermissions.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && !field.getName().endsWith("_PREFIX")) {
                known.add((String) field.get(null));
            }
        }
        assertEquals(known, permissions.getKeys(false));
        var adminLeaves = new HashSet<String>();
        expand(permissions, ROLE_OPS, adminLeaves);
        int count = 0;
        for (Path root : Set.of(Path.of("src/main/java"), Path.of("../addons"))) {
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    if (!file.toString().replace('\\', '/').contains("src/main/java/")) continue;
                    var annotations = ANNOTATION.matcher(Files.readString(file));
                    while (annotations.find()) {
                        count++;
                        String annotation = annotations.group(1);
                        var names = NODE.matcher(annotation);
                        assertTrue(names.find(), () -> file + " " + annotation);
                        String node = (String) SkyPermissions.class.getField(names.group(1)).get(null);
                        assertTrue(known.contains(node), node);
                        if (node.startsWith("aethersky.admin.")) {
                            assertTrue(adminLeaves.contains(node), node);
                            assertFalse(annotation.contains("hideWithoutPerm = false"), node);
                        } else {
                            String bundle = node.startsWith("aethersky.perk.") ? BUNDLE_PERKS : BUNDLE_PLAYER;
                            assertTrue(permissions.getBoolean(bundle + "/children/" + node), node);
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
        var permissions = permissions();
        var ordinary = new HashSet<String>();
        for (String node : permissions.getKeys(false)) {
            if ("true".equals(permissions.getString(node + "/default"))) expand(permissions, node, ordinary);
        }
        assertTrue(ordinary.containsAll(Set.of(PLAYER_CREATE, PLAYER_HOME, PLAYER_PANEL, PERK_BIOME, PERK_FLY)));
        assertFalse(ordinary.contains(ADMIN_INFO));
        var commercial = new HashSet<String>();
        expand(permissions, BUNDLE_PLAYER, commercial);
        assertTrue(commercial.contains(PLAYER_CREATE));
        assertFalse(commercial.contains(PERK_FLY));
        commercial.add(PERK_FLY);
        assertFalse(commercial.contains(PERK_NPC));

        checkRole(permissions, ROLE_MOD, Set.of(ADMIN_TP, ADMIN_SPY, ADMIN_BANK_VIEW),
                Set.of(ADMIN_SCHEM, ADMIN_BANK_EDIT, ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_BUILDER, Set.of(ADMIN_SCHEM, ADMIN_BLUEPRINT, BYPASS_PROTECTION),
                Set.of(ADMIN_BANK_EDIT, BYPASS_COST, ADMIN_SYSTEM_RELOAD));
        checkRole(permissions, ROLE_ADMIN, Set.of(ADMIN_SCHEM, ADMIN_AUDIT, ADMIN_BANK_EDIT),
                Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE));
        checkRole(permissions, ROLE_OPS, Set.of(ADMIN_SYSTEM_RELOAD, ADMIN_SYSTEM_MAINTENANCE, ADMIN_BANK_EDIT),
                Set.of(BYPASS_COST, ADMIN));
    }

    private static void checkRole(ConfigurationSection permissions, String role, Set<String> allowed, Set<String> denied) {
        var effective = new HashSet<String>();
        expand(permissions, role, effective);
        assertTrue(effective.containsAll(allowed), role);
        assertTrue(java.util.Collections.disjoint(effective, denied), role);
    }

    private static void expand(ConfigurationSection permissions, String node, Set<String> effective) {
        if (!effective.add(node)) return;
        var children = permissions.getConfigurationSection(node + "/children");
        if (children == null) return;
        for (String child : children.getKeys(false)) {
            if (children.getBoolean(child)) expand(permissions, child, effective);
        }
    }

    private static ConfigurationSection permissions() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.load(Path.of("src/main/resources/paper-plugin.yml").toFile());
        return java.util.Objects.requireNonNull(yaml.getConfigurationSection("permissions"));
    }
}
