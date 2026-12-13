package com.aether.sky.core.addon;

import com.aether.config.core.ConfigManager;
import com.aether.config.yaml.YamlFormat;
import com.aether.extension.DependencyGraphSorter;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.permission.SkyPermissions;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Server;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AddonManifestStrictValidationTest {
    @TempDir Path directory;

    @Test
    void allOfficialDescriptorsParseStrictlyAndSortAfterTheirDependencies() throws Exception {
        var logger = mock(ComponentLogger.class);
        var manager = manager(logger);
        var descriptions = new ArrayList<AddonDescription>();
        try (var addons = Files.list(Path.of("..", "addons"))) {
            for (Path addon : addons.filter(Files::isDirectory).toList()) {
                Path descriptor = addon.resolve("src/main/resources/addon.yml");
                if (!Files.exists(descriptor)) continue;
                var description = manager.readDescription(jar(addon.getFileName().toString(), Files.readString(descriptor)));
                assertNotNull(description, descriptor.toString());
                descriptions.add(description);
            }
        }
        var diagnostics = mockingDetails(logger).getInvocations().stream()
                .map(invocation -> java.util.Arrays.toString(invocation.getArguments())).toList();
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
        assertEquals(11, descriptions.size());
        var sort = DependencyGraphSorter.sort(descriptions,
                AddonDescription::id, AddonDescription::depend, AddonDescription::softDepend,
                java.util.Set.of(), null);
        assertTrue(sort.rejectedWithReason().isEmpty(), sort.rejectedWithReason().toString());
        var order = sort.ordered().stream().map(AddonDescription::id).toList();
        for (var addon : descriptions) {
            for (String dependency : java.util.stream.Stream.concat(addon.depend().stream(), addon.softDepend().stream()).toList()) {
                if (order.contains(dependency)) assertTrue(order.indexOf(dependency) < order.indexOf(addon.id()));
            }
        }
        assertTrue(order.indexOf("as_ui") < order.indexOf("as_bank"));
        assertTrue(order.indexOf("as_blueprints") < order.indexOf("as_skyblock"));
        assertTrue(order.indexOf("as_visuals") < order.indexOf("as_skyblock"));

        int declaredPermissions = descriptions.stream().mapToInt(d -> d.permissions().size()).sum();
        assertEquals(39, declaredPermissions);
        var bank = descriptions.stream().filter(d -> d.id().equals("as_bank")).findFirst().orElseThrow();
        assertEquals(PermissionDefault.FALSE, bank.permissions().get("aethersky.bank.use").defaultValue());
        assertEquals(List.of(SkyPermissions.BUNDLE_PLAYER), bank.permissions().get("aethersky.bank.use").bundles());
        assertEquals(PermissionDefault.OP, bank.permissions().get("aethersky.bank.admin.edit").defaultValue());
        assertEquals(List.of(SkyPermissions.ROLE_ADMIN), bank.permissions().get("aethersky.bank.admin.edit").bundles());
    }

    @Test
    void rejectsUnknownLegacyKeysMissingAndBadApiVersions() throws Exception {
        var manager = manager(ComponentLogger.logger(getClass()));
        String required = "id: fixture\nmain: example.Fixture\nspi-version: 2\ncore-min-version: '1.0.0'\n";
        assertNull(manager.readDescription(jar("old-spi", required.replace("spi-version: 2", "spi-version: 1") + "api-version: '1.0'\n")));
        assertNull(manager.readDescription(jar("new-core", required.replace("1.0.0", "1.1.0") + "api-version: '1.0'\n")));
        assertNotNull(manager.readDescription(jar("valid", required + "api-version: '1.0'\n")));
        var invalid = List.of("api-version: '1.0'\nsoftDepend: [other]\n", "apiVersion: '1.0'\n",
                "api-version: '2.0'\n", "api-version: 'invalid'\n", "",
                "api-version: '1.0'\npermissions:\n  fixture.use:\n    default: bogus\n",
                "api-version: '1.0'\npermissions:\n  fixture.use:\n    unknown-key: true\n",
                "api-version: '1.0'\npermissions:\n  fixture.use: 123\n",
                "api-version: '1.0'\npermissions:\n  'Bad Node!':\n    default: op\n",
                "api-version: '1.0'\npermissions:\n  fixture.use:\n    bundles: ['Bad Bundle']\n");
        for (int i = 0; i < invalid.size(); i++) {
            assertNull(manager.readDescription(jar("invalid-" + i, required + invalid.get(i))), invalid.get(i));
        }
    }

    @Test
    void registerExternalRegistersManifestPermissionsParentFirstAndCleansUpOnUnload() {
        var registered = new HashMap<String, Permission>();
        var playerBundle = new Permission(SkyPermissions.BUNDLE_PLAYER, PermissionDefault.TRUE,
                new LinkedHashMap<>(Map.of(SkyPermissions.PLAYER_HOME, true)));
        registered.put(playerBundle.getName(), playerBundle);
        var pm = (PluginManager) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PluginManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getPermission" -> registered.get(args[0]);
                    case "addPermission" -> {
                        var p = (Permission) args[0];
                        assertNull(registered.put(p.getName(), p));
                        yield null;
                    }
                    case "removePermission" -> {
                        if (args[0] instanceof Permission p) registered.remove(p.getName(), p);
                        else if (args[0] instanceof String s) registered.remove(s);
                        yield null;
                    }
                    default -> null;
                });
        var server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(pm);
        var externalPlugin = mock(Plugin.class);
        when(externalPlugin.getServer()).thenReturn(server);
        when(externalPlugin.getDataPath()).thenReturn(directory.resolve("ext"));
        when(externalPlugin.getComponentLogger()).thenReturn(ComponentLogger.logger("ExternalFixture"));

        var manager = manager(ComponentLogger.logger(getClass()));
        var perms = new LinkedHashMap<String, AddonDescription.PermissionDeclaration>();
        // Child declared before its local parent bundle to verify parent-first ordering
        perms.put("fixture.leaf", new AddonDescription.PermissionDeclaration(
                PermissionDefault.FALSE, "Leaf", List.of("fixture.bundle"), Map.of()));
        perms.put("fixture.bundle", new AddonDescription.PermissionDeclaration(
                PermissionDefault.FALSE, "Bundle", List.of(SkyPermissions.BUNDLE_PLAYER), Map.of()));
        var desc = new AddonDescription("fixture_ext", "FixtureExt", "1.0.0", "1.0", "",
                List.of(), List.of(), List.of("Test"), perms);

        manager.registerExternal(externalPlugin, desc, new AetherAddon() {
            @Override
            public void onEnable(AddonContext context) {
            }
        });

        assertNotNull(registered.get("fixture.bundle"));
        assertNotNull(registered.get("fixture.leaf"));
        assertEquals(PermissionDefault.FALSE, registered.get("fixture.bundle").getDefault());
        assertEquals(Boolean.TRUE, playerBundle.getChildren().get("fixture.bundle"));
        assertEquals(Boolean.TRUE, registered.get("fixture.bundle").getChildren().get("fixture.leaf"));

        assertTrue(manager.unloadAddon("fixture_ext"));
        assertNull(registered.get("fixture.leaf"));
        assertNull(registered.get("fixture.bundle"));
        assertEquals(Map.of(SkyPermissions.PLAYER_HOME, true), playerBundle.getChildren());
    }

    private AddonManagerImpl manager(ComponentLogger logger) {
        var host = mock(Plugin.class, RETURNS_DEEP_STUBS);
        when(host.getPluginMeta().getVersion()).thenReturn("1.0.0");
        return new AddonManagerImpl(host, directory,
                ConfigManager.builder().format(YamlFormat.create()).build(), mock(AetherSkyProvider.class), logger);
    }

    private Path jar(String name, String descriptor) throws Exception {
        Path jar = directory.resolve(name + ".jar");
        try (var stream = new JarOutputStream(Files.newOutputStream(jar))) {
            stream.putNextEntry(new JarEntry("addon.yml"));
            stream.write(descriptor.getBytes(StandardCharsets.UTF_8));
            stream.closeEntry();
        }
        return jar;
    }
}
