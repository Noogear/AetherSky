package com.aether.sky.core.island;

import com.aether.extension.OperationResult;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCreateRequest;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandOperationException;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandResetRequest;
import com.aether.sky.api.island.SkyErrorCodes;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.player.CooldownService;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.player.PlayerMetaKey;
import com.aether.sky.api.player.PlayerMetaKeys;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.api.world.WorldSpec;
import com.aether.sky.core.command.CoreIslandPlayerCommands;
import com.aether.sky.core.permission.PermissionRegistryImpl;
import com.aether.sky.core.permission.PermissionTemplateServiceImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import com.aether.sky.core.sync.NoOpClusterSyncBus;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GameModePolicyIntegrationTest {

    private static final class InMemoryCooldownService implements CooldownService {
        private final Map<String, Instant> expirations = new ConcurrentHashMap<>();

        @Override
        public long remainingSeconds(UUID playerId, String key) {
            Instant exp = expirations.get(playerId + "|" + key.toLowerCase());
            if (exp == null) {
                return 0L;
            }
            long ms = Duration.between(Instant.now(), exp).toMillis();
            return ms <= 0L ? 0L : (ms + 999L) / 1000L;
        }

        @Override
        public CompletableFuture<Void> setCooldown(UUID playerId, String key, Duration duration) {
            if (duration == null || duration.isZero() || duration.isNegative()) {
                return clearCooldown(playerId, key);
            }
            expirations.put(playerId + "|" + key.toLowerCase(), Instant.now().plus(duration));
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> clearCooldown(UUID playerId, String key) {
            expirations.remove(playerId + "|" + key.toLowerCase());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> clearAll(UUID playerId) {
            String prefix = playerId + "|";
            expirations.keySet().removeIf(k -> k.startsWith(prefix));
            return CompletableFuture.completedFuture(null);
        }
    }

    private static final class ConfigurableGameMode extends GameModeAddon {
        private final int maxMembers;
        private final int maxHomes;
        private final int inviteExpireSeconds;
        private final int createCooldownSeconds;
        private final int resetCooldownSeconds;
        private final int maxResets;
        private final boolean allowBlueprintChoiceOnReset;
        private final String commandDescription;

        ConfigurableGameMode(
                int maxMembers,
                int maxHomes,
                int inviteExpireSeconds,
                int createCooldownSeconds,
                int resetCooldownSeconds,
                boolean allowBlueprintChoiceOnReset,
                String commandDescription
        ) {
            this(maxMembers, maxHomes, inviteExpireSeconds, createCooldownSeconds,
                    resetCooldownSeconds, 0, allowBlueprintChoiceOnReset, commandDescription);
        }

        ConfigurableGameMode(
                int maxMembers,
                int maxHomes,
                int inviteExpireSeconds,
                int createCooldownSeconds,
                int resetCooldownSeconds,
                int maxResets,
                boolean allowBlueprintChoiceOnReset,
                String commandDescription
        ) {
            this.maxMembers = maxMembers;
            this.maxHomes = maxHomes;
            this.inviteExpireSeconds = inviteExpireSeconds;
            this.createCooldownSeconds = createCooldownSeconds;
            this.resetCooldownSeconds = resetCooldownSeconds;
            this.maxResets = maxResets;
            this.allowBlueprintChoiceOnReset = allowBlueprintChoiceOnReset;
            this.commandDescription = commandDescription;
        }

        @Override public void onEnable(AddonContext ctx) {}
        @Override public String gameModeId() { return "classic"; }
        @Override public String commandDescription() { return commandDescription; }
        @Override public int maxMembers() { return maxMembers; }
        @Override public int maxHomes() { return maxHomes; }
        @Override public int inviteExpireSeconds() { return inviteExpireSeconds; }
        @Override public int createCooldownSeconds() { return createCooldownSeconds; }
        @Override public int resetCooldownSeconds() { return resetCooldownSeconds; }
        @Override public int maxResets() { return maxResets; }
        @Override public boolean allowBlueprintChoiceOnReset() { return allowBlueprintChoiceOnReset; }
        @Override public boolean supportsBlueprints() { return false; }
        @Override public WorldSpec primaryWorldSpec() {
            return new WorldSpec("skyblock_world", World.Environment.NORMAL, true, 0L, "plains");
        }
        @Override public int spacingChunks() { return 32; }
        @Override public int defaultSizeChunks() { return 8; }
        @Override public int maxSizeChunks() { return 24; }
        @Override public int defaultIslandY() { return 100; }
    }

    private static AetherExecutors directExecutors() {
        Executor direct = Runnable::run;
        return new AetherExecutors() {
            @Override public Executor io() { return direct; }
            @Override public Executor compute() { return direct; }
        };
    }

    private static IslandCoreState createState(GameModeAddon gm, CooldownService cooldowns) {
        PermissionRegistryImpl reg = new PermissionRegistryImpl();
        SpatialIslandIndex spatial = new SpatialIslandIndex();
        HikariStorageEngine storage = mock(HikariStorageEngine.class);
        when(storage.saveIslandWorldState(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.deleteIslandCompletely(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.insertIsland(any(), anyLong(), anyBoolean(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandStatus(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateIslandIdentityMeta(any(), any(), any(), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.updateHomes(any(), anyMap())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.upsertMember(any(), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(storage.clearCoops(any())).thenReturn(CompletableFuture.completedFuture(null));

        PermissionTemplateServiceImpl templates = mock(PermissionTemplateServiceImpl.class);
        when(templates.findTemplate(anyString(), any())).thenReturn(Optional.empty());

        WorldEditEngine engine = mock(WorldEditEngine.class);
        when(engine.clearRegion(any(), anyInt(), anyInt(), anyInt(), anyInt(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        Plugin plugin = mock(Plugin.class);
        IslandCoreState state = new IslandCoreState(
                plugin, directExecutors(), new AetherScheduler(plugin),
                spatial, storage, reg, templates, () -> engine, id -> gm,
                new NoOpClusterSyncBus("test"), 2, null, null, null);
        state.setCooldownService(cooldowns);
        return state;
    }

    @Test
    void enforcesMaxMembersAndInviteExpireSeconds() {
        ConfigurableGameMode gm = new ConfigurableGameMode(2, 5, 15, 0, 0, true, "Custom Skyblock");
        IslandCoreState state = createState(gm, CooldownService.NOOP);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);
        IslandMembershipServiceImpl membership = new IslandMembershipServiceImpl(state);
        IslandInviteServiceImpl invites = new IslandInviteServiceImpl(state, membership);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        UUID owner = UUID.randomUUID();
        UUID friend1 = UUID.randomUUID();
        UUID friend2 = UUID.randomUUID();
        UUID friend3 = UUID.randomUUID();

        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getOnlinePlayers()).thenReturn(List.of());

            Island island = lifecycle.createIsland(IslandCreateRequest.of(owner, gm)).join().value();
            assertNotNull(island);

            // Default TTL inherits gm.inviteExpireSeconds() == 15s when null is passed
            OperationResult<IslandInvite> inv1 = invites.sendInvite(island, owner, friend1, null);
            assertTrue(inv1.success());
            long ttlSec = Duration.between(inv1.value().createdAt(), inv1.value().expiresAt()).getSeconds();
            assertEquals(15L, ttlSec, "Invite TTL should inherit GameModeAddon.inviteExpireSeconds()");

            // Concurrent invite before friend1 accepts
            OperationResult<IslandInvite> inv2 = invites.sendInvite(island, owner, friend2, null);
            assertTrue(inv2.success());

            // friend1 accepts -> team size is now 2 (owner + friend1) == maxMembers(2)
            assertTrue(invites.acceptInvite(friend1).join().success());

            // friend2 trying to accept concurrent invite is rejected with TEAM_FULL
            OperationResult<Island> acceptOverCap = invites.acceptInvite(friend2).join();
            assertTrue(acceptOverCap.isFailure());
            assertEquals(SkyErrorCodes.TEAM_FULL, acceptOverCap.errorCode());
            assertEquals("2", acceptOverCap.paramString("max"));

            // Sending new invite to friend3 is also rejected with TEAM_FULL
            OperationResult<IslandInvite> inv3 = invites.sendInvite(island, owner, friend3, null);
            assertTrue(inv3.isFailure());
            assertEquals(SkyErrorCodes.TEAM_FULL, inv3.errorCode());
            assertEquals("2", inv3.paramString("max"));
        }
    }

    @Test
    void enforcesMaxHomesWhileAllowingUpdatesVisitAndAdminBypass() {
        ConfigurableGameMode gm = new ConfigurableGameMode(8, 2, 60, 0, 0, true, "Custom Skyblock");
        IslandCoreState state = createState(gm, CooldownService.NOOP);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        UUID owner = UUID.randomUUID();
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getOnlinePlayers()).thenReturn(List.of());

            Island island = lifecycle.createIsland(IslandCreateRequest.of(owner, gm)).join().value();
            assertNotNull(island);

            // default counts as 1 -> adding "farm" reaches maxHomes(2)
            geometry.setHome(island, "farm", IslandPoint.of("skyblock_world", 1, 100, 1), owner, false).join();

            // Updating existing "farm" is still allowed
            geometry.setHome(island, "farm", IslandPoint.of("skyblock_world", 2, 100, 2), owner, false).join();

            // Setting "visit" does not consume a home slot and is allowed
            geometry.setHome(island, "visit", IslandPoint.of("skyblock_world", 3, 100, 3), owner, false).join();

            // Adding a 3rd regular home ("shop") exceeds maxHomes(2)
            CompletionException ex = assertThrows(CompletionException.class, () ->
                    geometry.setHome(island, "shop", IslandPoint.of("skyblock_world", 4, 100, 4), owner, false).join());
            assertInstanceOf(IslandOperationException.class, ex.getCause());
            IslandOperationException opEx = (IslandOperationException) ex.getCause();
            assertEquals(SkyErrorCodes.MAX_HOMES_REACHED, opEx.result().errorCode());
            assertEquals("2", opEx.result().paramString("max"));

            // Admin bypass ignores maxHomes
            geometry.setHome(island, "shop", IslandPoint.of("skyblock_world", 4, 100, 4), owner, true).join();
            assertTrue(island.geometry().home("shop").isPresent());
        }
    }

    @Test
    void enforcesCreateResetCooldownsAndResetBlueprintChoicePolicy() {
        ConfigurableGameMode gm = new ConfigurableGameMode(8, 5, 60, 120, 90, false, "Custom Skyblock");
        InMemoryCooldownService cooldowns = new InMemoryCooldownService();
        IslandCoreState state = createState(gm, cooldowns);
        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        UUID owner = UUID.randomUUID();
        Player actor = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(owner);
        when(actor.getScheduler()).thenReturn(mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));

        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getOnlinePlayers()).thenReturn(List.of());

            // Create succeeds and records create cooldown
            Island island = lifecycle.createIsland(IslandCreateRequest.of(owner, gm)).join().value();
            assertNotNull(island);
            assertTrue(cooldowns.remainingSeconds(owner, "classic:create") > 0L);

            // Reset with explicit blueprint is rejected when allowBlueprintChoiceOnReset == false
            OperationResult<Void> bpDenied = lifecycle.resetIsland(
                    IslandResetRequest.of(island, actor, "desert")).join();
            assertTrue(bpDenied.isFailure());
            assertEquals(SkyErrorCodes.RESET_BLUEPRINT_CHOICE_DISABLED, bpDenied.errorCode());
            assertEquals(0L, cooldowns.remainingSeconds(owner, "classic:reset"),
                    "Failed reset must not trigger reset cooldown");

            // Reset without blueprint choice succeeds and starts reset cooldown
            OperationResult<Void> resetOk = lifecycle.resetIsland(
                    IslandResetRequest.of(island, actor, null)).join();
            assertTrue(resetOk.success());
            assertTrue(cooldowns.remainingSeconds(owner, "classic:reset") > 0L);

            // Second immediate reset fails with COOLDOWN_ACTIVE
            OperationResult<Void> resetCd = lifecycle.resetIsland(
                    IslandResetRequest.of(island, actor, null)).join();
            assertTrue(resetCd.isFailure());
            assertEquals(SkyErrorCodes.COOLDOWN_ACTIVE, resetCd.errorCode());
            assertNotNull(resetCd.paramString("seconds"));

            // Admin bypass bypasses BOTH blueprint choice restriction and reset cooldown
            OperationResult<Void> adminReset = lifecycle.resetIsland(
                    IslandResetRequest.admin(island, actor, "desert")).join();
            assertTrue(adminReset.success());

            // Delete island, then re-create is blocked by create cooldown
            assertTrue(lifecycle.deleteIsland(island).join().success());
            OperationResult<Island> recreateCd = lifecycle.createIsland(IslandCreateRequest.of(owner, gm)).join();
            assertTrue(recreateCd.isFailure());
            assertEquals(SkyErrorCodes.COOLDOWN_ACTIVE, recreateCd.errorCode());

            // Admin create bypasses create cooldown
            OperationResult<Island> adminCreate = lifecycle.createIsland(IslandCreateRequest.admin(owner, gm, null)).join();
            assertTrue(adminCreate.success());
        }
    }

    @Test
    void registerGameModeRootUsesConfiguredCommandDescription() {
        ConfigurableGameMode gm = new ConfigurableGameMode(8, 5, 60, 0, 0, true, "My Custom Skyblock Command");
        AetherSkyProvider api = mock(AetherSkyProvider.class);
        IslandCommandRegistry registry = mock(IslandCommandRegistry.class);
        when(registry.definePlayerRoot(eq(gm), any(), eq("My Custom Skyblock Command"), anyCollection()))
                .thenReturn(() -> {});

        AutoCloseable handle = CoreIslandPlayerCommands.registerGameModeRoot(registry, api, gm);
        assertNotNull(handle);
        verify(registry).definePlayerRoot(eq(gm), any(), eq("My Custom Skyblock Command"), anyCollection());
    }

    @Test
    void enforcesMaxResetsQuotaBypassAndAdminBypass() {
        ConfigurableGameMode gm = new ConfigurableGameMode(8, 5, 60, 0, 0, 1, true, "Custom Skyblock");
        IslandCoreState state = createState(gm, CooldownService.NOOP);

        Map<NamespacedKey, Object> metaStore = new ConcurrentHashMap<>();
        PlayerMetaContainer meta = new PlayerMetaContainer() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> Optional<T> get(PlayerMetaKey<T> key) {
                return Optional.ofNullable((T) metaStore.get(key.key()));
            }

            @Override
            public <T> void set(PlayerMetaKey<T> key, T value) {
                if (value == null) metaStore.remove(key.key());
                else metaStore.put(key.key(), value);
            }

            @Override
            public void remove(PlayerMetaKey<?> key) {
                metaStore.remove(key.key());
            }

            @Override
            public Set<NamespacedKey> keys() {
                return metaStore.keySet();
            }
        };
        PlayerDataService playerData = mock(PlayerDataService.class);
        when(playerData.meta(any())).thenReturn(meta);
        state.setPlayerDataService(playerData);

        AtomicInteger quotaCap = new AtomicInteger(1);
        QuotaResolver quotas = (player, island, addon, key, def) ->
                "classic".equals(addon) && "resets".equals(key) ? quotaCap.get() : def;
        state.setQuotaResolver(quotas);

        IslandGeometryServiceImpl geometry = new IslandGeometryServiceImpl(state);
        IslandLifecycleServiceImpl lifecycle = new IslandLifecycleServiceImpl(state, geometry);

        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock_world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);

        UUID owner = UUID.randomUUID();
        Player actor = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(owner);
        when(actor.hasPermission(SkyPermissions.BYPASS_LIMITS)).thenReturn(false);
        when(actor.getScheduler()).thenReturn(mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));

        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        PlayerMetaKey<Integer> resetKey = PlayerMetaKeys.resetCount("classic");
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            bukkit.when(() -> Bukkit.getWorld("skyblock_world")).thenReturn(world);
            bukkit.when(() -> Bukkit.getOnlinePlayers()).thenReturn(List.of());

            Island island = lifecycle.createIsland(IslandCreateRequest.of(owner, gm)).join().value();
            assertNotNull(island);

            // First reset succeeds and increments classic reset count to 1
            OperationResult<Void> first = lifecycle.resetIsland(IslandResetRequest.of(island, actor, null)).join();
            assertTrue(first.success());
            assertEquals(1, meta.getOrDefault(resetKey, 0));

            // Second reset hits maxResets(1) -> MAX_RESETS_EXCEEDED without incrementing count
            OperationResult<Void> blocked = lifecycle.resetIsland(IslandResetRequest.of(island, actor, null)).join();
            assertTrue(blocked.isFailure());
            assertEquals(SkyErrorCodes.MAX_RESETS_EXCEEDED, blocked.errorCode());
            assertEquals("1", blocked.paramString("used"));
            assertEquals("1", blocked.paramString("max"));
            assertEquals(1, meta.getOrDefault(resetKey, 0));

            // Quota override raising limit to 2 allows one more reset
            quotaCap.set(2);
            OperationResult<Void> second = lifecycle.resetIsland(IslandResetRequest.of(island, actor, null)).join();
            assertTrue(second.success());
            assertEquals(2, meta.getOrDefault(resetKey, 0));

            // Third reset hits raised cap of 2
            OperationResult<Void> blockedAgain = lifecycle.resetIsland(IslandResetRequest.of(island, actor, null)).join();
            assertTrue(blockedAgain.isFailure());
            assertEquals(SkyErrorCodes.MAX_RESETS_EXCEEDED, blockedAgain.errorCode());
            assertEquals("2", blockedAgain.paramString("max"));

            // Admin bypass succeeds without consuming player reset quota
            OperationResult<Void> adminReset = lifecycle.resetIsland(IslandResetRequest.admin(island, actor, null)).join();
            assertTrue(adminReset.success());
            assertEquals(2, meta.getOrDefault(resetKey, 0));

            // BYPASS_LIMITS permission allows resetting past cap
            when(actor.hasPermission(SkyPermissions.BYPASS_LIMITS)).thenReturn(true);
            OperationResult<Void> bypassReset = lifecycle.resetIsland(IslandResetRequest.of(island, actor, null)).join();
            assertTrue(bypassReset.success());
            assertEquals(3, meta.getOrDefault(resetKey, 0));
        }
    }
}
