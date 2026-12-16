package com.aether.sky.addon.advancements;

import com.aether.action.Action;
import com.aether.advancement.config.DeclarativeAdvancementLoader;
import com.aether.advancement.model.MemberLeavePolicy;
import com.aether.advancement.model.TeamDisbandPolicy;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.extension.ResourceScope;
import com.aether.quests.api.ChallengeService;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AddonDescription;
import com.aether.sky.api.addon.AddonManager;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.trigger.TriggerService;
import com.aether.trigger.scope.ScopeType;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class QuestAddonSupportTest {

    @Test
    void parsesChallengePackHonoringCustomScopeAtomicSubmitAndFullMetadata(@TempDir Path temp) throws Exception {
        Path tiersDir = temp.resolve("challenges/tiers");
        Path itemsDir = temp.resolve("challenges/items/custom");
        Files.createDirectories(tiersDir);
        Files.createDirectories(itemsDir);

        Files.writeString(tiersDir.resolve("solo.yml"), """
                id: solo
                scope: PLAYER
                order: 1
                waiver: 2
                enabled: true
                title: 'Solo Tier'
                description: 'Solo description'
                icon: DIAMOND
                locked-icon: BARRIER
                unlock-requirements: 'true'
                tier-rewards:
                  - 'tell: unlocked'
                """, StandardCharsets.UTF_8);

        Files.writeString(tiersDir.resolve("default_island.yml"), """
                id: default_island
                order: 0
                """, StandardCharsets.UTF_8);

        Files.writeString(itemsDir.resolve("solo_crop.yml"), """
                id: as_advancements:solo_crop
                tier: solo
                scope: PLAYER
                atomic-submit: true
                repeatable: true
                max-times: 5
                cooldown: 30m
                points: 15
                min-online-ratio: 0.5
                leave-policy: RESET_IF_INCOMPLETE
                disband-policy: KEEP
                title: 'Solo Crop'
                description: 'Harvest solo crops'
                icon: CARROT
                enabled: false
                requirements: 'true'
                objectives:
                  - { trigger: 'interactive:submit_item', item: 'minecraft:carrot', amount: 32 }
                first-rewards:
                  - 'tell: first'
                repeat-rewards:
                  - 'tell: repeat'
                on-complete:
                  - 'tell: done'
                on-deny:
                  - 'tell: denied'
                on-cooldown:
                  - 'tell: cd'
                on-max-times:
                  - 'tell: max'
                """, StandardCharsets.UTF_8);

        Files.writeString(itemsDir.resolve("island_default.yml"), """
                id: as_advancements:island_default
                tier: default_island
                objectives:
                  - { trigger: 'interactive:checkmark' }
                """, StandardCharsets.UTF_8);

        var actions = com.aether.action.ActionRegistry.createDefault();
        ChallengeService.Pack pack = QuestAddonSupport.parsePack(temp, "as_advancements", actions);

        assertEquals(2, pack.tiers().size());
        var soloTier = pack.tiers().stream().filter(t -> t.id().equals("solo")).findFirst().orElseThrow();
        assertEquals(ScopeType.PLAYER, soloTier.scope());
        assertEquals("as_advancements", soloTier.owner());
        assertEquals(1, soloTier.order());
        assertEquals(2, soloTier.waiver());
        assertEquals("Solo Tier", soloTier.title());
        assertEquals("Solo description", soloTier.description());
        assertEquals("DIAMOND", soloTier.icon());
        assertEquals("BARRIER", soloTier.lockedIcon());
        assertTrue(soloTier.enabled());
        assertFalse(soloTier.tierRewards().isEmpty());

        var defaultTier = pack.tiers().stream().filter(t -> t.id().equals("default_island")).findFirst().orElseThrow();
        assertEquals(ScopeType.ISLAND, defaultTier.scope(), "Omitted scope must default to ISLAND");

        assertEquals(2, pack.challenges().size());
        var soloChallenge = pack.challenges().stream()
                .filter(d -> d.id().equals("as_advancements:solo_crop")).findFirst().orElseThrow();
        assertEquals(ScopeType.PLAYER, soloChallenge.scope());
        assertEquals("as_advancements", soloChallenge.owner());
        assertTrue(soloChallenge.atomicSubmit());
        assertTrue(soloChallenge.repeatable());
        assertEquals(5, soloChallenge.maxTimes());
        assertEquals(1_800_000L, soloChallenge.cooldownMillis());
        assertEquals(15, soloChallenge.points());
        assertEquals(0.5, soloChallenge.minOnlineRatio(), 1e-9);
        assertEquals(MemberLeavePolicy.RESET_IF_INCOMPLETE, soloChallenge.leavePolicy());
        assertEquals(TeamDisbandPolicy.KEEP, soloChallenge.disbandPolicy());
        assertEquals("Solo Crop", soloChallenge.title());
        assertEquals("Harvest solo crops", soloChallenge.description());
        assertEquals("CARROT", soloChallenge.icon());
        assertFalse(soloChallenge.enabled());
        assertFalse(soloChallenge.firstRewards().isEmpty());
        assertFalse(soloChallenge.repeatRewards().isEmpty());
        assertFalse(soloChallenge.onComplete().isEmpty());
        assertFalse(soloChallenge.onDeny().isEmpty());
        assertFalse(soloChallenge.onCooldown().isEmpty());
        assertFalse(soloChallenge.onMaxTimes().isEmpty());

        var islandChallenge = pack.challenges().stream()
                .filter(d -> d.id().equals("as_advancements:island_default")).findFirst().orElseThrow();
        assertEquals(ScopeType.ISLAND, islandChallenge.scope());
        assertFalse(islandChallenge.atomicSubmit());
    }

    @Test
    void bundledPresetsParseCleanlyWithBareSkyOwnIslandAndAtomicSubmit() throws Exception {
        var resourcesRoot = Path.of("src/main/resources");
        var actions = com.aether.action.ActionRegistry.createDefault();
        actions.register(com.aether.action.ConditionType.flag(com.aether.action.ActionKeys.of("aethersky", "sky_own_island"), "skyblock", _ -> true));
        actions.register(com.aether.action.ActionType.reward(com.aether.action.ActionKeys.of("aethersky", "sky_bank"), _ -> _ -> com.aether.action.ActionResult.CONTINUE));
        actions.register(com.aether.action.ActionType.reward(com.aether.action.ActionKeys.of("aether", "give_item"), _ -> _ -> com.aether.action.ActionResult.CONTINUE));

        // Bundled challenges parse with atomic-submit: true
        var challengePack = QuestAddonSupport.parsePack(resourcesRoot, "as_advancements", actions);
        assertEquals(1, challengePack.tiers().size());
        assertEquals(1, challengePack.challenges().size());
        var wheat = challengePack.challenges().getFirst();
        assertEquals("as_advancements:wheat_bundle", wheat.id());
        assertEquals(ScopeType.ISLAND, wheat.scope());
        assertTrue(wheat.atomicSubmit());
        assertEquals(10, wheat.points());
        assertEquals("WHEAT", wheat.icon());

        // Bundled achievements compile cleanly with bare sky_own_island
        var advLoader = new DeclarativeAdvancementLoader(actions);
        var advPack = advLoader.directory(resourcesRoot.resolve("achievements"), "as_advancements",
                DeclarativeAdvancementLoader.Settings.DEFAULT);
        assertEquals(1, advPack.tabs().size());
        assertEquals(5, advPack.nodes().size());
    }

    @Test
    void nearbyScanPolicyEnforcesOwnActiveIslandForBlocksEntitiesAndLocations() {
        var islandId = UUID.randomUUID();
        var otherIslandId = UUID.randomUUID();
        var memberId = UUID.randomUUID();
        var coopId = UUID.randomUUID();

        var ownIsland = mockActiveIsland(islandId, memberId);
        var otherIsland = mockActiveIsland(otherIslandId, UUID.randomUUID());

        var spatial = mock(SpatialIndex.class);
        when(spatial.getIslandByMember(memberId)).thenReturn(Optional.of(ownIsland));
        when(spatial.getIslandByMember(coopId)).thenReturn(Optional.of(ownIsland)); // Coop excluded by isMember == false
        when(spatial.getIslandAt(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            String w = inv.getArgument(0);
            int x = inv.getArgument(1);
            int z = inv.getArgument(2);
            if ("sky".equals(w) && x >= 0 && x <= 32 && z >= 0 && z <= 32) return Optional.of(ownIsland);
            if ("sky".equals(w) && x >= 100 && x <= 132 && z >= 100 && z <= 132) return Optional.of(otherIsland);
            return Optional.empty();
        });

        var scopes = new SkyIslandScopeProvider(spatial, _ -> true);
        var policy = QuestAddonSupport.createScanPolicy(spatial, scopes);

        var world = mock(World.class);
        when(world.getName()).thenReturn("sky");
        var member = mock(Player.class);
        when(member.getUniqueId()).thenReturn(memberId);
        var coop = mock(Player.class);
        when(coop.getUniqueId()).thenReturn(coopId);

        var ownBlock = mock(Block.class);
        when(ownBlock.getWorld()).thenReturn(world);
        when(ownBlock.getX()).thenReturn(16);
        when(ownBlock.getZ()).thenReturn(16);

        var foreignBlock = mock(Block.class);
        when(foreignBlock.getWorld()).thenReturn(world);
        when(foreignBlock.getX()).thenReturn(110);
        when(foreignBlock.getZ()).thenReturn(110);

        var wildernessBlock = mock(Block.class);
        when(wildernessBlock.getWorld()).thenReturn(world);
        when(wildernessBlock.getX()).thenReturn(500);
        when(wildernessBlock.getZ()).thenReturn(500);

        var ownEntity = mock(Entity.class);
        when(ownEntity.getLocation()).thenReturn(new Location(world, 10, 64, 10));
        var foreignEntity = mock(Entity.class);
        when(foreignEntity.getLocation()).thenReturn(new Location(world, 120, 64, 120));

        assertTrue(policy.allowBlock(member, ownBlock));
        assertFalse(policy.allowBlock(member, foreignBlock));
        assertFalse(policy.allowBlock(member, wildernessBlock));
        assertFalse(policy.allowBlock(coop, ownBlock));

        assertTrue(policy.allowEntity(member, ownEntity));
        assertFalse(policy.allowEntity(member, foreignEntity));
        assertFalse(policy.allowEntity(coop, ownEntity));

        assertTrue(policy.allowLocation(member, new Location(world, 5, 64, 5)));
        assertFalse(policy.allowLocation(member, new Location(world, 500, 64, 500)));
    }

    @Test
    void degradesGracefullyWhenAdvancementServiceAndAetherQuestsAreAbsent(@TempDir Path temp) throws Exception {
        var server = mock(Server.class, RETURNS_DEEP_STUBS);
        var pm = mock(PluginManager.class);
        var sm = mock(ServicesManager.class);
        var globalScheduler = mock(GlobalRegionScheduler.class);
        var asyncScheduler = mock(AsyncScheduler.class);
        when(globalScheduler.runAtFixedRate(any(), any(), anyLong(), anyLong())).thenReturn(mock(ScheduledTask.class));
        when(server.getPluginManager()).thenReturn(pm);
        when(server.getServicesManager()).thenReturn(sm);
        when(server.getGlobalRegionScheduler()).thenReturn(globalScheduler);
        when(server.getAsyncScheduler()).thenReturn(asyncScheduler);
        when(pm.isPluginEnabled("AetherQuests")).thenReturn(false);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getServicesManager).thenReturn(sm);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::getGlobalRegionScheduler).thenReturn(globalScheduler);
            bukkit.when(Bukkit::getAsyncScheduler).thenReturn(asyncScheduler);

            var hostPlugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
            when(hostPlugin.getServer()).thenReturn(server);
            when(hostPlugin.getName()).thenReturn("AetherSkyGracefulTest");

            var configManager = ConfigManager.builder().format(YamlFormat.create()).build();
            ResourceProvider resources = path -> {
                Path resolved = Path.of("src/main/resources").resolve(path);
                try {
                    return Files.exists(resolved) ? Files.newInputStream(resolved) : null;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };
            var parentMessages = MessageBundle.builder(configManager, temp.resolve("parent-lang"))
                    .defaultLocale(Locale.US).load();

            var spatial = mock(SpatialIndex.class);
            var perms = mock(PermissionRegistry.class);
            var addons = mock(AddonManager.class);
            when(addons.getAddon(anyString())).thenReturn(Optional.empty());
            var commands = mock(IslandCommandRegistry.class);
            var api = mock(AetherSkyProvider.class);
            when(api.plugin()).thenReturn(hostPlugin);
            when(api.messages()).thenReturn(parentMessages);
            when(api.spatial()).thenReturn(spatial);
            when(api.permissions()).thenReturn(perms);
            when(api.addons()).thenReturn(addons);
            when(api.players()).thenReturn(mock(PlayerDataService.class));
            when(api.commandRegistry()).thenReturn(commands);

            var scope = new ResourceScope();
            var ctx = mock(AddonContext.class);
            var desc = new AddonDescription("as_advancements", "AS-Advancements", "1.0.0", "1.0", "",
                    List.of(), List.of("as_ui", "as_bank", "as_biomes"), List.of("AetherSky"), Map.of());
            when(ctx.description()).thenReturn(desc);
            when(ctx.dataFolder()).thenReturn(temp.resolve("addon"));
            when(ctx.configManager()).thenReturn(configManager);
            when(ctx.resources()).thenReturn(resources);
            when(ctx.api()).thenReturn(api);
            when(ctx.logger()).thenReturn(ComponentLogger.logger("Test"));
            when(ctx.scope()).thenReturn(scope);
            when(ctx.onCleanup(any())).thenAnswer(inv -> scope.track(inv.getArgument(0)));
            when(ctx.commandRegistry()).thenReturn(commands);

            var addon = new AdvancementsAddon();
            try {
                addon.onLoad(ctx);
                addon.onEnable(ctx);

                var triggers = TriggerService.sharedOrLocal(hostPlugin);
                assertNotNull(triggers.scopes().provider(ScopeType.ISLAND), "ISLAND scope must still be registered");
                assertTrue(triggers.bus().isRegistered("sky:has_island"));
                assertTrue(triggers.bus().isRegistered("sky:island_level"));
                assertFalse(triggers.bus().isRegistered("sky:biome_change"), "as_biomes absent -> no biome channel");
                verify(commands, never()).attachPlayer(anyString(), any());

                // QuestAddonSupport safe no-ops when services are absent
                var player = mock(Player.class);
                assertFalse(QuestAddonSupport.openChallenges(hostPlugin, player, "as_advancements"));
                assertFalse(QuestAddonSupport.openQuests(hostPlugin, player));
                assertNull(QuestAddonSupport.bindPlaceholders(ctx, "as_advancements"));
                assertDoesNotThrow(() -> QuestAddonSupport.loadChallenges(ctx).close());

                addon.onReload();
                addon.onDisable();
            } finally {
                scope.close();
                TriggerService.sharedOrLocal(hostPlugin).close();
            }
        }
    }

    private static Island mockActiveIsland(UUID id, UUID owner) {
        var island = mock(Island.class);
        var identity = mock(IslandIdentity.class);
        var membership = mock(IslandMembership.class);
        when(identity.id()).thenReturn(id);
        when(identity.status()).thenReturn(IslandStatus.ACTIVE);
        when(membership.owner()).thenReturn(owner);
        when(membership.isOwner(any())).thenAnswer(inv -> owner.equals(inv.getArgument(0)));
        when(membership.isMember(any())).thenAnswer(inv -> owner.equals(inv.getArgument(0)));
        when(membership.members()).thenReturn(Set.of());
        when(island.id()).thenReturn(id);
        when(island.owner()).thenReturn(owner);
        when(island.identity()).thenReturn(identity);
        when(island.membership()).thenReturn(membership);
        return island;
    }
}
