package com.aether.sky.addon.bank;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.AnchorLocation;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.ExpenseRequest;
import com.aether.economy.ledger.FundingPolicy;
import com.aether.economy.ledger.IncomeRequest;
import com.aether.economy.ledger.TxChannel;
import com.aether.sky.addon.bank.BankGovernanceAndUpgradesTest.TestLedger;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.IslandMetaContainer;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.api.sync.ClusterSyncBus;
import org.bukkit.Bukkit;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigDocument;
import com.aether.config.node.ConfigNode;
import com.aether.config.yaml.YamlFormat;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class IslandBankServiceTest {
    @TempDir Path directory;
    private final List<AetherDatabase> openedDatabases = new ArrayList<>();

    @AfterEach
    void closeDatabases() {
        for (var db : openedDatabases) db.close();
        openedDatabases.clear();
    }

    @Test
    void manualDepositWithdrawAndLiquidationAreSingleTransactionAtomicAndM2Neutral() throws Exception {
        Fixture f = fixture();
        UUID islandId = f.island().id();
        UUID ownerId = f.island().owner();
        f.ledger().balances.put(AccountId.player(ownerId), 10_000L);

        try (var bank = f.open()) {
            var dep = bank.depositFromWallet(islandId, ownerId, 4_000L, 10_000L);
            assertTrue(dep.success());
            assertEquals(4_000L, bank.cachedBalanceScaled(islandId));
            assertEquals(6_000L, f.ledger().balanceMinor(AccountId.player(ownerId), f.ledger().coins));

            var wd = bank.withdrawToWallet(islandId, ownerId, 1_500L);
            assertTrue(wd.success());
            assertEquals(2_500L, bank.cachedBalanceScaled(islandId));
            assertEquals(7_500L, f.ledger().balanceMinor(AccountId.player(ownerId), f.ledger().coins));

            // Liquidation refund returns exact remaining funds to owner
            var liq = bank.liquidateIsland(islandId, ownerId, false);
            assertTrue(liq.success());
            assertEquals(0L, bank.cachedBalanceScaled(islandId));
            assertEquals(10_000L, f.ledger().balanceMinor(AccountId.player(ownerId), f.ledger().coins));
        }
    }

    @Test
    void routingPolicyHandlesExpenseSplitTaxTenantRentAndRejectOverflow() throws Exception {
        Fixture f = fixture();
        f.configure("treasury.default-capacity", 10.0); // 1000 scaled
        f.configure("machines.on-bank-full", "REJECT_OVERFLOW");
        Island island = f.island();
        UUID islandId = island.id();
        UUID ownerId = island.owner();
        UUID tenantId = UUID.randomUUID();

        var perms = island.permissions();
        when(perms.getSetting(BankFlags.ROUTING)).thenReturn(true);
        when(perms.getSetting(BankFlags.INCOME)).thenReturn(true);
        when(perms.getSetting(BankFlags.EXPENSE)).thenReturn(true);
        when(perms.hasPermission(ownerId, BankFlags.SHOP)).thenReturn(true);
        when(perms.hasPermission(tenantId, BankFlags.TENANT_MACHINE)).thenReturn(true);
        when(island.meta().get(BankFlags.TENANT_RENT_RATE)).thenReturn(Optional.of(0.20));
        when(island.meta().get(BankFlags.CUSTOM_TAX_RATE)).thenReturn(Optional.of(0.50));
        when(f.api().spatial().getIslandAt("skyblock", 10, 20)).thenReturn(Optional.of(island));

        f.ledger().balances.put(AccountId.island(islandId), 600L);
        f.ledger().balances.put(AccountId.player(ownerId), 500L);

        try (var bank = f.open()) {
            var gov = new BankGovernanceAndUpgrades(f.api(), bank, f::config);
            bank.attachGovernance(gov);
            var routing = new SkyIslandRoutingPolicyProvider(f.api(), bank, gov, new BankPlayerMode(f.api()), f::config);
            f.ledger().registerRoutingPolicy(routing);

            // 1. TREASURY_FIRST expense splits 600 treasury + 300 personal in one atomic tx
            var exp = f.ledger().routeExpense(new ExpenseRequest(
                    UUID.randomUUID(), TxChannel.MANUAL_GUI, "AetherShop", f.ledger().coins,
                    ownerId, ownerId, islandId, null, 900L, FundingPolicy.TREASURY_FIRST,
                    true, AccountId.taxSink("shop"), false, "buy:diamond"
            ));
            assertTrue(exp.success());
            assertEquals(-600L, exp.treasuryDeltaMinor());
            assertEquals(-300L, exp.walletDeltaMinor());
            assertEquals(0L, bank.cachedBalanceScaled(islandId));
            assertEquals(200L, f.ledger().balanceMinor(AccountId.player(ownerId), f.ledger().coins));

            // 2. Machine income with 50% island tax splits 400 treasury + 400 owner
            var inc = f.ledger().routeIncome(new IncomeRequest(
                    UUID.randomUUID(), TxChannel.SELL_CHEST, "AetherChests", f.ledger().coins,
                    ownerId, ownerId, null, new AnchorLocation("skyblock", 10, 64, 20),
                    800L, AccountId.systemMint("shop"), true, "sell"
            ));
            assertTrue(inc.success());
            assertEquals(400L, inc.treasuryDeltaMinor());
            assertEquals(400L, inc.walletDeltaMinor());
            assertEquals(400L, bank.cachedBalanceScaled(islandId));

            // 3. Tenant machine pays 20% commercial rent (200 -> island, 800 -> tenant)
            var rent = f.ledger().routeIncome(new IncomeRequest(
                    UUID.randomUUID(), TxChannel.MINION_AUTO, "AetherMinions", f.ledger().coins,
                    tenantId, tenantId, null, new AnchorLocation("skyblock", 10, 64, 20),
                    1_000L, AccountId.systemMint("shop"), true, "minion"
            ));
            assertTrue(rent.success());
            assertEquals(200L, rent.rentDeltaMinor());
            assertEquals(800L, rent.walletDeltaMinor());
            assertEquals(600L, bank.cachedBalanceScaled(islandId));

            // 4. Machine overflow under REJECT_OVERFLOW rejects with CAPACITY_EXCEEDED + islandId
            var overflow = f.ledger().routeIncome(new IncomeRequest(
                    UUID.randomUUID(), TxChannel.SELL_CHEST, "AetherChests", f.ledger().coins,
                    ownerId, ownerId, null, new AnchorLocation("skyblock", 10, 64, 20),
                    1_000L, AccountId.systemMint("shop"), true, "overflow"
            ));
            assertFalse(overflow.success());
            assertEquals(EconomyError.CAPACITY, overflow.error());
            assertEquals(islandId, overflow.islandId());
        }
    }

    @Test
    void shutdownCoalescesAutomaticDepositsIntoOneLedgerEntry() throws Exception {
        Fixture f = fixture();
        f.configure("treasury.ledger-coalescing.window-seconds", 300);
        UUID id = f.island().id();
        try (var bank = f.open()) {
            for (int i = 0; i < 100; i++) {
                assertTrue(bank.depositAtomic(id, null, 50, TxSource.ECOSYSTEM_DIRECT, "AetherChests", "", 100_000).success());
            }
            assertEquals(5_000L, bank.cachedBalanceScaled(id));
        }
        try (var bank = f.open()) {
            var ledger = bank.queryLedger(id, 1, 30).join();
            assertEquals(1, ledger.size());
            assertEquals(5_000L, ledger.getFirst().deltaScaled());
            assertEquals("Combined deposits x100", ledger.getFirst().note());
            bank.refreshRanking();
            assertEquals(1, bank.rankOf(id));
        }
    }

    @Test
    void appliesInterestAndUpkeepOncePerIntervalAndCarriesUnpaidDebt() throws Exception {
        Fixture f = fixture();
        Island island = f.island();
        UUID id = island.id();
        try (var bank = f.open()) {
            assertTrue(bank.depositExact(id, null, 1_000, 2_000, TxSource.MANUAL_DEPOSIT, "test").success());
            assertEquals(0L, bank.applyMaintenance(island, 1_000, 1_000, 2_000, true, 500, 0.1, 0.02, 100, 40, true));
            assertEquals(1_020L, bank.cachedBalanceScaled(id));
            assertEquals(0L, bank.applyMaintenance(island, 1_500, 1_000, 2_000, true, 500, 0.1, 0.02, 100, 40, true));
            assertEquals(1_020L, bank.cachedBalanceScaled(id));
            assertEquals(80L, bank.applyMaintenance(island, 2_000, 1_000, 2_000, false, 500, 0.1, 0.02, 100, 1_100, true));
            assertEquals(0L, bank.cachedBalanceScaled(id));
            assertTrue(bank.depositExact(id, null, 100, 2_000, TxSource.MANUAL_DEPOSIT, "test").success());
            assertEquals(0L, bank.applyMaintenance(island, 3_000, 1_000, 2_000, false, 500, 0.1, 0.02, 100, 0, true));
            assertEquals(20L, bank.cachedBalanceScaled(id));
        }
    }

    @Test
    void commandValidatesInputAndTransfersAtomically() throws Exception {
        Fixture f = fixture();
        f.configure("treasury.default-capacity", 10);
        f.configure("treasury.min-transaction", 1);
        Island island = f.island();
        UUID id = island.id();
        UUID actor = island.owner();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(actor);
        when(player.hasPermission(BankPermissions.USE)).thenReturn(true);
        when(island.permissions().hasPermission(actor, BankFlags.DEPOSIT)).thenReturn(true);
        when(island.permissions().hasPermission(actor, BankFlags.WITHDRAW)).thenReturn(true);

        var messages = com.aether.config.paper.MessageBundle.inMemory(Map.of(
                "bank.full", "full", "bank.wallet-empty", "wallet empty", "bank.bank-empty", "bank empty",
                "bank.below-minimum", "minimum <min>", "bank.exceeds-capacity", "capacity <remaining>",
                "bank.insufficient-wallet", "wallet needs <amount>", "bank.too-many-decimals", "too many decimals",
                "bank.balance", "bal <balance>", "bank.error.wallet-transfer-failed", "wallet rejected"));
        var output = new ArrayList<String>();
        doAnswer(inv -> {
            output.add(com.aether.text.SafeMiniMessage.plainText(inv.getArgument(0)));
            return null;
        }).when(player).sendMessage(any(net.kyori.adventure.text.Component.class));

        var economy = mock(EconomyService.class);
        when(f.api().economy()).thenReturn(economy);
        when(economy.formatScaled(anyLong())).thenAnswer(c -> MoneyMath.decimal(c.getArgument(0)).toPlainString());
        when(economy.balanceScaled(actor)).thenAnswer(c -> f.ledger().balanceMinor(AccountId.player(actor), f.ledger().coins));
        when(economy.hasScaled(eq(actor), anyLong())).thenAnswer(c ->
                f.ledger().balanceMinor(AccountId.player(actor), f.ledger().coins) >= c.<Long>getArgument(1));

        var context = mock(AddonContext.class);
        when(context.api()).thenReturn(f.api());

        try (var bukkit = mockStatic(Bukkit.class); var bank = f.open()) {
            var commands = new BankCommands(context, bank, null, new BankPlayerMode(f.api()), messages, f::config);
            assertEquals(0, commands.transfer(player, island, "all", false));
            assertEquals("bank empty", output.getLast());
            assertEquals(0, commands.transfer(player, island, "all", true));
            assertEquals("wallet empty", output.getLast());
            assertEquals(0, commands.transfer(player, island, "0.99", true));
            assertEquals("minimum 1.00", output.getLast());
            assertEquals(0, commands.transfer(player, island, "11", true));
            assertEquals("capacity 10.00", output.getLast());

            f.ledger().balances.put(AccountId.player(actor), 500L);
            assertEquals(1, commands.transfer(player, island, "2", true));
            assertEquals(200L, bank.cachedBalanceScaled(id));
            assertEquals(300L, f.ledger().balanceMinor(AccountId.player(actor), f.ledger().coins));
        }
    }

    private final class Fixture {
        private final AddonContext context;
        private final AetherSkyProvider api;
        private final Island island;
        private final TestLedger ledger;
        private BankConfig config;

        Fixture(AddonContext context, AetherSkyProvider api, BankConfig config, Island island, TestLedger ledger) {
            this.context = context;
            this.api = api;
            this.config = config;
            this.island = island;
            this.ledger = ledger;
        }

        AetherSkyProvider api() { return api; }
        BankConfig config() { return config; }
        Island island() { return island; }
        TestLedger ledger() { return ledger; }
        IslandBankServiceImpl open() throws SQLException { return new IslandBankServiceImpl(api, this::config, () -> ledger); }

        void configure(String path, Object value) throws Exception {
            var fmt = YamlFormat.create();
            var file = context.dataFolder().resolve("config.yml");
            ConfigNode.MapNode parsed;
            try (var reader = java.nio.file.Files.newBufferedReader(file, java.nio.charset.StandardCharsets.UTF_8)) {
                parsed = fmt.parse("config.yml", reader, new ConfigDiagnostics());
            }
            var doc = ConfigDocument.fromNode(parsed);
            doc.set(path, ConfigDocument.toNode(value));
            try (var writer = java.nio.file.Files.newBufferedWriter(file, java.nio.charset.StandardCharsets.UTF_8)) {
                fmt.write(doc.toNode(), writer);
            }
            config = BankConfig.load(context);
        }
    }

    private Fixture fixture() throws Exception {
        var context = mock(AddonContext.class);
        when(context.dataFolder()).thenReturn(java.nio.file.Files.createTempDirectory(directory, "settings"));
        when(context.resources()).thenReturn(com.aether.config.core.ResourceProvider.fromClassLoader(getClass().getClassLoader()));
        var config = BankConfig.load(context);
        var api = mock(AetherSkyProvider.class);
        var aetherDb = new AetherDatabase(directory, DatabaseConfig.sqlite("bank.db", "test_"), "BankTest");
        aetherDb.initialize();
        openedDatabases.add(aetherDb);
        DatabaseService sql = () -> aetherDb;
        var spatial = mock(SpatialIndex.class);
        var sync = mock(ClusterSyncBus.class);
        var players = mock(PlayerDataService.class);
        var executors = mock(AetherExecutors.class);
        var island = island(UUID.randomUUID());
        when(api.database()).thenReturn(sql);
        when(api.economy()).thenReturn(EconomyService.NOOP);
        when(api.spatial()).thenReturn(spatial);
        when(api.syncBus()).thenReturn(sync);
        when(api.players()).thenReturn(players);
        when(api.quotas()).thenReturn(QuotaResolver.NOOP);
        when(api.executors()).thenReturn(executors);
        when(api.placeholders()).thenReturn(PlaceholderRegistry.NOOP);
        when(executors.io()).thenReturn(Runnable::run);
        when(spatial.getIslandById(island.id())).thenReturn(Optional.of(island));
        when(spatial.allActiveIslands()).thenReturn(List.of(island));
        when(sync.isDistributed()).thenReturn(false);
        when(players.meta(any())).thenReturn(PlayerMetaContainer.EMPTY);
        return new Fixture(context, api, config, island, new TestLedger());
    }

    private static Island island(UUID owner) {
        UUID id = UUID.randomUUID();
        var island = mock(Island.class);
        var identity = mock(IslandIdentity.class);
        var membership = mock(IslandMembership.class);
        var meta = mock(IslandMetaContainer.class);
        when(island.id()).thenReturn(id);
        when(island.owner()).thenReturn(owner);
        when(island.identity()).thenReturn(identity);
        when(island.membership()).thenReturn(membership);
        when(island.permissions()).thenReturn(mock(IslandPermissionView.class));
        when(island.meta()).thenReturn(meta);
        when(meta.get(any())).thenReturn(Optional.empty());
        when(identity.name()).thenReturn("Test Island");
        when(identity.createdAt()).thenReturn(Instant.EPOCH);
        return island;
    }
}
