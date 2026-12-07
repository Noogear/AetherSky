package com.aether.sky.core.permission;

import com.aether.database.DatabaseConfig;

import com.aether.config.bind.SyncMode;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.yaml.YamlFormat;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.IslandCoopPolicy;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.TemplateBindingMode;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.island.IslandCoopServiceImpl;
import com.aether.sky.core.island.IslandCoreState;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.island.SpatialIslandIndex;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class PermissionBitSetAndTemplateTest {

    @Test
    void bitSetSupportsTriStateOverlayAndBinaryRoundTrip() {
        TriStateBitSet base = TriStateBitSet.EMPTY
                .with(0, TriState.ALLOW)
                .with(3, TriState.DENY)
                .with(70, TriState.ALLOW);

        TriStateBitSet overlay = TriStateBitSet.EMPTY
                .with(3, TriState.ALLOW)
                .with(4, TriState.DENY);

        TriStateBitSet merged = overlay.overlayOver(base);
        assertEquals(TriState.ALLOW, merged.get(0));
        assertEquals(TriState.ALLOW, merged.get(3));
        assertEquals(TriState.DENY, merged.get(4));
        assertEquals(TriState.ALLOW, merged.get(70));
        assertEquals(TriState.INHERIT, merged.get(99));

        TriStateBitSet roundTrip = TriStateBitSet.fromBytes(merged.toBytes());
        assertEquals(TriState.ALLOW, roundTrip.get(0));
        assertEquals(TriState.ALLOW, roundTrip.get(3));
        assertEquals(TriState.DENY, roundTrip.get(4));
        assertEquals(TriState.ALLOW, roundTrip.get(70));
    }

    @Test
    void linkedTemplatesPropagateUpdatesWhileSnapshotRemainsIsolated(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "perm_test" + ".db", "127.0.0.1", 3306, "perm_test", "root", "", "aethersky_"
        , false, true, 1, 1200L);

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io)) {
            PermissionTemplateServiceImpl tplSvc = new PermissionTemplateServiceImpl(
                    registry, spatial, storage, io, null, null, null
            );

            UUID owner = UUID.randomUUID();
            UUID memberLinked = UUID.randomUUID();
            UUID memberSnapshot = UUID.randomUUID();
            UUID guest = UUID.randomUUID();

            IslandImpl islandA = new IslandImpl(
                    UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                    0L, "skyblock", 0, 0, 256, 100, 256, 32, 8, 24, owner, registry
            );
            UUID roleLinkedId = UUID.randomUUID();
            UUID roleSnapId = UUID.randomUUID();
            islandA.membership().putRole(new IslandRole(roleLinkedId, "linked_role", 10, null));
            islandA.membership().putRole(new IslandRole(roleSnapId, "snap_role", 10, null));
            islandA.membership().putMember(new IslandMember(memberLinked, roleLinkedId, Instant.now()));
            islandA.membership().putMember(new IslandMember(memberSnapshot, roleSnapId, Instant.now()));
            spatial.index(islandA);

            var tpl = tplSvc.createTemplate(
                    "builder_custom", "Builder", TemplateScope.ROLE, TemplateSource.PLAYER_CUSTOM, owner,
                    Map.of(BuiltInPermissions.BLOCK_BREAK.key(), TriState.ALLOW,
                            BuiltInPermissions.REDSTONE.key(), TriState.DENY)
            ).join();

            tplSvc.applyToRole(islandA, roleLinkedId, tpl.id(), TemplateBindingMode.LINKED).join();
            tplSvc.applyToRole(islandA, roleSnapId, tpl.id(), TemplateBindingMode.SNAPSHOT).join();

            assertTrue(islandA.permissions().hasPermission(memberLinked, BuiltInPermissions.BLOCK_BREAK));
            assertFalse(islandA.permissions().hasPermission(memberLinked, BuiltInPermissions.REDSTONE));
            assertTrue(islandA.permissions().hasPermission(memberSnapshot, BuiltInPermissions.BLOCK_BREAK));
            assertFalse(islandA.permissions().hasPermission(memberSnapshot, BuiltInPermissions.REDSTONE));

            // Member override wins over role template
            int redstoneId = registry.permissionId(BuiltInPermissions.REDSTONE);
            islandA.memberOverrideBitsMap().put(memberLinked, TriStateBitSet.EMPTY.with(redstoneId, TriState.ALLOW));
            islandA.recompilePermissions(tplSvc::getInternal);
            assertTrue(islandA.permissions().hasPermission(memberLinked, BuiltInPermissions.REDSTONE));

            // Updating template propagates to LINKED role immediately, NOT SNAPSHOT role
            tplSvc.updateTemplate(tpl.id(), Map.of(
                    BuiltInPermissions.BLOCK_BREAK.key(), TriState.DENY,
                    BuiltInPermissions.REDSTONE.key(), TriState.ALLOW
            )).join();

            assertFalse(islandA.permissions().hasPermission(memberLinked, BuiltInPermissions.BLOCK_BREAK));
            assertTrue(islandA.permissions().hasPermission(memberSnapshot, BuiltInPermissions.BLOCK_BREAK));
            assertFalse(islandA.permissions().hasPermission(memberSnapshot, BuiltInPermissions.REDSTONE));

            // Owner always allowed; guest falls back to guest default
            assertTrue(islandA.permissions().hasPermission(owner, BuiltInPermissions.ADMIN_OVERRIDE));
            assertFalse(islandA.permissions().hasPermission(guest, BuiltInPermissions.BLOCK_BREAK));

            // Setting template
            var settingTpl = tplSvc.createTemplate(
                    "peaceful", "Peaceful", TemplateScope.SETTING, TemplateSource.SERVER_PRESET, null,
                    Map.of(BuiltInSettings.PVP.key(), TriState.DENY, BuiltInSettings.MOB_SPAWN_HOSTILE.key(), TriState.DENY)
            ).join();
            tplSvc.applyToSettings(islandA, settingTpl.id(), TemplateBindingMode.LINKED).join();
            assertFalse(islandA.permissions().getSetting(BuiltInSettings.PVP));
            assertFalse(islandA.permissions().getSetting(BuiltInSettings.MOB_SPAWN_HOSTILE));

            // Load hydrated check from real DB rows
            var hydrated = storage.hydrateAll(registry);
            tplSvc.loadHydrated(hydrated.templates(), List.of(islandA));
            assertFalse(islandA.permissions().hasPermission(memberLinked, BuiltInPermissions.BLOCK_BREAK));

            // Rename player custom template works; server preset cannot be renamed
            var renamed = tplSvc.renameTemplate(tpl.id(), "builder_v2", "Builder V2").join();
            assertEquals("builder_v2", renamed.key());
            assertEquals("Builder V2", renamed.displayName());
            assertTrue(tplSvc.findTemplate("builder_v2", owner).isPresent());
            assertThrows(Exception.class, () -> tplSvc.renameTemplate(settingTpl.id(), "x", "X").join());
        }
    }

    @Test
    void fourTierPresetsLoadAndTemporaryCoopExpiresAndRevokesOnOwnerOffline(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "coop_test" + ".db", "127.0.0.1", 3306, "coop_test", "root", "", "aethersky_"
        , false, true, 1, 1200L);
        ConfigManager cfgMgr = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io)) {
            PermissionTemplateServiceImpl tplSvc = new PermissionTemplateServiceImpl(
                    registry, spatial, storage, io, new NoOpClusterSyncBus("test"),
                    cfgMgr, tempDir.resolve("templates"),
                    ResourceProvider.fromClassLoader(CoreConfig.class.getClassLoader())
            );
            var hydrated = storage.hydrateAll(registry);
            tplSvc.loadHydrated(hydrated.templates(), List.of());

            assertEquals(12, tplSvc.listPresets().size());
            assertTrue(tplSvc.findTemplate("roles/treasurer", null).isPresent());
            assertTrue(tplSvc.findTemplate("roles/shop-clerk", null).isPresent());
            assertTrue(tplSvc.findTemplate("settings/commercial-island", null).isPresent());
            assertTrue(tplSvc.findTemplate("roles/co-owner", null).isPresent());
            assertTrue(tplSvc.findTemplate("roles/member", null).isPresent());
            assertTrue(tplSvc.findTemplate("roles/coop", null).isPresent());
            assertTrue(tplSvc.findTemplate("roles/guest", null).isPresent());
            assertTrue(tplSvc.findTemplate("settings/default", null).isPresent());
            var bankGroup = com.aether.sky.api.permission.FlagGroup.of(
                    new org.bukkit.NamespacedKey("as_bank", "bank"), "as_bank:group.bank", 65);
            var bankUse = com.aether.sky.api.permission.IslandPermission.of(
                    new org.bukkit.NamespacedKey("as_bank", "bank-use"), bankGroup, false, false);
            registry.registerGroup(bankGroup);
            registry.registerPermission(bankUse);
            tplSvc.resyncPresetsIfNeeded();
            assertEquals(TriState.ALLOW, tplSvc.findTemplate("roles/co-owner", null).orElseThrow().entries().get(bankUse.key()));
            var savedBank = tplSvc.saveServerPreset("roles/test-bank", "Test Bank", TemplateScope.ROLE,
                    Map.of(bankUse.key(), TriState.DENY)).join();
            assertEquals(TriState.DENY, savedBank.entries().get(bankUse.key()));
            assertTrue(java.nio.file.Files.readString(tempDir.resolve("templates/roles/test-bank.yml"))
                    .contains("as_bank:bank-use: DENY"));
            // Short-name lookup also resolves built-in presets
            assertEquals("roles/guest", tplSvc.findTemplate("guest", null).orElseThrow().key());
            assertEquals("settings/default", tplSvc.findTemplate("default", null).orElseThrow().key());

            AetherExecutors exec = new AetherExecutors() {
                @Override
                public Executor io() {
                    return Runnable::run;
                }

                @Override
                public Executor compute() {
                    return Runnable::run;
                }
            };
            Plugin mockPlugin = mock(Plugin.class);
            IslandCoreState coreState = new IslandCoreState(
                    mockPlugin, exec, new AetherScheduler(mockPlugin),
                    spatial, storage, registry, tplSvc,
                    () -> mock(WorldEditEngine.class), id -> null,
                    new NoOpClusterSyncBus("test"), 2, null, null, null
            );
            IslandCoopServiceImpl manager = new IslandCoopServiceImpl(coreState);

            UUID owner = UUID.randomUUID();
            UUID helper = UUID.randomUUID();
            UUID guest = UUID.randomUUID();

            IslandImpl island = new IslandImpl(
                    UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                    0L, "skyblock", 0, 0, 256, 100, 256, 32, 8, 24, owner, registry
            );
            storage.insertIsland(island, 1L, false).join();
            island.setGuestLinkedTemplateId(tplSvc.findTemplate("roles/guest", null).orElseThrow().id());
            tplSvc.rebuildReverseLinks(island);
            island.recompilePermissions(tplSvc::getInternal);
            spatial.index(island);

            // Verify 4-tier permission preset semantics
            var guestTpl = tplSvc.findTemplate("roles/guest", null).orElseThrow();
            assertEquals(com.aether.sky.api.permission.TemplateScope.GUEST, guestTpl.scope());
            var coopTpl = tplSvc.findTemplate("roles/coop", null).orElseThrow();

            // Guest cannot break blocks, ride entities, use anvils/ender_pearls/portals, but can trade/fish/use doors/enchanting/elytra
            assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.BLOCK_BREAK));
            assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.PORTAL_USE));
            assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.ENDER_PEARL));
            assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.ANVIL));
            assertFalse(island.permissions().hasPermission(guest, BuiltInPermissions.RIDE_ENTITY));
            assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.DOOR));
            assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.VILLAGER_TRADE));
            assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.FISHING));
            assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.ENCHANTING));
            assertTrue(island.permissions().hasPermission(guest, BuiltInPermissions.ELYTRA_GLIDE));

            var coop = manager.addCoop(island, helper, owner, CoopGrantOptions.DEFAULTS).join();
            assertFalse(coop.isExpired(Instant.now()));
            assertTrue(island.membership().isActiveCoop(helper));
            assertTrue(island.membership().isTrusted(helper));
            // Helper CAN build, open chest, throw ender pearl, while dangerous/grief-prone/admin flags stay DENY
            assertTrue(island.permissions().hasPermission(helper, BuiltInPermissions.BLOCK_BREAK));
            assertTrue(island.permissions().hasPermission(helper, BuiltInPermissions.CONTAINER_OPEN));
            assertTrue(island.permissions().hasPermission(helper, BuiltInPermissions.ENDER_PEARL));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.BREAK_SPAWNER));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.BREAK_HOPPER));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.BUCKET_LAVA));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.IGNITE));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.SHULKER_BOX));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.HOPPER));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.DRAGON_EGG));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.INVITE_MEMBER));
            assertEquals(coopTpl.id(), coop.templateId());

            // Owner going offline revokes coop immediately (default revokeOnOwnerOffline = true)
            assertEquals(1, manager.handlePlayerQuitForCoops(owner));
            assertFalse(island.membership().isActiveCoop(helper));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.BLOCK_BREAK));

            // Expired countdown coop falls through and is cleaned up by sweepExpiredCoops()
            var shortCoop = manager.addCoop(
                    island, helper, owner,
                    new CoopGrantOptions(null, Duration.ofMillis(1), false, false, false)
            ).join();
            Thread.sleep(15);
            assertTrue(shortCoop.isExpired(Instant.now()));
            assertFalse(island.membership().isActiveCoop(helper));
            assertFalse(island.permissions().hasPermission(helper, BuiltInPermissions.BLOCK_BREAK));
            assertEquals(1, manager.sweepExpiredCoops());
            assertTrue(island.membership().coops().isEmpty());
        }
    }

    @Test
    void playerConfigurableCoopPolicyAndAllMembersOfflineAndLiveUpdate(@TempDir Path tempDir) throws Exception {
        PermissionRegistryImpl registry = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        DatabaseConfig dbCfg = new DatabaseConfig("SQLITE", "data/" + "coop_policy_test" + ".db", "127.0.0.1", 3306, "coop_policy_test", "root", "", "aethersky_"
        , false, true, 1, 1200L);
        ConfigManager cfgMgr = ConfigManager.builder()
                .format(YamlFormat.create())
                .codecs(PaperCodecs::registerDefaults)
                .syncMode(SyncMode.PATCH_MISSING)
                .build();

        try (var io = Executors.newSingleThreadExecutor();
             HikariStorageEngine storage = new HikariStorageEngine(dbCfg, tempDir, io)) {
            PermissionTemplateServiceImpl tplSvc = new PermissionTemplateServiceImpl(
                    registry, spatial, storage, io, new NoOpClusterSyncBus("test"),
                    cfgMgr, tempDir.resolve("templates"),
                    ResourceProvider.fromClassLoader(CoreConfig.class.getClassLoader())
            );
            var hydrated = storage.hydrateAll(registry);
            tplSvc.loadHydrated(hydrated.templates(), List.of());

            AetherExecutors exec = new AetherExecutors() {
                @Override
                public Executor io() {
                    return Runnable::run;
                }

                @Override
                public Executor compute() {
                    return Runnable::run;
                }
            };
            Plugin mockPlugin = mock(Plugin.class);
            IslandCoreState coreState = new IslandCoreState(
                    mockPlugin, exec, new AetherScheduler(mockPlugin),
                    spatial, storage, registry, tplSvc,
                    () -> mock(WorldEditEngine.class), id -> null,
                    new NoOpClusterSyncBus("test"), 2, null, null, null
            );
            IslandCoopServiceImpl manager = new IslandCoopServiceImpl(coreState);
            java.util.Set<UUID> online = new java.util.HashSet<>();
            coreState.setOnlineCheckerForTesting(online::contains);

            UUID owner = UUID.randomUUID();
            UUID permMember = UUID.randomUUID();
            UUID helper = UUID.randomUUID();
            online.add(owner);
            online.add(permMember);
            online.add(helper);

            IslandImpl island = new IslandImpl(
                    UUID.randomUUID(), "classic", Instant.now(), IslandStatus.ACTIVE,
                    0L, "skyblock", 0, 0, 256, 100, 256, 32, 8, 24, owner, registry
            );
            storage.insertIsland(island, 1L, false).join();
            island.setMetaChangeHook(storage::queueMetaChange);
            UUID memberRoleId = UUID.randomUUID();
            island.membership().putRole(new IslandRole(memberRoleId, "member", 10, tplSvc.findTemplate("roles/member", null).orElseThrow().id()));
            island.membership().putMember(new IslandMember(permMember, memberRoleId, Instant.now()));
            tplSvc.rebuildReverseLinks(island);
            island.recompilePermissions(tplSvc::getInternal);
            spatial.index(island);

            // Player configures island coop policy: no countdown (0m), keep on owner offline, revoke when all team offline or coop offline
            IslandCoopPolicy updatedPolicy = manager.updateCoopPolicy(
                    island, new IslandCoopPolicy("roles/coop", 0, false, true, true)
            ).join();
            assertEquals("roles/coop", updatedPolicy.defaultTemplateKey());
            assertEquals(0, updatedPolicy.defaultDurationMinutes());
            assertFalse(Boolean.TRUE.equals(updatedPolicy.revokeOnOwnerOffline()));
            assertTrue(Boolean.TRUE.equals(updatedPolicy.revokeOnAllMembersOffline()));
            assertTrue(Boolean.TRUE.equals(updatedPolicy.revokeOnCoopOffline()));
            assertEquals(0, island.meta().get(IslandCoopPolicy.KEY_DEFAULT_DURATION_MINUTES).orElseThrow());

            // Grant with DEFAULTS inherits the island's custom policy
            var coop = manager.addCoop(island, helper, owner, CoopGrantOptions.DEFAULTS).join();
            assertNull(coop.expiresAt());
            assertFalse(coop.revokeOnOwnerOffline());
            assertTrue(coop.revokeOnAllMembersOffline());
            assertTrue(coop.revokeOnCoopOffline());

            // Owner leaves while permMember stays online -> coop remains active
            online.remove(owner);
            assertEquals(0, manager.handlePlayerQuitForCoops(owner));
            assertTrue(island.membership().isActiveCoop(helper));

            // Last permanent member leaves -> all team offline revokes coop
            online.remove(permMember);
            assertEquals(1, manager.handlePlayerQuitForCoops(permMember));
            assertFalse(island.membership().isActiveCoop(helper));

            // Live updateCoop toggles timer (finite -> permanent -> finite), flags, and template
            online.add(owner);
            manager.addCoop(island, helper, owner, new CoopGrantOptions(null, Duration.ofMinutes(30), false, false, false)).join();
            var toPermanent = manager.updateCoop(island, helper, new CoopGrantOptions(null, Duration.ZERO, true, false, false)).join();
            assertNull(toPermanent.expiresAt());
            assertTrue(toPermanent.revokeOnOwnerOffline());

            var memberTplId = tplSvc.findTemplate("roles/member", null).orElseThrow().id();
            var toFiniteAndMemberTpl = manager.updateCoop(island, helper, new CoopGrantOptions(memberTplId, Duration.ofMinutes(15), null, null, null)).join();
            assertNotNull(toFiniteAndMemberTpl.expiresAt());
            assertEquals(memberTplId, toFiniteAndMemberTpl.templateId());
            assertTrue(island.permissions().hasPermission(helper, BuiltInPermissions.BREAK_SPAWNER));
        }
    }
}
