package com.aether.sky.addon.classic;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.kernel.ComponentContainer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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
        assertTrue(cfg.enableObsidianToLava());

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
    void classicLangRendersBlueprintEditorAndPreviewPlaceholders(@TempDir Path tempDir) {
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
            assertTrue(bundle.hasKey(loc, "preview.unavailable"));
            assertTrue(bundle.hasKey(loc, "preview.no-permission"));
            assertTrue(bundle.hasKey(loc, "blueprint-editor.badge-true"));
            assertTrue(bundle.hasKey(loc, "blueprint-editor.badge-false"));

            String noPerm = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "preview.no-permission", Placeholder.unparsed("permission", "aethersky.bp.vip")));
            assertTrue(noPerm.contains("aethersky.bp.vip"), "Expected permission placeholder in: " + noPerm);

            String promptBody = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "blueprint-editor.prompt-body",
                            Placeholder.unparsed("bundle", "default"),
                            Placeholder.unparsed("field", "cost")));
            assertTrue(promptBody.contains("default.cost"), "Expected bundle.field in: " + promptBody);

            String deleteBody = PlainTextComponentSerializer.plainText().serialize(
                    bundle.render(loc, "blueprint-gui.confirm-delete-body",
                            Placeholder.unparsed("id", "desert")));
            assertTrue(deleteBody.contains("desert"), "Expected bundle id in: " + deleteBody);
        }
    }

    @Test
    void obsidianToLavaConvertsBlockForPermittedPlayerAndRespectsConfigAndGameMode(@TempDir Path tempDir) {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .build();
        ClassicConfig cfg = manager.load(ClassicConfig.class, tempDir.resolve("classic.yml")).get();

        UUID ownerId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();

        World world = mock(World.class);
        Location loc = new Location(world, 10, 100, 10);
        Block obsidian = mock(Block.class);
        when(obsidian.getType()).thenReturn(Material.OBSIDIAN);
        when(obsidian.getLocation()).thenReturn(loc);

        Island island = mock(Island.class);
        IslandPermissionView perms = mock(IslandPermissionView.class);
        when(island.gameModeId()).thenReturn("skyblock");
        when(island.owner()).thenReturn(ownerId);
        when(island.permissions()).thenReturn(perms);
        when(perms.hasPermission(guestId, BuiltInPermissions.BUCKET_LAVA)).thenReturn(false);
        when(perms.hasPermission(guestId, BuiltInPermissions.BLOCK_BREAK)).thenReturn(false);

        SpatialIndex spatial = mock(SpatialIndex.class);
        when(spatial.getIslandAt(loc)).thenReturn(Optional.of(island));

        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.spatial()).thenReturn(spatial);
        when(api.isBypassing(any())).thenReturn(false);

        ItemStack mockLavaBucket = mock(ItemStack.class);
        when(mockLavaBucket.getType()).thenReturn(Material.LAVA_BUCKET);
        ClassicMechanicsListener listener = new ClassicMechanicsListener(api, "skyblock", () -> cfg, () -> mockLavaBucket);

        // Unauthorized guest should not convert obsidian
        Player guest = mock(Player.class);
        when(guest.getUniqueId()).thenReturn(guestId);
        ItemStack bucket = mock(ItemStack.class);
        when(bucket.getType()).thenReturn(Material.BUCKET);
        when(bucket.getAmount()).thenReturn(1);
        PlayerInteractEvent guestEv = new PlayerInteractEvent(guest, Action.RIGHT_CLICK_BLOCK, bucket, obsidian, org.bukkit.block.BlockFace.UP, EquipmentSlot.HAND);
        listener.onObsidianScoop(guestEv);
        verify(obsidian, never()).setType(Material.AIR);

        // Island owner converts obsidian -> air + lava bucket
        Player owner = mock(Player.class);
        PlayerInventory inv = mock(PlayerInventory.class);
        when(owner.getUniqueId()).thenReturn(ownerId);
        when(owner.getInventory()).thenReturn(inv);
        PlayerInteractEvent ownerEv = new PlayerInteractEvent(owner, Action.RIGHT_CLICK_BLOCK, bucket, obsidian, org.bukkit.block.BlockFace.UP, EquipmentSlot.HAND);
        listener.onObsidianScoop(ownerEv);
        verify(obsidian).setType(Material.AIR);
        verify(inv).setItemInMainHand(same(mockLavaBucket));
        verify(owner).playSound(eq(loc), eq(ClassicMechanicsListener.LAVA_FILL_SOUND), eq(1.0f), eq(1.0f));
    }

    @Test
    void blueprintUiIntegrationMountsMenusAndRegistersActionsOnSharedUiHost(@TempDir Path tempDir) {
        UiMountService mount = mock(UiMountService.class);
        when(mount.mountMenus(anyString(), any(), any(), any(), anyCollection(), any())).thenReturn(() -> {});
        when(mount.registerDataSource(anyString(), any())).thenReturn(() -> {});
        when(mount.registerAction(anyString(), any())).thenReturn(() -> {});
        when(mount.openMenu(eq("blueprint-manager"), any(), anyMap(), anyMap())).thenReturn(true);

        ComponentContainer services = ComponentContainer.standalone("test");
        services.register(UiMountService.class, mount, org.bukkit.plugin.ServicePriority.Normal, "as_ui");

        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.services()).thenReturn(services);
        var blueprints = mock(com.aether.sky.api.blueprint.BlueprintService.class);
        when(api.blueprints()).thenReturn(blueprints);

        AddonContext ctx = mock(AddonContext.class);
        when(ctx.api()).thenReturn(api);
        when(ctx.description()).thenReturn(new AddonDescription("as_skyblock", "AS-Skyblock", "1.0.0", "1.0",
                ClassicSkyblockAddon.class.getName(), List.of(), List.of(), List.of("AetherSky")));
        when(ctx.dataFolder()).thenReturn(tempDir);

        ClassicSkyblockAddon addon = mock(ClassicSkyblockAddon.class);
        SkyblockBlueprintUiIntegration integration = SkyblockBlueprintUiIntegration.tryRegister(ctx, addon);
        assertNotNull(integration);

        verify(mount).mountMenus(eq("as_skyblock"), eq(tempDir.resolve("menus")), any(), any(),
                eq(List.of("menus/blueprint-manager.yml", "menus/blueprint-editor.yml")), any());
        verify(mount).registerDataSource(eq("skyblock:bundles"), any());
        verify(mount, times(33)).registerAction(startsWith("skyblock:"), any());
        verify(mount).registerAction(eq("skyblock:delete-bundle-confirmed"), any());

        Player admin = mock(Player.class);
        when(blueprints.canManageBlueprints(admin)).thenReturn(true);
        assertTrue(integration.openList(admin));
        verify(mount).openMenu(eq("blueprint-manager"), eq(admin), anyMap(), anyMap());
    }

    @Test
    void classicAddonExposesAllConfiguredGameModePolicies(@TempDir Path tempDir) throws Exception {
        ConfigManager manager = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        Files.writeString(tempDir.resolve("config.yml"), """
                config-version: 2
                max-members: 12
                max-homes: 9
                invite-expire-seconds: 45
                create-cooldown-seconds: 120
                reset-cooldown-seconds: 240
                max-resets: 3
                teleport-on-create: false
                teleport-on-reset: false
                teleport-on-accept: false
                command-description: "Custom Skyblock Help"
                reset-allow-blueprint-choice: false
                """);

        MessageBundle coreMessages = MessageBundle.builder(manager, tempDir.resolve("core-lang"))
                .defaultLocale(Locale.US)
                .load();
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        when(api.messages()).thenReturn(coreMessages);

        AddonContext ctx = mock(AddonContext.class);
        when(ctx.api()).thenReturn(api);
        when(ctx.configManager()).thenReturn(manager);
        when(ctx.dataFolder()).thenReturn(tempDir);
        when(ctx.resources()).thenReturn(ResourceProvider.fromClassLoader(ClassicSkyblockAddon.class.getClassLoader()));
        when(ctx.logger()).thenReturn(mock(net.kyori.adventure.text.logger.slf4j.ComponentLogger.class));

        ClassicSkyblockAddon addon = new ClassicSkyblockAddon();
        addon.onLoad(ctx);

        assertEquals("skyblock", addon.gameModeId());
        assertEquals(12, addon.maxMembers());
        assertEquals(9, addon.maxHomes());
        assertEquals(45, addon.inviteExpireSeconds());
        assertEquals(120, addon.createCooldownSeconds());
        assertEquals(240, addon.resetCooldownSeconds());
        assertEquals(3, addon.maxResets());
        assertFalse(addon.teleportOnCreate());
        assertFalse(addon.teleportOnReset());
        assertFalse(addon.teleportOnAccept());
        assertEquals("Custom Skyblock Help", addon.commandDescription());
        assertFalse(addon.allowBlueprintChoiceOnReset());

        // Verify skyblock namespace registers player_resets / player_max_resets / player_resets_remaining
        var placeholders = mock(com.aether.sky.api.placeholder.PlaceholderRegistry.class);
        var expansion = com.aether.text.placeholder.registry.AetherPlaceholderHub.createLocal()
                .register(this, "aethersky", "Aether", "1", false);
        when(placeholders.contextKeys()).thenReturn(com.aether.sky.api.placeholder.PlaceholderRegistry.NOOP.contextKeys());
        when(ctx.placeholders("skyblock")).thenReturn(expansion.module("skyblock", "as_skyblock"));
        var players = mock(com.aether.sky.api.player.PlayerDataService.class);
        var meta = mock(com.aether.sky.api.player.PlayerMetaContainer.class);
        var quotas = mock(com.aether.sky.api.limit.QuotaResolver.class);
        var spatial = mock(SpatialIndex.class);
        var addons = mock(com.aether.sky.api.addon.AddonManager.class);
        var services = ComponentContainer.standalone("test");
        UUID pid = UUID.randomUUID();
        Player online = mock(Player.class);
        when(online.getUniqueId()).thenReturn(pid);
        when(online.getPlayer()).thenReturn(online);
        when(api.placeholders()).thenReturn(placeholders);
        when(api.players()).thenReturn(players);
        when(api.quotas()).thenReturn(quotas);
        when(api.spatial()).thenReturn(spatial);
        when(api.addons()).thenReturn(addons);
        when(addons.getAddon("as_ui")).thenReturn(Optional.empty());
        when(api.services()).thenReturn(services);
        when(players.meta(pid)).thenReturn(meta);
        when(meta.getOrDefault(com.aether.sky.api.player.PlayerMetaKeys.resetCount("skyblock"), 0)).thenReturn(2);
        when(spatial.getIslandByMember(pid)).thenReturn(Optional.empty());
        when(quotas.resolveQuota(eq(online), isNull(), eq("skyblock"), eq("resets"), eq(3))).thenReturn(5);

        addon.onEnable(ctx);
        assertEquals("2", expansion.resolve(online, "skyblock_player_resets"));
        assertEquals("5", expansion.resolve(online, "skyblock_player_max_resets"));
        assertEquals("3", expansion.resolve(online, "skyblock_player_resets_remaining"));
        assertNull(expansion.resolve(online, "skyblock_unknown"));
    }
}
