package com.aether.sky.core.config;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.text.ParticleSpec;
import com.aether.text.SoundSpec;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.protection.ProtectionRuleRegistryImpl;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class P0ToP3ConfigurabilityTest {

    @Test
    void coreConfigExposesNewSectionsAndEmitsRequiresRestartDiffOnReload(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Path configFile = tempDir.resolve("config.yml");
        ConfigHandle<CoreConfig> handle = manager.load(CoreConfig.class, configFile);
        CoreConfig cfg = handle.get();

        // P0/P1/P2/P3 defaults
        assertEquals("aethersky", cfg.effectiveCommands().effectiveAdminCommand());
        assertEquals(CoreConfig.VoidRescueMode.CURRENT_OR_OWN, cfg.protection().effectiveVoidRescueMode());
        assertEquals(60, cfg.coop().defaultDurationMinutes());
        assertEquals(200, cfg.playerLifecycle().enterTitleFadeInMs());
        assertEquals(2.5f, cfg.playerLifecycle().fallingThreshold());
        assertTrue(cfg.playerLifecycle().cancelWarmupOnMove());
        assertTrue(cfg.playerLifecycle().cancelWarmupOnDamage());
        assertTrue(cfg.effectiveWorldEngine().defaultIgnoreAir());
        assertTrue(cfg.effectiveWorldEngine().clipToIslandBounds());

        CoreConfig.FeedbackSection fb = cfg.effectiveFeedback();
        assertNotNull(fb.islandCreateSound());
        assertNotEquals(SoundSpec.NONE, fb.islandCreateSound());
        assertNotEquals(ParticleSpec.NONE, fb.islandCreateParticle());

        // Modify a @RequiresRestart field and verify ConfigHandle.reload() reports a warning
        String yaml = Files.readString(configFile);
        String updated = yaml.replace("admin-command: aethersky", "admin-command: skyadmin");
        assertNotEquals(yaml, updated, "Expected admin-command in generated config.yml");
        Files.writeString(configFile, updated);

        var reloadResult = handle.reload();
        assertTrue(reloadResult.success());
        assertTrue(reloadResult.diagnostics().hasWarnings(),
                "Changing @RequiresRestart commands.admin-command should emit a reload warning");
    }

    @Test
    void protectionRulesV2AppliesBreakItemUseBucketAndPhysicalOverrides() {
        PermissionRegistryImpl perms = new PermissionRegistryImpl();
        ProtectionRuleRegistryImpl rules = new ProtectionRuleRegistryImpl();

        ProtectionRulesConfig overrideCfg = new ProtectionRulesConfig(
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                Map.of("DIAMOND_ORE", "harvest-crop", "SPAWNER", "none"),
                List.of("HOPPER"),
                Map.of(),
                List.of(),
                Map.of("ENDER_PEARL", "ignite"),
                List.of("FLINT_AND_STEEL"),
                Map.of("LAVA_BUCKET", "bucket-water"),
                Map.of("FARMLAND", "block-break", "STONE", "setting:crop-trample")
        );
        rules.applyConfigOverrides(overrideCfg, perms, ComponentLogger.logger("test"));

        assertEquals(BuiltInPermissions.HARVEST_CROP, rules.resolveBreak(Material.DIAMOND_ORE));
        assertEquals(BuiltInPermissions.BLOCK_BREAK, rules.resolveBreak(Material.SPAWNER));
        assertEquals(BuiltInPermissions.BLOCK_BREAK, rules.resolveBreak(Material.HOPPER));
        assertEquals(BuiltInPermissions.IGNITE, rules.resolveItemUse(Material.ENDER_PEARL));
        assertNull(rules.resolveItemUse(Material.FLINT_AND_STEEL));
        assertEquals(BuiltInPermissions.BUCKET_WATER, rules.resolveBucket(Material.LAVA_BUCKET, Material.AIR));
        assertEquals(BuiltInPermissions.BLOCK_BREAK, rules.resolvePhysical(Material.FARMLAND));
        assertFalse(rules.isPhysicalSettingTrample(Material.FARMLAND));
        assertTrue(rules.isPhysicalSettingTrample(Material.STONE));
    }

    @Test
    void worldEngineSectionExposesPasteDefaults() {
        CoreConfig.WorldEngineSection we = CoreConfig.WorldEngineSection.DEFAULTS;
        assertTrue(we.defaultIgnoreAir());
        assertTrue(we.defaultCopyEntities());
        assertTrue(we.defaultCopyBiomes());
        assertEquals(0, we.defaultRotationDegrees());
        assertTrue(we.clipToIslandBounds());
    }

    @Test
    void coreLangKeysRenderDynamicAdminAndPrimaryCommandPlaceholders(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        MessageBundle bundle = MessageBundle.builder(manager, tempDir.resolve("lang"))
                .defaultLocale(Locale.US)
                .defaults(ResourceProvider.fromClassLoader(CoreConfig.class.getClassLoader()),
                        DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();

        for (Locale loc : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            assertTrue(bundle.hasKey(loc, "island.enter-subtitle"));
            assertTrue(bundle.hasKey(loc, "island.leave-subtitle"));
            String whyText = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "admin.why-enabled", Placeholder.unparsed("command", "skyadmin")));
            assertTrue(whyText.contains("/skyadmin why"), "Expected /skyadmin why in: " + whyText);
        }
    }
}
