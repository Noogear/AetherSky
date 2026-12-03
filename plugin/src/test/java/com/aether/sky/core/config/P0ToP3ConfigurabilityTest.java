package com.aether.sky.core.config;

import com.aether.common.format.NumberFormatConfig;
import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.paper.ParticleSpec;
import com.aether.config.paper.SoundSpec;
import com.aether.config.yaml.YamlFormat;
import com.aether.hologram.HologramDisplayOptions;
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
        assertTrue(cfg.effectiveHooks().vaultEconomyEnabled());
        assertEquals("Paradise (Alice)", cfg.effectiveHooks().effectiveMapMarkerLabel("Paradise", "Alice"));
        assertEquals("Bob's Island", cfg.effectiveHooks().effectiveMapMarkerLabel(null, "Bob"));
        assertEquals(CoreConfig.VoidRescueMode.CURRENT_OR_OWN, cfg.protection().effectiveVoidRescueMode());
        assertEquals(6000L, cfg.protection().timeLockDayTicks());
        assertEquals(18000L, cfg.protection().timeLockNightTicks());
        assertEquals(30, cfg.coop().quickExtendMinutes());
        assertFalse(cfg.coop().includeCoopInTeamChat());
        assertEquals(200, cfg.playerLifecycle().enterTitleFadeInMs());
        assertEquals(2.5f, cfg.playerLifecycle().fallingThreshold());
        assertTrue(cfg.playerLifecycle().cancelWarmupOnMove());
        assertTrue(cfg.playerLifecycle().cancelWarmupOnDamage());
        assertEquals(Material.LIME_STAINED_GLASS, cfg.effectiveBlueprints().effectiveRadiusPreviewMaterial());
        assertEquals("VILLAGER", cfg.effectiveVisuals().npcDefaultEntityType());
        assertEquals("OWNER", cfg.effectiveVisuals().npcDefaultSkinMode());
        HologramDisplayOptions holoOpts = cfg.effectiveVisuals().toHologramDisplayOptions();
        assertNotNull(holoOpts);
        assertEquals(220, holoOpts.lineWidth());

        CoreConfig.FeedbackSection fb = cfg.effectiveFeedback();
        assertNotNull(fb.islandCreateSound());
        assertNotEquals(SoundSpec.NONE, fb.islandCreateSound());
        assertNotEquals(ParticleSpec.NONE, fb.islandCreateParticle());
        assertNotEquals(SoundSpec.NONE, fb.obsidianToLavaSound());

        CoreConfig.UiSection ui = cfg.effectiveUi();
        assertTrue(ui.preferDialog());
        assertNotNull(ui.effectiveNumberFormat());
        assertEquals(NumberFormatConfig.DEFAULT, ui.effectiveNumberFormat());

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
    void visualAndBlueprintSectionDecodeColorsAndOptions() {
        CoreConfig.VisualSection customVisual = new CoreConfig.VisualSection(
                true, 5, 48.0, "|", true, 3, 48.0, "is panel",
                false, "Guide", "", 2.5, 1.0, 0.5, "is panel",
                "ALLAY", "NONE", "VERTICAL", "#80112233", (byte) -1, 180, false, true, 1.5f, 4
        );
        assertEquals("ALLAY", customVisual.npcDefaultEntityType());
        assertEquals("NONE", customVisual.npcDefaultSkinMode());
        HologramDisplayOptions opts = customVisual.toHologramDisplayOptions();
        assertEquals((byte) 1, opts.billboard());
        assertEquals(180, opts.lineWidth());
        assertEquals(0x80112233, opts.backgroundColor());
        assertEquals(1.5f, opts.scaleX());

        CoreConfig.BlueprintSection bp = CoreConfig.BlueprintSection.DEFAULTS;
        assertEquals(0xFF00B4FF, PaperCodecs.decodeArgbColor(bp.selectionEdgeParticleColor(), 0));
        assertEquals(0xFF55FF55, PaperCodecs.decodeArgbColor(bp.selectionOriginParticleColor(), 0));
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

            String previewText = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "blueprint.preview-started",
                            Placeholder.unparsed("bundle", "Classic"),
                            Placeholder.unparsed("seconds", "30"),
                            Placeholder.unparsed("command", "sb")));
            assertTrue(previewText.contains("/sb preview stop"), "Expected /sb preview stop in: " + previewText);
        }
    }
}
