package com.aether.sky.addon.warps;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.config.yaml.YamlFormat;
import com.aether.command.AetherCommands;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.SqlDialect;
import com.aether.gui.menu.MenuParser;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.audit.AuditLogService;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandPostResetEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.placeholder.SkyContextKeys;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.sync.ClusterSyncBus;
import com.aether.text.placeholder.registry.AetherPlaceholderHub;
import com.aether.text.placeholder.registry.PlaceholderModuleBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.aether.sky.addon.warps.WarpService.Field;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WarpsAddonTest {
    @TempDir Path folder;
    private DatabaseService db;
    private WarpsConfig config;
    private WarpService service;
    private AetherSkyProvider api;
    private Island island;
    private Player owner;
    private Player visitor;
    private UUID islandId;
    private UUID ownerId;
    private UUID visitorId;
    private MessageBundle messages;

    @BeforeEach
    void initialize() throws Exception {
        var configs = ConfigManager.builder().format(YamlFormat.create()).build();
        config = configs.load(WarpsConfig.class, folder.resolve("config.yml"),
                ResourceProvider.fromClassLoader(getClass().getClassLoader()), "config.yml").get();
        db = new TestDatabase(folder.resolve("warps.db"));
        api = mock(AetherSkyProvider.class, RETURNS_DEEP_STUBS);
        messages = mock(MessageBundle.class);
        ownerId = UUID.randomUUID();
        visitorId = UUID.randomUUID();
        islandId = UUID.randomUUID();
        island = mock(Island.class, RETURNS_DEEP_STUBS);
        owner = player(ownerId);
        visitor = player(visitorId);
        World world = mock(World.class);
        when(world.getName()).thenReturn("skyblock");
        Location at = new Location(world, 10, 100, 10);
        when(owner.getLocation()).thenReturn(at);
        when(island.id()).thenReturn(islandId);
        when(island.owner()).thenReturn(ownerId);
        when(island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)).thenReturn(true);
        when(api.database()).thenReturn(db);
        when(api.economy()).thenReturn(EconomyService.NOOP);
        when(api.auditLog()).thenReturn(AuditLogService.NOOP);
        when(api.executors().compute()).thenReturn((Executor) Runnable::run);
        when(api.quotas().resolveQuota(eq(owner), eq(island), eq("warps"), eq("count"), anyInt())).thenReturn(1);
        when(api.spatial().getIslandById(islandId)).thenReturn(Optional.of(island));
        when(api.spatial().getIslandAt(at)).thenReturn(Optional.of(island));
        when(api.players().findById(ownerId)).thenReturn(Optional.of(PlayerProfile.defaults(ownerId, "Owner")));
        when(api.players().resolveName(ownerId)).thenReturn("Owner");
        when(api.syncBus().tryAcquireLock(anyString(), any())).thenReturn(CompletableFuture.completedFuture(true));
        when(api.syncBus().releaseLock(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(api.syncBus().publishCustom(any(), any(), any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        service = new WarpService(api, () -> config, messages, null);
    }

    @Test
    void destructiveMigrationAndStableIdentityPreserveNewRelationsDuringEdits() throws Exception {
        db.migrate("as_warps", List.of(new DatabaseService.SchemaMigrationStep() {
            @Override public int version() { return 1; }
            @Override public void apply(Connection c, DatabaseService.SqlDialectKind dialect, String prefix) throws SQLException {
                try (var sql = c.createStatement()) {
                    sql.execute("CREATE TABLE " + prefix + "island_warps (warp_name TEXT PRIMARY KEY)");
                    sql.execute("INSERT INTO " + prefix + "island_warps VALUES ('legacy')");
                }
            }
        }));
        service.initialize();
        assertTrue(service.repository().all().isEmpty());
        WarpRecord first = create("shop");
        assertEquals("quota", service.create(owner, island, "farm", "farm").join());
        assertEquals("favorite-added", service.favorite(visitor, first).join());
        assertEquals("saved", service.whitelist(owner, first, visitorId, true).join());
        assertTrue(service.repository().visit(first.id()));
        assertEquals("saved", service.edit(owner, service.get(first.id()), Map.of(Field.NAME, "Market")).join());
        assertEquals("changed", service.edit(owner, first, Map.of(Field.PUBLIC, "off")).join());
        assertNull(service.find(islandId, "SHOP"));
        assertEquals(first.id(), service.find(islandId, "MARKET").id());
        service.close();

        var reloaded = new WarpRepository(db);
        reloaded.initialize();
        assertEquals(first.createdAt(), reloaded.find(islandId, "market").createdAt());
        assertEquals(1, reloaded.get(first.id()).visits());
        assertEquals(1, reloaded.favoriteCount(first.id()));
        assertTrue(reloaded.whitelist(first.id()).contains(visitorId));
        assertTrue(reloaded.delete(islandId, true).join());
        assertNull(reloaded.get(first.id()));
        assertTrue(reloaded.favorites(visitorId).isEmpty());
        assertTrue(reloaded.whitelist(first.id()).isEmpty());
        var empty = new WarpRepository(db);
        empty.initialize();
        assertTrue(empty.all().isEmpty());
    }

    @Test
    void saltedPasswordsAndVisitorGatesApplyAcrossSources() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        String password = WarpPasswordCodec.encode("secret");
        assertNotEquals(password, WarpPasswordCodec.encode("secret"));
        assertTrue(WarpPasswordCodec.matches(" secret ", password));
        assertFalse(WarpPasswordCodec.matches("wrong", password));
        assertFalse(WarpPasswordCodec.matches("secret", "v1:broken"));
        assertThrows(IllegalArgumentException.class, () -> WarpPasswordCodec.encode("with spaces"));

        when(island.membership().isBanned(visitorId)).thenReturn(true);
        for (TeleportSource source : List.of(TeleportSource.COMMAND, TeleportSource.GUI, TeleportSource.SIGN)) {
            assertEquals("banned", service.teleports().denial(visitor, island, warp, source));
            service.teleports().requestTeleport(visitor, warp.id(), null, source);
        }
        verify(api.teleports(), never()).teleportWithWarmup(any(), any());
        when(island.membership().isBanned(visitorId)).thenReturn(false);
        when(island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)).thenReturn(false);
        assertEquals("island-closed", service.teleports().denial(visitor, island, warp, TeleportSource.SIGN));
        when(island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW)).thenReturn(true);
        assertEquals("saved", service.edit(owner, warp, Map.of(Field.WHITELIST, "on")).join());
        assertEquals("whitelist-denied", service.teleports().denial(visitor, island, service.get(warp.id()), TeleportSource.GUI));

        assertEquals("saved", service.whitelist(owner, warp, visitorId, true).join());
        assertEquals("saved", service.password(owner, service.get(warp.id()), "secret").join());
        travelResult(true);
        service.teleports().requestTeleport(visitor, warp.id(), "wrong", TeleportSource.COMMAND);
        verify(api.teleports(), never()).teleportSafe(any(), any());
        service.teleports().quit(visitorId);
        service.teleports().requestTeleport(visitor, warp.id(), "secret", TeleportSource.COMMAND);
        service.teleports().requestTeleport(visitor, warp.id(), null, TeleportSource.SIGN);
        assertEquals(1, service.get(warp.id()).visits());
        verify(api.teleports(), times(2)).teleportSafe(eq(visitor), any());
    }

    @Test
    void inactiveIslandsRecoverImmediatelyAndRandomSkipsPaidAndRestrictedWarps() throws Exception {
        when(api.players().findById(ownerId)).thenReturn(Optional.of(
                new PlayerProfile(ownerId, "Owner", null, Instant.EPOCH)));
        service.initialize();
        WarpRecord warp = create("shop");
        assertFalse(service.directory().visible(visitorId, warp));
        assertNull(service.directory().random(visitorId, null, ""));
        service.joined(new org.bukkit.event.player.PlayerJoinEvent(owner, Component.empty()));
        assertTrue(service.directory().visible(visitorId, warp));
        assertEquals(warp.id(), service.directory().random(visitorId, null, "shop").id());
        assertNull(service.directory().random(visitorId, islandId, ""));
        assertEquals("saved", service.edit(owner, warp, Map.of(Field.COST, "1k")).join());
        assertNull(service.directory().random(visitorId, null, ""));
        assertEquals("saved", service.edit(owner, service.get(warp.id()), Map.of(Field.COST, "0", Field.LOCK, "on")).join());
        assertNull(service.directory().random(visitorId, null, ""));
        assertFalse(service.directory().visible(visitorId, service.get(warp.id())));
    }

    @Test
    void approvedTicketIsRequotedAndFailedWarmupRefundsTheFullAmount() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("saved", service.edit(owner, warp, Map.of(Field.COST, "10")).join());
        EconomyService wallet = mock(EconomyService.class);
        when(wallet.formatScaled(anyLong())).thenReturn("$10");
        when(api.economy()).thenReturn(wallet);
        when(wallet.hasScaled(eq(visitorId), anyLong())).thenReturn(true);
        when(wallet.withdrawScaled(eq(visitorId), anyLong())).thenReturn(true);
        when(wallet.depositScaled(eq(visitorId), anyLong())).thenReturn(true);
        var confirmation = new AtomicReference<Runnable>();
        when(api.teleports().teleportWithWarmup(eq(visitor), any())).thenReturn(CompletableFuture.completedFuture(false));
        service.teleports().requestTeleport(visitor, warp.id(), null, TeleportSource.GUI, (body, accept) -> confirmation.set(accept));
        assertNotNull(confirmation.get());
        verify(wallet, never()).withdrawScaled(any(), anyLong());

        var draft = service.get(warp.id());
        var newer = new WarpRecord(draft.id(), draft.islandId(), draft.name(), draft.normName(), draft.category(), draft.description(),
                draft.iconSpec(), draft.point(), true, false, null, false, 2_000, 0, null, draft.createdAt(), draft.updatedAt().plusMillis(1));
        assertTrue(service.repository().update(draft, newer).join());
        confirmation.get().run();
        verify(wallet, never()).withdrawScaled(any(), anyLong());
        confirmation.get().run();
        confirmation.get().run();
        verify(wallet).withdrawScaled(visitorId, 2_000);
        verify(wallet).depositScaled(visitorId, 2_000);
        assertEquals(0, service.get(warp.id()).visits());
    }

    @Test
    void successfulTicketPaysTaxAndBankOverflowAndCountsOnce() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("saved", service.edit(owner, warp, Map.of(Field.COST, "10")).join());
        EconomyService wallet = mock(EconomyService.class);
        when(wallet.formatScaled(anyLong())).thenReturn("$10");
        var bank = mock(IslandBankService.class);
        when(api.economy()).thenReturn(wallet);
        when(api.bank()).thenReturn(bank);
        when(wallet.hasScaled(visitorId, 1_000)).thenReturn(true);
        when(wallet.withdrawScaled(visitorId, 1_000)).thenReturn(true);
        when(wallet.depositScaled(ownerId, 150)).thenReturn(true);
        when(bank.isAvailable()).thenReturn(true);
        when(bank.depositAsync(islandId, visitorId, 950, IslandBankService.TxSource.ISLAND_ADDON_ACTION, "as_warps", "warp-fee:shop"))
                .thenReturn(CompletableFuture.completedFuture(new IslandBankService.BankTxResult(true, 800, 1_500, 150, null)));
        travelResult(true);
        service.teleports().requestTeleport(visitor, warp.id(), null, TeleportSource.COMMAND, (body, accept) -> accept.run());
        service.teleports().requestTeleport(visitor, warp.id(), null, TeleportSource.SIGN, (body, accept) -> accept.run());
        verify(wallet, times(2)).depositScaled(ownerId, 150);
        verify(bank, times(2)).depositAsync(eq(islandId), eq(visitorId), eq(950L), any(), eq("as_warps"), eq("warp-fee:shop"));
        assertEquals(1, service.get(warp.id()).visits());
    }

    @Test
    void addonDisableRefundsAPaidWarmupExactlyOnce() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("saved", service.edit(owner, warp, Map.of(Field.COST, "10")).join());
        EconomyService wallet = mock(EconomyService.class);
        when(wallet.formatScaled(1_000)).thenReturn("$10");
        when(wallet.hasScaled(visitorId, 1_000)).thenReturn(true);
        when(wallet.withdrawScaled(visitorId, 1_000)).thenReturn(true);
        when(wallet.depositScaled(visitorId, 1_000)).thenReturn(true);
        when(api.economy()).thenReturn(wallet);
        var warmup = new CompletableFuture<Boolean>();
        when(api.teleports().teleportWithWarmup(eq(visitor), any())).thenReturn(warmup);
        service.teleports().requestTeleport(visitor, warp.id(), null, TeleportSource.COMMAND, (body, accept) -> accept.run());
        verify(wallet).withdrawScaled(visitorId, 1_000);
        verify(wallet, never()).depositScaled(visitorId, 1_000);
        service.close();
        warmup.complete(false);
        verify(wallet).depositScaled(visitorId, 1_000);
        verify(api.teleports(), never()).teleportSafe(any(), any());
    }

    @Test
    void promotionSlotsReleaseAfterExpiryAndDefaultMenusParse() throws Exception {
        assertEquals(List.of("pw"), config.globalShortcut().aliases());
        assertEquals(5, config.directory().categories().size());
        assertEquals(3, config.sponsor().tiers().size());
        service.initialize();
        var candidates = new WarpRecord[4];
        for (int i = 0; i < candidates.length; i++) {
            Instant now = Instant.ofEpochMilli(System.currentTimeMillis());
            candidates[i] = new WarpRecord(UUID.randomUUID(), islandId, "warp" + i, "warp" + i, "general", null,
                    null, IslandPoint.of("skyblock", 10, 100, 10), true, false, null, false, 0, 0, null, now, now);
            assertTrue(service.repository().insert(candidates[i], 0).join());
        }
        var tier = service.sponsor().tier("1h");
        for (int i = 0; i < 3; i++) assertEquals("sponsor-purchased", service.sponsor().purchase(owner, candidates[i], tier, 60, 0).join());
        assertEquals("sponsor-full", service.sponsor().purchase(owner, candidates[3], tier, 60, 0).join());
        var expired = service.get(candidates[0].id());
        assertTrue(service.repository().update(expired, service.sponsored(expired, Instant.now().minusSeconds(1))).join());
        assertEquals("sponsor-purchased", service.sponsor().purchase(owner, candidates[3], tier, 60, 0).join());

        var manager = ConfigManager.builder().format(YamlFormat.create()).build();
        for (String menu : List.of("warps", "public-warps", "favorite-warps", "warp-editor", "warp-category", "warp-whitelist", "warp-sponsor")) {
            var diagnostics = new ConfigDiagnostics();
            try (var input = getClass().getClassLoader().getResourceAsStream("menus/" + menu + ".yml")) {
                assertNotNull(input);
                var section = manager.parseSection(menu, new InputStreamReader(input, StandardCharsets.UTF_8), diagnostics);
                var spec = MenuParser.parse(menu, section);
                assertFalse(diagnostics.hasErrors(), diagnostics::formatAll);
                assertFalse(spec.layout().isEmpty());
                for (String row : spec.layout()) {
                    assertEquals(9, row.length());
                    for (char symbol : row.toCharArray()) assertTrue(spec.icons().containsKey(symbol), menu + " " + symbol);
                }
            }
        }
    }

    @Test
    void v1FilesAreArchivedAndShortcutBuildsAndDetachesAllRoutes() throws Exception {
        var context = mock(AddonContext.class, RETURNS_DEEP_STUBS);
        when(context.dataFolder()).thenReturn(folder);
        when(context.configManager()).thenReturn(ConfigManager.builder().format(YamlFormat.create()).build());
        when(context.resources()).thenReturn(ResourceProvider.fromClassLoader(getClass().getClassLoader()));
        when(context.description().id()).thenReturn("as_warps");
        Files.writeString(folder.resolve("config.yml"), "config-version: 1\ncreate-warp-cost: 50\n");
        Files.createDirectories(folder.resolve("menus"));
        Files.writeString(folder.resolve("menus/warps.yml"), "old-menu");
        var upgraded = WarpsAddon.loadConfiguration(context).get();
        assertEquals(0, upgraded.economy().createWarpCost());
        assertEquals(List.of("pw"), upgraded.globalShortcut().aliases());
        assertFalse(Files.exists(folder.resolve("menus/warps.yml")));
        try (var folders = Files.list(folder)) {
            var archive = folders.filter(path -> path.getFileName().toString().startsWith("warps-v1-backup-"))
                    .findFirst().orElseThrow();
            assertEquals("old-menu", Files.readString(archive.resolve("warps.yml")));
            assertTrue(Files.readString(archive.resolve("config.yml")).contains("create-warp-cost: 50"));
        }

        var commands = AetherCommands.create(null);
        when(api.commandRegistry().commands()).thenReturn(commands);
        try (var ignored = WarpsCommands.shortcut(context, service)) {
            var dispatcher = new com.mojang.brigadier.CommandDispatcher<io.papermc.paper.command.brigadier.CommandSourceStack>();
            dispatcher.getRoot().addChild(commands.buildRootNode("root:as_warps").orElseThrow());
            var source = mock(io.papermc.paper.command.brigadier.CommandSourceStack.class);
            when(source.getSender()).thenReturn(visitor);
            for (String command : List.of("pwarp", "pwarp shop", "pwarp shop Owner secret", "pwarp search farm store",
                    "pwarp my", "pwarp fav", "pwarp random shop")) {
                var result = dispatcher.parse(command, source);
                assertFalse(result.getReader().canRead(), command);
                assertNotNull(result.getContext().getCommand(), command);
            }
        }
        assertTrue(commands.buildRootNode("root:as_warps").isEmpty());
    }

    @Test
    void signListenerBindsPdcWaxesAndRefreshesRenamedOrRepricedSign() throws Exception {
        var scheduler = mock(AetherScheduler.class);
        var scheduled = new AtomicReference<Runnable>();
        when(scheduler.runAtLocationLater(any(), any(), eq(1L))).thenAnswer(call -> {
            scheduled.set(call.getArgument(1));
            return null;
        });
        when(api.contextResolver().resolveForPlayer(owner)).thenReturn(Optional.of(island));
        when(messages.render(any(), eq("warps.sign-header"))).thenReturn(
                Component.empty().append(Component.text("[Island Warp]", NamedTextColor.LIGHT_PURPLE)));
        when(messages.render(any(), eq("warps.sign-free"))).thenReturn(
                Component.empty().append(Component.text("Right-click to visit", NamedTextColor.GREEN)));
        when(messages.render(any(), eq("warps.sign-fee"), any())).thenReturn(Component.text("Fee: $5"));
        EconomyService wallet = mock(EconomyService.class);
        when(wallet.formatScaled(500L)).thenReturn("$5");
        when(wallet.charge(any())).thenReturn(new EconomyService.ChargeResult(EconomyService.ChargeStatus.FREE, null, ""));
        when(api.economy()).thenReturn(wallet);

        service = new WarpService(api, () -> config, messages, scheduler);
        service.initialize();
        WarpRecord warp = create("shop");

        Block block = mock(Block.class);
        Sign sign = mock(Sign.class);
        SignSide front = mock(SignSide.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        Location signAt = owner.getLocation();
        when(block.getLocation()).thenReturn(signAt);
        when(block.getState()).thenReturn(sign);
        when(sign.getSide(Side.FRONT)).thenReturn(front);
        when(sign.getPersistentDataContainer()).thenReturn(pdc);

        // Simulate NMS NBT round-trip returning structurally different Component trees with identical plain text.
        when(front.lines()).thenReturn(List.of(
                Component.text("[Island Warp]"),
                Component.text("shop"),
                Component.text("Owner"),
                Component.text("Right-click to visit")
        ));

        var listener = new WarpSignListener(service);
        var writeEvent = new SignChangeEvent(block, owner, new java.util.ArrayList<>(List.of(
                Component.text("[Warp]"), Component.text("shop"), Component.empty(), Component.empty()
        )), Side.FRONT);
        listener.write(writeEvent);
        assertFalse(writeEvent.isCancelled());
        assertNotNull(scheduled.get());
        scheduled.get().run();

        verify(pdc).set(WarpService.key("warp_id"), PersistentDataType.STRING, warp.id().toString());
        verify(sign).setWaxed(true);
        verify(sign).update();

        // Rename & reprice warp, then right-click the sign to verify front refresh and teleport invocation.
        assertEquals("saved", service.edit(owner, service.get(warp.id()), Map.of(Field.NAME, "Mall", Field.COST, "5")).join());
        when(pdc.get(WarpService.key("warp_id"), PersistentDataType.STRING)).thenReturn(warp.id().toString());
        when(front.line(1)).thenReturn(Component.text("shop"));
        when(front.line(3)).thenReturn(Component.text("Right-click to visit"));

        var interact = new PlayerInteractEvent(owner, Action.RIGHT_CLICK_BLOCK, null, block, org.bukkit.block.BlockFace.NORTH, EquipmentSlot.HAND);
        when(island.membership().isTrusted(ownerId)).thenReturn(true);
        travelResult(true);
        listener.use(interact);

        assertEquals(org.bukkit.event.Event.Result.DENY, interact.useInteractedBlock());
        verify(front).line(1, Component.text("Mall"));
        verify(front).line(3, Component.text("Fee: $5"));
        verify(sign, times(2)).update();
        verify(api.teleports()).teleportSafe(eq(owner), any());
    }

    @Test
    void placeholdersExposeIslandDirectoryFavoritesAndTopRankings() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("favorite-added", service.favorite(visitor, warp).join());
        assertTrue(service.repository().visit(warp.id()));
        assertTrue(service.repository().visit(warp.id()));
        assertEquals("sponsor-purchased", service.sponsor().purchase(owner, service.get(warp.id()),
                service.sponsor().tier("1h"), 60, 0).join());
        service.directory().refreshTop();

        var hub = AetherPlaceholderHub.createLocal();
        var expansion = hub.register(this, "aethersky", "test", "2.0", false);
        when(api.contextResolver().resolveForPlayer(owner)).thenReturn(Optional.of(island));
        when(api.contextResolver().resolveForOffline(ownerId)).thenReturn(Optional.of(island));
        var keys = new SkyContextKeys(api.contextResolver(), api.spatial(), ignored -> java.util.Locale.US);
        PlaceholderRegistry registry = new PlaceholderRegistry() {
            @Override public PlaceholderModuleBuilder module(String namespace, String ownerId) { return expansion.module(namespace, ownerId); }
            @Override public SkyContextKeys contextKeys() { return keys; }
        };
        when(api.placeholders()).thenReturn(registry);
        var ctx = mock(AddonContext.class, RETURNS_DEEP_STUBS);
        when(ctx.api()).thenReturn(api);
        when(ctx.description().id()).thenReturn("as_warps");
        when(ctx.placeholders("warps")).thenAnswer(call -> registry.module("warps", "as_warps"));

        WarpsPlaceholders.register(ctx, service);

        assertEquals("1", hub.resolve(owner, "aethersky", "warps_island_count"));
        assertEquals("1", hub.resolve(owner, "aethersky", "warps_island_public_count"));
        assertEquals("2", hub.resolve(owner, "aethersky", "warps_island_total_visits"));
        assertEquals("1", hub.resolve(owner, "aethersky", "warps_island_total_favorites"));
        assertEquals("1", hub.resolve(owner, "aethersky", "warps_island_max"));
        assertEquals("1", hub.resolve(visitor, "aethersky", "warps_public_count"));
        assertEquals("1", hub.resolve(visitor, "aethersky", "warps_sponsored_count"));
        assertEquals("1", hub.resolve(visitor, "aethersky", "warps_player_favorites_count"));
        assertEquals("shop", hub.resolve(visitor, "aethersky", "warps_top_visits_1_name"));
        assertEquals("Owner", hub.resolve(visitor, "aethersky", "warps_top_visits_1_owner"));
        assertEquals("shop", hub.resolve(visitor, "aethersky", "warps_top_visits_1_category"));
        assertEquals("2", hub.resolve(visitor, "aethersky", "warps_top_visits_1_value"));
        assertEquals("1", hub.resolve(visitor, "aethersky", "warps_top_favorites_1_value"));
        assertEquals("7", hub.resolve(visitor, "aethersky", "warps_top_popular_1_value"));
        assertEquals("", hub.resolve(visitor, "aethersky", "warps_top_visits_2_name"));
        hub.close();
    }

    @Test
    @SuppressWarnings("unchecked")
    void clusterSyncMessageReloadsWarpsFavoritesAndWhitelistAcrossNodes() throws Exception {
        var subscriber = new AtomicReference<java.util.function.Consumer<ClusterSyncBus.CustomSyncMessage>>();
        when(api.syncBus().nodeId()).thenReturn("node-a");
        when(api.syncBus().subscribeCustom(eq(WarpService.key("sync")), any())).thenAnswer(call -> {
            subscriber.set(call.getArgument(1));
            return (AutoCloseable) () -> {};
        });
        service.initialize();
        assertNotNull(subscriber.get());

        // Write directly via another repository instance simulating remote node-b writing to shared SQL.
        var remoteRepo = new WarpRepository(db);
        remoteRepo.initialize();
        Instant now = Instant.ofEpochMilli(System.currentTimeMillis());
        var remoteWarp = new WarpRecord(UUID.randomUUID(), islandId, "remote", "remote", "shop", null, null,
                IslandPoint.of("skyblock", 10, 100, 10), true, false, null, true, 0, 0, null, now, now);
        assertTrue(remoteRepo.insert(remoteWarp, 0).join());
        assertTrue(remoteRepo.setRelation(true, visitorId, remoteWarp.id(), true).join());
        assertTrue(remoteRepo.setRelation(false, visitorId, remoteWarp.id(), true).join());

        // Self-originated message must be ignored.
        subscriber.get().accept(new ClusterSyncBus.CustomSyncMessage(WarpService.key("sync"), islandId, null, "node-a",
                "WARP_UPSERT:" + remoteWarp.id()));
        assertNull(service.get(remoteWarp.id()));

        // Remote node messages hydrate warp, favorite, whitelist, and evict on delete.
        subscriber.get().accept(new ClusterSyncBus.CustomSyncMessage(WarpService.key("sync"), islandId, null, "node-b",
                "WARP_UPSERT:" + remoteWarp.id()));
        subscriber.get().accept(new ClusterSyncBus.CustomSyncMessage(WarpService.key("sync"), islandId, visitorId, "node-b",
                "FAV_SYNC:" + visitorId + ":" + remoteWarp.id() + ":1"));
        subscriber.get().accept(new ClusterSyncBus.CustomSyncMessage(WarpService.key("sync"), islandId, visitorId, "node-b",
                "WL_SYNC:" + remoteWarp.id() + ":" + visitorId + ":1"));
        service.repository().enqueue(() -> CompletableFuture.completedFuture(null)).join();

        assertNotNull(service.get(remoteWarp.id()));
        assertTrue(service.repository().favorites(visitorId).contains(remoteWarp.id()));
        assertTrue(service.repository().whitelist(remoteWarp.id()).contains(visitorId));

        assertTrue(remoteRepo.delete(remoteWarp.id(), false).join());
        subscriber.get().accept(new ClusterSyncBus.CustomSyncMessage(WarpService.key("sync"), islandId, null, "node-b",
                "WARP_DELETE:" + remoteWarp.id()));
        service.repository().enqueue(() -> CompletableFuture.completedFuture(null)).join();
        assertNull(service.get(remoteWarp.id()));
    }

    @Test
    void islandDeleteAndResetPurgeWarpsAndRefreshTopSnapshotsImmediately() throws Exception {
        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("favorite-added", service.favorite(visitor, warp).join());
        service.directory().refreshTop();
        assertNotNull(service.directory().top(WarpSortMode.POPULAR, 1));

        service.islandReset(new IslandPostResetEvent(island, true));
        service.repository().enqueue(() -> CompletableFuture.completedFuture(null)).join();
        assertNull(service.get(warp.id()));
        assertTrue(service.repository().favorites(visitorId).isEmpty());
        assertNull(service.directory().top(WarpSortMode.POPULAR, 1));

        WarpRecord second = create("mall");
        service.directory().refreshTop();
        assertNotNull(service.directory().top(WarpSortMode.POPULAR, 1));

        service.islandDeleted(new IslandPostDeleteEvent(island, true));
        service.repository().enqueue(() -> CompletableFuture.completedFuture(null)).join();
        assertNull(service.get(second.id()));
        assertNull(service.directory().top(WarpSortMode.POPULAR, 1));
    }

    @Test
    void configNullSafetyBlockedIconsAndLangKeysAreComplete() throws Exception {
        var sparse = new WarpsConfig(3, true, null, null, null, null, null, null);
        assertNotNull(sparse.globalShortcut().aliases());
        assertNotNull(sparse.directory().blockedIconMaterials());
        assertNotNull(sparse.directory().categories());
        assertNotNull(sparse.economy().visitFee());
        assertNotNull(sparse.sponsor().tiers());
        assertEquals("[Warp]", sparse.signs().headerTrigger());

        service.initialize();
        WarpRecord warp = create("shop");
        assertEquals("icon-invalid", service.edit(owner, warp, Map.of(Field.ICON, "BARRIER")).join());
        assertEquals("icon-invalid", service.edit(owner, warp, Map.of(Field.ICON, "BEDROCK")).join());
        assertEquals("toggle-invalid", service.edit(owner, warp, Map.of(Field.PUBLIC, "invalid")).join());

        var manager = ConfigManager.builder().format(YamlFormat.create()).build();
        for (String lang : List.of("lang/zh_CN.yml", "lang/en_US.yml")) {
            var diagnostics = new ConfigDiagnostics();
            try (var input = getClass().getClassLoader().getResourceAsStream(lang)) {
                assertNotNull(input, lang);
                var root = manager.parseSection(lang, new InputStreamReader(input, StandardCharsets.UTF_8), diagnostics);
                assertFalse(diagnostics.hasErrors(), diagnostics::formatAll);
                var warps = root.section("warps");
                for (String key : List.of("toggle-invalid", "ui-main-btn", "ui-main-lore-count", "ui-main-lore-actions",
                        "empty-v2", "sponsor-full", "sponsor-wait", "admin-delwarp-desc")) {
                    assertNotNull(warps.getString(key, null), lang + " missing warps." + key);
                }
            }
        }
    }

    private Player player(UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.hasPermission(WarpsPermissions.BYPASS_COST)).thenReturn(false);
        when(player.hasPermission(WarpsPermissions.BYPASS_ACCESS)).thenReturn(false);
        when(player.hasPermission(com.aether.sky.api.permission.SkyPermissions.BYPASS_LIMITS)).thenReturn(false);
        when(player.locale()).thenReturn(java.util.Locale.US);
        return player;
    }

    private WarpRecord create(String name) {
        assertEquals("saved", service.create(owner, island, name, "shop").join());
        assertEquals("saved", service.edit(owner, service.find(islandId, name), Map.of(Field.PUBLIC, "on")).join());
        return service.find(islandId, name);
    }

    @SuppressWarnings("unchecked")
    private void travelResult(boolean result) {
        when(api.teleports().teleportWithWarmup(any(), any())).thenAnswer(call ->
                ((java.util.function.Supplier<CompletableFuture<Boolean>>) call.getArgument(1)).get());
        when(api.teleports().teleportSafe(any(), any())).thenReturn(CompletableFuture.completedFuture(result));
    }

    private record TestDatabase(Path file) implements DatabaseService {
        @Override public boolean isSqlite() { return true; }
        @Override public String tablePrefix() { return "test_"; }
        @Override public Connection getConnection() throws SQLException { return DriverManager.getConnection("jdbc:sqlite:" + file); }

        @Override
        public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
            return CompletableFuture.supplyAsync(() -> {
                try (Connection c = getConnection()) { return action.apply(c); }
                catch (SQLException error) { throw new java.util.concurrent.CompletionException(error); }
            }).orTimeout(5, TimeUnit.SECONDS);
        }

        @Override
        public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
            return queryAsync(c -> { action.accept(c); return null; });
        }

        @Override
        public int migrate(String namespace, List<SchemaMigrationStep> migrations) throws SQLException {
            List<SchemaMigration> adapted = migrations.stream().<SchemaMigration>map(step -> new SchemaMigration() {
                @Override public int version() { return step.version(); }
                @Override public void apply(Connection c, SqlDialect dialect, String prefix) throws SQLException {
                    step.apply(c, SqlDialectKind.SQLITE, prefix);
                }
            }).toList();
            try (Connection c = getConnection()) {
                c.setAutoCommit(false);
                int version = SchemaMigrator.migrate(c, SqlDialect.SQLITE, tablePrefix(), namespace, adapted);
                c.commit();
                return version;
            }
        }
    }
}
