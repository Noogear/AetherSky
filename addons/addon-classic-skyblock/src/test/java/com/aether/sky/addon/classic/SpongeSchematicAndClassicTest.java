package com.aether.sky.addon.classic;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.world.nativeengine.SpongeSchematicReader;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SpongeSchematicAndClassicTest {

    @Test
    void starterSchematicWritesAndParsesValidSpongeV2Nbt(@TempDir Path tempDir) throws Exception {
        Path schem = tempDir.resolve("classic_island.schem");
        StarterSchematicWriter.ensureStarterSchematic(schem);
        assertTrue(Files.exists(schem));

        SpongeSchematicReader.ParsedSchematic parsed = SpongeSchematicReader.read(schem);
        assertEquals(2, parsed.version());
        assertEquals(5, parsed.width());
        assertEquals(7, parsed.height());
        assertEquals(5, parsed.length());
        assertEquals(-2, parsed.offsetX());
        assertEquals(-3, parsed.offsetY());
        assertEquals(-2, parsed.offsetZ());

        assertTrue(parsed.nonAirVoxels().stream().anyMatch(v -> v.blockDataString().equals("minecraft:bedrock")));
        assertTrue(parsed.nonAirVoxels().stream().anyMatch(v -> v.blockDataString().startsWith("minecraft:grass_block")));
        assertTrue(parsed.nonAirVoxels().stream().anyMatch(v -> v.blockDataString().startsWith("minecraft:oak_log")));
        assertTrue(parsed.nonAirVoxels().size() > 25);
    }

    @Test
    void classicConfigBindsDefaultsAndLangBundlesHaveFullKeyParity(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        ClassicConfig cfg = manager.load(ClassicConfig.class, tempDir.resolve("config.yml")).get();
        assertEquals(100, cfg.islandCenterY());
        assertEquals(60, cfg.inviteExpireSeconds());
        assertEquals(5, cfg.maxHomes());
        assertTrue(cfg.teleportOnCreate());
        assertTrue(cfg.teleportOnReset());
        assertTrue(cfg.teleportOnAccept());
        assertEquals(List.of("island", "skyblock"), cfg.effectiveCommandAliases());
        assertEquals("classic_island.schem", cfg.effectiveSchematics().get("default"));

        Path langDir = tempDir.resolve("lang");
        MessageBundle bundle = MessageBundle.builder(manager, langDir)
                .defaultLocale(Locale.US)
                .defaults(ResourceProvider.fromClassLoader(ClassicConfig.class.getClassLoader()),
                        DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        assertTrue(bundle.hasKey(Locale.US, "info.body"));
        assertTrue(bundle.hasKey(Locale.SIMPLIFIED_CHINESE, "info.body"));
        assertNotNull(bundle.render(Locale.SIMPLIFIED_CHINESE, "info.body",
                Placeholder.unparsed("owner", "Steve"),
                Placeholder.unparsed("gx", "0"),
                Placeholder.unparsed("gz", "0"),
                Placeholder.unparsed("cx", "0"),
                Placeholder.unparsed("cz", "0"),
                Placeholder.unparsed("radius", "64"),
                Placeholder.unparsed("max_radius", "200"),
                Placeholder.unparsed("members", "1"),
                Placeholder.unparsed("max_members", "8")));

        // Verify exact key parity between en_US.yml and zh_CN.yml
        Map<String, Object> enRaw = new org.yaml.snakeyaml.Yaml().load(Files.readString(langDir.resolve("en_US.yml")));
        Map<String, Object> zhRaw = new org.yaml.snakeyaml.Yaml().load(Files.readString(langDir.resolve("zh_CN.yml")));
        Set<String> enKeys = flattenKeys("", enRaw);
        Set<String> zhKeys = flattenKeys("", zhRaw);
        assertEquals(enKeys, zhKeys, "Classic addon en_US.yml and zh_CN.yml must have matching keys");
    }

    @SuppressWarnings("unchecked")
    private static Set<String> flattenKeys(String prefix, Map<String, Object> map) {
        Set<String> out = new HashSet<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> nested) {
                out.addAll(flattenKeys(path, (Map<String, Object>) nested));
            } else {
                out.add(path);
            }
        }
        return out;
    }
}
