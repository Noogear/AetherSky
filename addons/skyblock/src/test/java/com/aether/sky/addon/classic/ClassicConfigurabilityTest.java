package com.aether.sky.addon.classic;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

class ClassicConfigurabilityTest {

    @Test
    void classicConfigEmitsRequiresRestartDiffAndResolvesAnchorBlock(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path configFile = tempDir.resolve("classic.yml");
        ConfigHandle<ClassicConfig> handle = manager.load(ClassicConfig.class, configFile);
        ClassicConfig cfg = handle.get();

        assertEquals(Material.BEDROCK, cfg.effectiveStarterAnchorBlock());

        String yaml = Files.readString(configFile);
        String updated = yaml.replace("world-name: skyblock_world", "world-name: skyblock_custom");
        assertNotEquals(yaml, updated);
        Files.writeString(configFile, updated);

        var reloaded = handle.reload();
        assertTrue(reloaded.success());
        assertTrue(reloaded.diagnostics().hasWarnings(),
                "Changing @RequiresRestart world-name should emit a reload warning");
    }

    @Test
    void starterSchematicWriterUsesConfiguredAnchorMaterial(@TempDir Path tempDir) throws Exception {
        Path obsidianSchem = tempDir.resolve("obsidian_island.schem");
        StarterSchematicWriter.ensureStarterSchematic(obsidianSchem, Material.OBSIDIAN);
        assertTrue(Files.isRegularFile(obsidianSchem));
        byte[] rawBytes;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(obsidianSchem))) {
            rawBytes = in.readAllBytes();
        }
        String nbtText = new String(rawBytes, StandardCharsets.ISO_8859_1);
        assertTrue(nbtText.contains("minecraft:obsidian"),
                "Generated schematic palette should use configured anchor block minecraft:obsidian");
    }

    @Test
    void classicLangSupportsCommandPlaceholderTriStateButtonsAndDurationUnits(@TempDir Path tempDir) {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        MessageBundle bundle = MessageBundle.builder(manager, tempDir.resolve("lang"))
                .defaultLocale(Locale.US)
                .defaults(ResourceProvider.fromClassLoader(ClassicConfig.class.getClassLoader()),
                        DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        for (Locale loc : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            assertTrue(bundle.hasKey(loc, "common.tri-btn.allow"));
            assertTrue(bundle.hasKey(loc, "common.tri-btn.allow-active"));
            assertTrue(bundle.hasKey(loc, "common.tri-btn.deny"));
            assertTrue(bundle.hasKey(loc, "common.tri-btn.deny-active"));
            assertTrue(bundle.hasKey(loc, "common.tri-btn.inherit"));
            assertTrue(bundle.hasKey(loc, "common.tri-btn.inherit-active"));

            String noIsland = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "root.no-island", Placeholder.unparsed("command", "sb")));
            assertFalse(noIsland.contains("<command>"));

            String already = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "create.already-has-island", Placeholder.unparsed("command", "sb")));
            assertTrue(already.contains("/sb home"), "Expected /sb home in: " + already);

            String unitHours = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "common.unit-hours-minutes",
                            Placeholder.unparsed("hours", "2"),
                            Placeholder.unparsed("minutes", "15")));
            assertTrue(unitHours.contains("2") && unitHours.contains("15"));
        }
    }
}
