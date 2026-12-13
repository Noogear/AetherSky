package com.aether.sky.addon.advancements;

import com.aether.action.Action;
import com.aether.action.ActionResult;
import com.aether.action.EvalContext;
import com.aether.runtime.TypedKey;
import com.aether.advancement.delivery.PreparedReward;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.CurrencyId;
import com.aether.economy.ledger.CurrencyRegistry;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.TransferReceipt;
import com.aether.extension.ResourceScope;
import com.aether.sky.addon.biomes.BiomeBounds;
import com.aether.sky.addon.biomes.BiomeChangeCause;
import com.aether.sky.addon.biomes.BiomePostChangeEvent;
import com.aether.sky.addon.biomes.BiomeScope;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.event.IslandCoopChangeEvent;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandExpelEvent;
import com.aether.sky.api.event.IslandInviteEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandLevelChangeEvent;
import com.aether.sky.api.event.IslandMemberJoinEvent;
import com.aether.sky.api.event.IslandMemberLeaveEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.event.IslandSizeChangeEvent;
import com.aether.sky.api.event.IslandTransferOwnerEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandGeometry;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandInvite;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.IslandMetaContainer;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandStatus;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandScannerService;
import com.aether.trigger.TriggerService;
import com.aether.trigger.action.TriggerActionLibrary;
import com.aether.trigger.bus.TriggerSignal;
import com.aether.trigger.scope.ScopeRegistry;
import com.aether.trigger.scope.ScopeType;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class IslandAdvancementBridgeTest {

    @Test
    void emitsRawUuidScopeEventsIgnoresCoopAndRespectsDemandGating() throws Exception {
        try (var harness = new Harness()) {
            var scopeEvents = new ArrayList<ScopeRegistry.ScopeEvent>();
            harness.triggers.scopes().listen(null, scopeEvents::add);

            // Verify IslandCoopChangeEvent has NO EventHandler on IslandAdvancementBridge
            for (Method method : IslandAdvancementBridge.class.getMethods()) {
                if (method.isAnnotationPresent(EventHandler.class)) {
                    for (Class<?> param : method.getParameterTypes()) {
                        assertNotEquals(IslandCoopChangeEvent.class, param,
                                "IslandAdvancementBridge must ignore IslandCoopChangeEvent");
                    }
                }
            }

            // Lifecycle events emit raw UUID scopeKey (not String)
            harness.bridge.onCreate(new IslandPostCreateEvent(harness.islandA, false));
            harness.bridge.onJoin(new IslandMemberJoinEvent(harness.islandA, harness.memberId, false));
            harness.bridge.onLeave(new IslandMemberLeaveEvent(harness.islandA, harness.memberId, false, false));
            harness.bridge.onExpel(new IslandExpelEvent(harness.islandA, harness.memberId, false));
            harness.bridge.onReset(new IslandPostResetEvent(harness.islandA, false));
            harness.bridge.onDelete(new IslandPostDeleteEvent(harness.islandA, false));

            assertFalse(scopeEvents.isEmpty());
            for (var event : scopeEvents) {
                assertEquals(ScopeType.ISLAND, event.scope());
                assertInstanceOf(UUID.class, event.scopeKey(), "scopeKey must be raw UUID, not String");
                assertEquals(harness.islandAId, event.scopeKey());
            }
            assertEquals(ScopeRegistry.Change.JOINED, scopeEvents.get(0).change());
            assertEquals(harness.ownerId, scopeEvents.get(0).playerId());
            assertEquals(ScopeRegistry.Change.JOINED, scopeEvents.get(1).change());
            assertEquals(harness.memberId, scopeEvents.get(1).playerId());
            assertEquals(ScopeRegistry.Change.LEFT, scopeEvents.get(2).change());
            assertEquals(ScopeRegistry.Change.LEFT, scopeEvents.get(3).change());
            assertEquals(ScopeRegistry.Change.RESET, scopeEvents.get(4).change());
            assertNull(scopeEvents.get(4).playerId());
            assertEquals(ScopeRegistry.Change.DELETED, scopeEvents.get(5).change());
            assertEquals(ScopeRegistry.Change.LEFT, scopeEvents.get(6).change());
            assertEquals(harness.ownerId, scopeEvents.get(6).playerId());

            // Demand gating: zero subscribers -> BiomeSignalBridge & core events do not invoke extra work or deliver
            var biomeBridge = new BiomeSignalBridge(harness.bridge);
            harness.scope.track(harness.bridge.declareChannel(harness.plugin, IslandAdvancementBridge.BIOME_CHANGE));

            var received = new ArrayList<TriggerSignal>();
            var biomeEvent = new BiomePostChangeEvent(
                    harness.islandA, World.Environment.NORMAL, BiomeScope.ISLAND,
                    new BiomeBounds(0, 15, 0, 255, 0, 15), BiomeChangeCause.PLAYER,
                    harness.ownerId, NamespacedKey.minecraft("cherry_grove"), "world", 4, 12L, true
            );
            assertEquals(0, harness.triggers.bus().demand(IslandAdvancementBridge.BIOME_CHANGE));
            biomeBridge.onBiomeChange(biomeEvent);
            assertTrue(received.isEmpty());

            // Subscribe and verify sky:biome_change + sky:enter_island + sky:island_level + sky:size_change + sky:transfer_owner + sky:island_invite
            java.util.function.Consumer<TriggerSignal> capture = sig -> received.add(sig.snapshot());
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.BIOME_CHANGE, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.ENTER, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.LEAVE, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.LEVEL, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.SIZE, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.TRANSFER, capture));
            harness.scope.track(harness.triggers.bus().subscribe(harness.plugin, IslandAdvancementBridge.INVITE, capture));

            biomeBridge.onBiomeChange(biomeEvent);
            assertEquals(1, received.size());
            assertEquals("sky:biome_change", received.getLast().triggerId());
            assertEquals("minecraft:cherry_grove", received.getLast().variable("biome"));
            assertEquals("island", received.getLast().variable("scope"));
            assertEquals("normal", received.getLast().variable("environment"));
            assertEquals("4", received.getLast().variable("chunks"));
            assertEquals(harness.islandAId.toString(), received.getLast().variable("island"));

            harness.bridge.onEnter(new IslandEnterEvent(harness.islandA, harness.owner));
            assertEquals("true", received.getLast().variable("own"));

            harness.bridge.onEnter(new IslandEnterEvent(harness.islandA, harness.visitor));
            assertEquals("false", received.getLast().variable("own"));

            harness.bridge.onLeaveRegion(new IslandLeaveEvent(harness.islandA, harness.visitor));
            assertEquals(IslandAdvancementBridge.LEAVE, received.getLast().triggerId());

            harness.bridge.onLevelChange(new IslandLevelChangeEvent(harness.islandA, 1, 25, false));
            assertEquals("25", received.getLast().variable("level"));

            harness.bridge.onSize(new IslandSizeChangeEvent(harness.islandA, 4, 8, false));
            assertEquals("4", received.getLast().variable("old_size"));
            assertEquals("8", received.getLast().variable("size"));

            harness.bridge.onTransfer(new IslandTransferOwnerEvent(harness.islandA, harness.ownerId, harness.memberId, false));
            assertEquals(harness.memberId.toString(), received.getLast().variable("new_owner"));

            var invite = new IslandInvite(harness.islandAId, "classic", harness.ownerId, harness.visitorId,
                    Instant.now(), Instant.now().plusSeconds(60));
            harness.bridge.onInvite(new IslandInviteEvent(harness.islandA, IslandInviteEvent.Action.SEND, invite, false));
            assertEquals(harness.visitorId.toString(), received.getLast().variable("invited"));
        }
    }

    @Test
    void resolvesAllTwelveSkyVariablesIncludingIslandlessVisitors() throws Exception {
        try (var harness = new Harness()) {
            var vars = harness.triggers.variables();

            var ownerCtx = EvalContext.of(harness.plugin, harness.owner);
            var memberCtx = EvalContext.of(harness.plugin, harness.member);
            var visitorCtx = EvalContext.of(harness.plugin, harness.visitor);

            // Owner standing on own island A
            assertEquals("true", vars.resolve(ownerCtx, "sky:has_island"));
            assertEquals(Boolean.TRUE, vars.resolveRaw(ownerCtx, "sky:has_island"));
            assertEquals(harness.islandAId.toString(), vars.resolve(ownerCtx, "sky:island_id"));
            assertEquals("Emerald Isle", vars.resolve(ownerCtx, "sky:island_name"));
            assertEquals("42", vars.resolve(ownerCtx, "sky:island_level"));
            assertEquals(42L, vars.resolveRaw(ownerCtx, "sky:island_level"));
            assertEquals("owner", vars.resolve(ownerCtx, "sky:island_role"));
            assertEquals("3", vars.resolve(ownerCtx, "sky:member_count"));
            assertEquals(3, vars.resolveRaw(ownerCtx, "sky:member_count"));
            assertEquals("2", vars.resolve(ownerCtx, "sky:online_members"));
            assertEquals("16", vars.resolve(ownerCtx, "sky:island_size"));
            assertEquals("true", vars.resolve(ownerCtx, "sky:on_own_island"));
            assertEquals("OwnerNick", vars.resolve(ownerCtx, "sky:current_island_owner"));
            assertEquals("minecraft:plains", vars.resolve(ownerCtx, "sky:current_island_biome"));
            assertEquals("125.5", vars.resolve(ownerCtx, "sky:bank_balance"));

            // Member with custom role "Co-Owner" -> lowercase "co-owner"
            assertEquals("co-owner", vars.resolve(memberCtx, "sky:island_role"));

            // Island-less visitor standing on island A MUST still resolve current_island_owner and current_island_biome!
            assertEquals("false", vars.resolve(visitorCtx, "sky:has_island"));
            assertNull(vars.resolve(visitorCtx, "sky:island_id"));
            assertEquals("OwnerNick", vars.resolve(visitorCtx, "sky:current_island_owner"));
            assertEquals("minecraft:plains", vars.resolve(visitorCtx, "sky:current_island_biome"));

            // When not owned by current region, current_island_biome returns null (Folia thread guard)
            harness.regionOwned.set(false);
            assertNull(vars.resolve(visitorCtx, "sky:current_island_biome"));
            assertNull(vars.resolve(ownerCtx, "sky:on_own_island"));
            harness.regionOwned.set(true);

            // When ledger & bank are unavailable, bank_balance safely returns "0"
            harness.ledgerRef.set(null);
            when(harness.bank.isAvailable()).thenReturn(false);
            assertEquals("0", vars.resolve(ownerCtx, "sky:bank_balance"));
        }
    }

    @Test
    void evaluatesAllFourSkyConditionsIncludingBareConditionsAndPrimitiveCoords() throws Exception {
        try (var harness = new Harness()) {
            var actions = harness.triggers.actions().registry();

            // 1. sky_own_island: bare & parameterized, primitive rawVariable("world") + numericVariable("x"/"z")
            var bareOwn = actions.compileCondition("sky_own_island");
            var blockOwn = actions.compileCondition("sky_own_island:block");

            EvalContext primitiveOwnCtx = new EvalContext() {
                @Override public Player player() { return harness.owner; }
                @Override public Object rawVariable(String key) {
                    return "world".equals(key) ? harness.world : null;
                }
                @Override public double numericVariable(String key) {
                    return switch (key) {
                        case "x" -> 10.0;
                        case "z" -> 20.0;
                        default -> Double.NaN;
                    };
                }
                @Override public @Nullable String variable(String key) {
                    if ("x".equals(key) || "z".equals(key)) {
                        throw new AssertionError("sky_own_island must use primitive numericVariable, not string parsing");
                    }
                    return null;
                }
            };
            assertTrue(bareOwn.test(primitiveOwnCtx));
            assertTrue(blockOwn.test(primitiveOwnCtx));

            // Coords outside own island
            EvalContext primitiveForeignCtx = new EvalContext() {
                @Override public Player player() { return harness.owner; }
                @Override public Object rawVariable(String key) { return "world".equals(key) ? "sky" : null; }
                @Override public double numericVariable(String key) { return "x".equals(key) || "z".equals(key) ? 999.0 : Double.NaN; }
            };
            assertFalse(bareOwn.test(primitiveForeignCtx));

            // Missing coords -> falls back to actor.getLocation() under regionOwned guard
            var actorFallbackCtx = EvalContext.of(harness.plugin, harness.owner);
            assertTrue(bareOwn.test(actorFallbackCtx));
            harness.regionOwned.set(false);
            assertFalse(bareOwn.test(actorFallbackCtx));
            harness.regionOwned.set(true);

            // 2. sky_role
            assertTrue(actions.compileCondition("sky_role:owner").test(EvalContext.of(harness.plugin, harness.owner)));
            assertFalse(actions.compileCondition("sky_role:member").test(EvalContext.of(harness.plugin, harness.owner)));
            assertTrue(actions.compileCondition("sky_role:CO-OWNER").test(EvalContext.of(harness.plugin, harness.member)));
            assertFalse(actions.compileCondition("sky_role:owner").test(EvalContext.of(harness.plugin, harness.visitor)));

            // 3. sky_member_count (island A has 3 formal members: owner + member + member2)
            var ownerCtx = EvalContext.of(harness.plugin, harness.owner);
            assertTrue(actions.compileCondition("sky_member_count: 3").test(ownerCtx));
            assertFalse(actions.compileCondition("sky_member_count: 4").test(ownerCtx));
            assertTrue(actions.compileCondition("sky_member_count: >=3").test(ownerCtx));
            assertTrue(actions.compileCondition("sky_member_count: >1").test(ownerCtx));
            assertTrue(actions.compileCondition("sky_member_count: ==3").test(ownerCtx));
            assertFalse(actions.compileCondition("sky_member_count: !=3").test(ownerCtx));
            assertTrue(actions.compileCondition("sky_member_count: <=4").test(ownerCtx));
            assertFalse(actions.compileCondition("sky_member_count: <3").test(ownerCtx));
            assertFalse(actions.compileCondition("sky_member_count: invalid").test(ownerCtx));
            assertFalse(actions.compileCondition("sky_member_count: >=1").test(EvalContext.of(harness.plugin, harness.visitor)));

            // 4. sky_is_visitor (bare condition!)
            var isVisitor = actions.compileCondition("sky_is_visitor");
            assertFalse(isVisitor.test(EvalContext.of(harness.plugin, harness.owner))); // standing on own island
            assertTrue(isVisitor.test(EvalContext.of(harness.plugin, harness.visitor))); // island-less visitor on island A
            harness.regionOwned.set(false);
            assertFalse(isVisitor.test(EvalContext.of(harness.plugin, harness.visitor)));
            harness.regionOwned.set(true);
            when(harness.visitor.getLocation()).thenReturn(new Location(harness.world, 999, 64, 999));
            assertFalse(isVisitor.test(EvalContext.of(harness.plugin, harness.visitor))); // wilderness
        }
    }

    @Test
    void skyBankSupportsMultiCurrencyScopeResolutionCapacityAndIdempotency() throws Exception {
        try (var harness = new Harness()) {
            var actions = harness.triggers.actions().registry();

            // Non-positive or malformed payload rejected at compile time
            assertThrows(IllegalArgumentException.class, () -> actions.compile("sky_bank: -10"));
            assertThrows(IllegalArgumentException.class, () -> actions.compile("sky_bank: a b c"));

            // 1. Primary currency default ("500") inside ISLAND scope (raw UUID scope_key) with TRANSACTION idempotency
            Action primaryAction = actions.compile("sky_bank: 500");
            assertInstanceOf(PreparedReward.class, primaryAction);
            UUID txId = UUID.randomUUID();
            EvalContext islandScopeCtx = scopedContext(harness.plugin, harness.owner, harness.islandAId, "ISLAND", txId);
            Action prepared = ((PreparedReward) primaryAction).prepare(islandScopeCtx);
            assertNotNull(prepared);
            assertEquals(ActionResult.CONTINUE, prepared.execute(islandScopeCtx));

            var transferCaptor = ArgumentCaptor.forClass(MultiLegTransfer.class);
            verify(harness.ledger).executeAtomic(transferCaptor.capture());
            MultiLegTransfer tx = transferCaptor.getValue();
            assertEquals(txId, tx.txId());
            assertEquals(harness.coins.id(), tx.legs().get(1).currency());
            assertEquals(50_000L, tx.legs().get(1).deltaMinor()); // 500.00 at scale 2
            assertEquals(AccountId.island(harness.islandAId), tx.legs().get(1).account());

            // 2. Multi-currency ("gems 50") inside PLAYER quest/challenge scope (scope_key == playerUuid -> fallback to memberIsland!)
            reset(harness.ledger);
            when(harness.ledger.currencies()).thenReturn(harness.currencies);
            when(harness.ledger.balanceMinor(AccountId.island(harness.islandAId), harness.gems.id())).thenReturn(0L);
            when(harness.ledger.executeAtomic(any())).thenAnswer(inv -> TransferReceipt.ok(((MultiLegTransfer) inv.getArgument(0)).txId(), new long[]{50L}));

            Action gemsAction = actions.compile("sky_bank: gems 50");
            EvalContext playerQuestCtx = scopedContext(harness.plugin, harness.member, harness.memberId, "PLAYER", UUID.randomUUID());
            Action gemsPrepared = ((PreparedReward) gemsAction).prepare(playerQuestCtx);
            assertNotNull(gemsPrepared);
            assertEquals(ActionResult.CONTINUE, gemsPrepared.execute(playerQuestCtx));
            verify(harness.ledger).executeAtomic(transferCaptor.capture());
            assertEquals(harness.gems.id(), transferCaptor.getValue().legs().get(1).currency());
            assertEquals(50L, transferCaptor.getValue().legs().get(1).deltaMinor()); // scale 0

            // 3. String scope_id fallback (e.g. EvalContext.Simple)
            EvalContext stringScopeCtx = EvalContext.of(harness.plugin, harness.owner,
                    Map.of("scope_id", harness.islandAId.toString(), "node", "tab:island_journey"));
            assertNotNull(((PreparedReward) gemsAction).prepare(stringScopeCtx));

            // 4. Rejects non-member / visitor & unknown/deleted island
            assertNull(((PreparedReward) gemsAction).prepare(
                    scopedContext(harness.plugin, harness.visitor, harness.islandAId, "ISLAND", txId)));
            assertNull(((PreparedReward) gemsAction).prepare(
                    scopedContext(harness.plugin, harness.owner, UUID.randomUUID(), "ISLAND", txId)));

            // 5. Rejects disallowed currency and unknown currency
            assertNull(((PreparedReward) actions.compile("sky_bank: tokens 10")).prepare(islandScopeCtx));
            assertNull(((PreparedReward) actions.compile("sky_bank: missing 10")).prepare(islandScopeCtx));

            // 6. Capacity check rejects overflow (cap = 1000.00 -> 100_000 minor, current balance = 12_550 minor)
            when(harness.ledger.balanceMinor(AccountId.island(harness.islandAId), harness.coins.id())).thenReturn(95_000L);
            assertNull(((PreparedReward) actions.compile("sky_bank: coins 100")).prepare(islandScopeCtx));
            assertNotNull(((PreparedReward) actions.compile("sky_bank: coins 50")).prepare(islandScopeCtx));
        }
    }

    private static EvalContext scopedContext(Plugin plugin, Player player, Object scopeKey, String scopeType, UUID txId) {
        return new EvalContext() {
            @Override public Player player() { return player; }
            @Override public Plugin plugin() { return plugin; }
            @Override public @Nullable Object rawVariable(String key) {
                return switch (key) {
                    case "scope_key" -> scopeKey;
                    case "scope_type" -> scopeType;
                    case "scope_id" -> scopeKey.toString();
                    case "node" -> "as_advancements:test_node";
                    default -> null;
                };
            }
            @Override public @Nullable String variable(String key) {
                Object raw = rawVariable(key);
                return raw == null ? null : raw.toString();
            }
            @Override public <T> @Nullable T attachment(TypedKey<T> key) {
                return key == TriggerActionLibrary.TRANSACTION ? key.type().cast(txId) : null;
            }
        };
    }

    private static final class Harness implements AutoCloseable {
        final MockedStatic<Bukkit> bukkit;
        final Plugin plugin;
        final ResourceScope scope = new ResourceScope();
        final TriggerService triggers;
        final AetherSkyProvider api;
        final SpatialIndex spatial;
        final IslandBankService bank;
        final IslandScannerService scanner;
        final EconomyLedgerService ledger;
        final CurrencySpec coins;
        final CurrencySpec gems;
        final CurrencySpec tokens;
        final CurrencyRegistry currencies;
        final AtomicReference<EconomyLedgerService> ledgerRef;
        final AtomicBoolean regionOwned = new AtomicBoolean(true);

        final UUID islandAId = UUID.randomUUID();
        final UUID ownerId = UUID.randomUUID();
        final UUID memberId = UUID.randomUUID();
        final UUID member2Id = UUID.randomUUID();
        final UUID visitorId = UUID.randomUUID();

        final World world;
        final Player owner;
        final Player member;
        final Player visitor;
        final Island islandA;
        final SkyIslandScopeProvider scopes;
        final SkyTeamAdvancementPolicy teamPolicy;
        final IslandAdvancementBridge bridge;

        Harness() {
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
            this.bukkit = mockStatic(Bukkit.class);
            try {
                this.bukkit.when(Bukkit::getServer).thenReturn(server);
                this.bukkit.when(Bukkit::getServicesManager).thenReturn(sm);
                this.bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
                this.bukkit.when(Bukkit::getGlobalRegionScheduler).thenReturn(globalScheduler);
                this.bukkit.when(Bukkit::getAsyncScheduler).thenReturn(asyncScheduler);
                this.bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Entity.class))).thenAnswer(_ -> regionOwned.get());

                this.plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
                when(plugin.getServer()).thenReturn(server);
                when(plugin.getName()).thenReturn("AetherSkyTest");

                this.triggers = TriggerService.sharedOrLocal(plugin);
                var plainsBiome = initPlainsBiome();
                this.world = mock(World.class);
                when(world.getName()).thenReturn("sky");
                when(world.getBiome(anyInt(), anyInt(), anyInt())).thenReturn(plainsBiome);

                this.owner = mockPlayer(ownerId, "OwnerNick", new Location(world, 10, 64, 20));
                this.member = mockPlayer(memberId, "MemberNick", new Location(world, 12, 64, 22));
                this.visitor = mockPlayer(visitorId, "VisitorNick", new Location(world, 15, 64, 25));

                var coOwnerRoleId = UUID.randomUUID();
                var coOwnerRole = new IslandRole(coOwnerRoleId, "Co-Owner", 10, null);
                this.islandA = mockIsland(islandAId, ownerId, "Emerald Isle", 16,
                        Map.of(memberId, new IslandMember(memberId, coOwnerRoleId, Instant.ofEpochMilli(1_100L)),
                                member2Id, new IslandMember(member2Id, null, Instant.ofEpochMilli(1_200L))),
                        Map.of(coOwnerRoleId, coOwnerRole));

                this.spatial = mock(SpatialIndex.class);
                when(spatial.getIslandById(islandAId)).thenReturn(Optional.of(islandA));
                when(spatial.getIslandByMember(ownerId)).thenReturn(Optional.of(islandA));
                when(spatial.getIslandByMember(memberId)).thenReturn(Optional.of(islandA));
                when(spatial.getIslandByMember(member2Id)).thenReturn(Optional.of(islandA));
                when(spatial.getIslandByMember(visitorId)).thenReturn(Optional.empty());
                when(spatial.getIslandAt(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
                    String w = inv.getArgument(0);
                    int x = inv.getArgument(1);
                    int z = inv.getArgument(2);
                    if ("sky".equals(w) && x >= 0 && x <= 100 && z >= 0 && z <= 100) {
                        return Optional.of(islandA);
                    }
                    return Optional.empty();
                });

                var players = mock(PlayerDataService.class);
                when(players.resolveName(ownerId)).thenReturn("OwnerNick");

                this.scanner = mock(IslandScannerService.class);
                when(scanner.isAvailable()).thenReturn(true);
                when(scanner.cachedLevel(islandAId)).thenReturn(OptionalLong.of(42L));

                this.bank = mock(IslandBankService.class);
                when(bank.isAvailable()).thenReturn(true);
                when(bank.capacityScaled(islandA)).thenReturn(100_000L); // 1000.00
                when(bank.cachedBalanceScaled(islandAId)).thenReturn(12_550L);

                this.coins = new CurrencySpec(new CurrencyId(0, "coins"), "Coins", "$", 2, 0L, 1_000_000_00L, true, true, 0, true, "");
                this.gems = new CurrencySpec(new CurrencyId(1, "gems"), "Gems", "G", 0, 0L, 1_000_000L, false, true, 0, true, "");
                this.tokens = new CurrencySpec(new CurrencyId(2, "tokens"), "Tokens", "T", 0, 0L, 1_000_000L, false, true, 0, false, "");
                this.currencies = new CurrencyRegistry(List.of(coins, gems, tokens));

                this.ledger = mock(EconomyLedgerService.class);
                when(ledger.currencies()).thenReturn(currencies);
                when(ledger.balanceMinor(AccountId.island(islandAId), coins.id())).thenReturn(12_550L);
                when(ledger.executeAtomic(any())).thenAnswer(inv -> TransferReceipt.ok(((MultiLegTransfer) inv.getArgument(0)).txId(), new long[]{62_550L}));
                this.ledgerRef = new AtomicReference<>(ledger);

                var perms = mock(PermissionRegistry.class);
                when(perms.getPermission(any(NamespacedKey.class))).thenReturn(Optional.empty());

                this.api = mock(AetherSkyProvider.class);
                when(api.plugin()).thenReturn(plugin);
                when(api.spatial()).thenReturn(spatial);
                when(api.players()).thenReturn(players);
                when(api.scanner()).thenReturn(scanner);
                when(api.bank()).thenReturn(bank);
                when(api.permissions()).thenReturn(perms);

                var onlineMap = Map.of(ownerId, owner, memberId, member, visitorId, visitor);
                var formalOnline = Set.of(ownerId, memberId);
                this.scopes = new SkyIslandScopeProvider(spatial, formalOnline::contains, players::resolveName);
                this.teamPolicy = new SkyTeamAdvancementPolicy(scopes, perms);
                this.bridge = new IslandAdvancementBridge(
                        api, null, scopes, teamPolicy, triggers,
                        onlineMap::get,
                        () -> List.of(owner, member, visitor),
                        _ -> regionOwned.get(),
                        ledgerRef::get
                );

                var ctx = mock(AddonContext.class);
                when(ctx.scope()).thenReturn(scope);
                when(ctx.onCleanup(any())).thenAnswer(inv -> scope.track(inv.getArgument(0)));
                bridge.bind(ctx, plugin);
            } catch (Throwable error) {
                this.bukkit.close();
                throw error;
            }
        }

        private static volatile Biome cachedPlainsBiome;

        private static Biome proxyBiome(NamespacedKey key) {
            return (Biome) java.lang.reflect.Proxy.newProxyInstance(
                    Biome.class.getClassLoader(),
                    new Class<?>[]{Biome.class},
                    (bp, bm, ba) -> switch (bm.getName()) {
                        case "getKey", "key" -> key;
                        case "toString" -> key.toString();
                        case "hashCode" -> key.hashCode();
                        case "equals" -> bp == ba[0];
                        default -> null;
                    }
            );
        }

        private static Biome initPlainsBiome() {
            Biome existing = cachedPlainsBiome;
            if (existing != null) return existing;
            synchronized (Harness.class) {
                if (cachedPlainsBiome != null) return cachedPlainsBiome;
                try (var raMock = mockStatic(io.papermc.paper.registry.RegistryAccess.class);
                     var internalMock = mockStatic(io.papermc.paper.InternalAPIBridge.class)) {
                    var access = mock(io.papermc.paper.registry.RegistryAccess.class, inv -> {
                        if (!"getRegistry".equals(inv.getMethod().getName())) return null;
                        return java.lang.reflect.Proxy.newProxyInstance(
                                org.bukkit.Registry.class.getClassLoader(),
                                new Class<?>[]{org.bukkit.Registry.class},
                                (proxy, method, args) -> switch (method.getName()) {
                                    case "getOrThrow", "get" -> {
                                        NamespacedKey key = args[0] instanceof NamespacedKey nk ? nk
                                                : args[0] instanceof io.papermc.paper.registry.TypedKey<?> tk
                                                ? NamespacedKey.fromString(tk.key().asString())
                                                : NamespacedKey.minecraft("plains");
                                        yield proxyBiome(key);
                                    }
                                    default -> null;
                                }
                        );
                    });
                    var internalBridge = mock(io.papermc.paper.InternalAPIBridge.class, inv ->
                            inv.getMethod().getReturnType() == Biome.class
                                    ? proxyBiome(NamespacedKey.minecraft("custom"))
                                    : null);
                    raMock.when(io.papermc.paper.registry.RegistryAccess::registryAccess).thenReturn(access);
                    internalMock.when(io.papermc.paper.InternalAPIBridge::get).thenReturn(internalBridge);
                    cachedPlainsBiome = Biome.PLAINS;
                    return cachedPlainsBiome;
                }
            }
        }

        private static Player mockPlayer(UUID id, String name, Location location) {
            var p = mock(Player.class);
            when(p.getUniqueId()).thenReturn(id);
            when(p.getName()).thenReturn(name);
            when(p.getLocation()).thenReturn(location);
            return p;
        }

        private static Island mockIsland(
                UUID id,
                UUID owner,
                String name,
                int sizeChunks,
                Map<UUID, IslandMember> members,
                Map<UUID, IslandRole> roles
        ) {
            var island = mock(Island.class);
            var identity = mock(IslandIdentity.class);
            var membership = mock(IslandMembership.class);
            var geometry = mock(IslandGeometry.class);
            var meta = mock(IslandMetaContainer.class);
            var perms = mock(IslandPermissionView.class);

            when(identity.id()).thenReturn(id);
            when(identity.name()).thenReturn(name);
            when(identity.status()).thenReturn(IslandStatus.ACTIVE);
            when(identity.createdAt()).thenReturn(Instant.ofEpochMilli(1_000L));
            when(geometry.sizeChunks()).thenReturn(sizeChunks);
            when(membership.owner()).thenReturn(owner);
            when(membership.members()).thenReturn(members.values());
            when(membership.member(any())).thenAnswer(inv -> Optional.ofNullable(members.get(inv.getArgument(0))));
            when(membership.role(any())).thenAnswer(inv -> Optional.ofNullable(roles.get(inv.getArgument(0))));
            when(membership.isOwner(any())).thenAnswer(inv -> owner.equals(inv.getArgument(0)));
            when(membership.isMember(any())).thenAnswer(inv -> owner.equals(inv.getArgument(0)) || members.containsKey(inv.getArgument(0)));
            when(meta.get(any())).thenReturn(Optional.empty());

            when(island.id()).thenReturn(id);
            when(island.owner()).thenReturn(owner);
            when(island.identity()).thenReturn(identity);
            when(island.membership()).thenReturn(membership);
            when(island.geometry()).thenReturn(geometry);
            when(island.meta()).thenReturn(meta);
            when(island.permissions()).thenReturn(perms);
            return island;
        }

        @Override
        public void close() throws Exception {
            try {
                scope.close();
                triggers.close();
            } finally {
                bukkit.close();
            }
        }
    }
}
