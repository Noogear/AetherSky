package com.aether.sky.core.addon;

import com.aether.config.core.ConfigManager;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonDescription;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
        var sort = AddonTopologicalSorter.sort(descriptions);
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
    }

    @Test
    void rejectsUnknownLegacyKeysMissingAndBadApiVersions() throws Exception {
        var manager = manager(ComponentLogger.logger(getClass()));
        String required = "id: fixture\nmain: example.Fixture\n";
        assertNotNull(manager.readDescription(jar("valid", required + "api-version: '1.0'\n")));
        var invalid = List.of("api-version: '1.0'\nsoftDepend: [other]\n", "apiVersion: '1.0'\n",
                "api-version: '2.0'\n", "api-version: 'invalid'\n", "");
        for (int i = 0; i < invalid.size(); i++) {
            assertNull(manager.readDescription(jar("invalid-" + i, required + invalid.get(i))), invalid.get(i));
        }
    }

    private AddonManagerImpl manager(ComponentLogger logger) {
        return new AddonManagerImpl(mock(Plugin.class), directory,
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
