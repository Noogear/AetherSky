package com.aether.sky.addon.bank;

import com.aether.economy.AetherEconomySPI;
import com.aether.sky.addon.bank.proxy.CallerPolicyResolver;
import com.aether.sky.addon.bank.proxy.ExternalShopBridge;
import com.aether.sky.addon.bank.proxy.VaultProxyHost;
import com.aether.hook.economy.VaultEconomyBridge;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import example.shop.ShopStub;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.entity.Player;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import com.aether.sky.addon.bank.proxy.TargetIslandResolver;
import com.aether.sky.api.AetherExecutors;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.database.DatabaseService;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import org.bukkit.configuration.file.YamlConfiguration;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandIdentity;
import com.aether.sky.api.island.IslandMembership;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.api.limit.QuotaResolver;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.player.PlayerDataService;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.api.sync.ClusterSyncBus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class IslandBankServiceTest {
    @TempDir Path directory;

    @Test void directVaultBridgeRejectsProvidersThatAllowNegativeWallets() {
        var raw = mock(Economy.class);
        var player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("Essentials");
        var services = mock(ServicesManager.class);
        when(services.getRegistrations(Economy.class)).thenReturn(List.of(
                new RegisteredServiceProvider<>(Economy.class, raw, ServicePriority.Normal, owner)));
        when(raw.getBalance(player)).thenReturn(10.0);
        when(raw.has(player, 20)).thenReturn(true);
        var success = new EconomyResponse(20, -10, EconomyResponse.ResponseType.SUCCESS, "");
        when(raw.withdrawPlayer(player, 20)).thenReturn(success);
        when(raw.depositPlayer(player, 20)).thenReturn(success);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::getServicesManager).thenReturn(services);
            var bridge = new VaultEconomyBridge();
            assertTrue(bridge.init(null));
            assertFalse(bridge.has(player, 20));
            assertFalse(bridge.withdraw(player, 20));
            assertNull(bridge.withdrawRefundable(player, 20));
            verify(raw, never()).withdrawPlayer(player, 20);
            bridge.allowOverdraft(true);
            assertTrue(bridge.has(player, 20));
            assertTrue(bridge.withdraw(player, 20));
            var refund = bridge.withdrawRefundable(player, 20);
            assertNotNull(refund);
            assertTrue(refund.getAsBoolean());
            assertFalse(refund.getAsBoolean());
        }
    }

    @Test void dynamicSplitsReserveActualFundsForLocalAndSqlAccounts() throws Exception {
        for (boolean distributed : List.of(false, true)) {
            var fixture = fixture(distributed);
            UUID id = fixture.island().id();
            UUID actor = fixture.island().owner();
            try (var bank = fixture.open(); var workers = Executors.newFixedThreadPool(2)) {
                assertTrue(bank.depositExact(id, actor, 100, 100, TxSource.MANUAL_DEPOSIT, "test").success());
                var wallet = new java.util.concurrent.atomic.AtomicLong(20);
                java.util.function.Supplier<com.aether.sky.api.spi.IslandBankService.BankTxResult> debit = () ->
                        bank.withdrawUpToSplit(id, actor, 60, TxSource.VAULT_PROXY_EXPENSE, "test", candidate -> {
                            long personal = 60 + candidate.deltaScaled();
                            return wallet.getAndUpdate(balance -> balance >= personal ? balance - personal : balance) >= personal;
                        });
                var first = CompletableFuture.supplyAsync(debit, workers);
                var second = CompletableFuture.supplyAsync(debit, workers);
                var splits = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
                assertTrue(splits.stream().allMatch(result -> result.success()));
                assertEquals(100, -splits.stream().mapToLong(result -> result.deltaScaled()).sum());
                assertEquals(0, wallet.get());
                assertEquals(0, bank.transactionBalanceScaled(id));
                assertFalse(bank.withdrawUpToSplit(id, actor, 100, TxSource.VAULT_PROXY_EXPENSE,
                        "test", candidate -> false).success());
            }
        }
    }

    @Test void roundsMoneyAndKeepsEveryCentInTheSplit() {
        assertEquals(101, MoneyMath.toScaled(1.005));
        assertEquals(Long.MAX_VALUE, MoneyMath.toScaled(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> MoneyMath.toScaled(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> MoneyMath.toScaled(-1.0));
        long amount = Long.MAX_VALUE;
        long bank = MoneyMath.multiplyRate(amount, 0.25);
        assertEquals(2_305_843_009_213_693_952L, bank);
        assertEquals(amount, bank + (amount - bank));
    }

    @Test void machineReservationsKeepCapacityAvailableUntilSettlement() throws Exception {
        for (boolean distributed : List.of(false, true)) {
            Fixture fixture = fixture(distributed);
            UUID id = fixture.island().id();
            UUID actor = UUID.randomUUID();
            UUID sale = UUID.randomUUID();
            try (var bank = fixture.open()) {
                assertTrue(bank.depositExact(id, actor, 40, 100, TxSource.ADMIN_ADJUST, "test").success());
                var hold = bank.reserveMachineCredit(id, sale, actor, 60, 100, true, "test");
                assertTrue(hold.success());
                assertEquals(40, bank.cachedBalanceScaled(id));
                assertEquals("bank-cap-reached",
                        bank.reserveMachineCredit(id, UUID.randomUUID(), actor, 1, 100, true, "test").errorCode());
                assertFalse(bank.depositExact(id, actor, 1, 100, TxSource.ADMIN_ADJUST, "test").success());
                assertTrue(bank.finishMachineCredit(id, sale, actor, 60, 25, "test", ""));
                assertEquals(65, bank.cachedBalanceScaled(id));
                UUID released = UUID.randomUUID();
                assertTrue(bank.reserveMachineCredit(id, released, actor, 35, 100, true, "test").success());
                assertTrue(bank.finishMachineCredit(id, released, actor, 35, 0, "test", ""));
                assertTrue(bank.depositExact(id, actor, 35, 100, TxSource.ADMIN_ADJUST, "test").success());
                assertEquals(100, bank.cachedBalanceScaled(id));
            }
        }
    }

    @Test void commercialLeasePaysBothTreasuriesAndRejectsUnauthorizedMachines() throws Exception {
        for (boolean distributed : List.of(false, true)) {
            var fixture = fixture(distributed);
            var api = fixture.api();
            var tenant = fixture.island();
            var host = island(UUID.randomUUID());
            var tenantMeta = mock(com.aether.sky.api.island.IslandMetaContainer.class);
            var hostMeta = mock(com.aether.sky.api.island.IslandMetaContainer.class);
            when(tenant.meta()).thenReturn(tenantMeta);
            when(host.meta()).thenReturn(hostMeta);
            when(tenantMeta.get(BankFlags.CUSTOM_TAX_RATE)).thenReturn(Optional.of(1d));
            when(hostMeta.get(BankFlags.TENANT_RENT_RATE)).thenReturn(Optional.of(0.15));
            when(host.gameModeId()).thenReturn("classic");
            when(api.plugin()).thenReturn(mock(Plugin.class));
            var spatial = api.spatial();
            when(spatial.getIslandById(host.id())).thenReturn(Optional.of(host));
            when(spatial.getIslandByMember(tenant.owner(), "classic")).thenReturn(Optional.of(tenant));
            when(spatial.getIslandAt("world", 15, 32)).thenReturn(Optional.of(host));
            try (var bukkit = mockStatic(Bukkit.class); var bank = fixture.open();
                 var economy = new BankMachineEconomy(api, EconomyService.NOOP, bank, fixture::config)) {
                var tx = new AetherEconomySPI.TxContext(UUID.randomUUID(), "test", AetherEconomySPI.TxCategory.MACHINE_SALE,
                        tenant.owner(), null, null, new AetherEconomySPI.AnchorLocation("world", 15, 64, 32),
                        AetherEconomySPI.FundingPolicy.TREASURY_FIRST, false, false, "shop");
                var lease = java.time.Duration.ofSeconds(10);
                assertEquals("machine-no-access", economy.reserveDeposit(tx, 100_000, lease).join().errorCode());
                when(host.permissions().hasPermission(tenant.owner(), BankFlags.TENANT_MACHINE)).thenReturn(true);
                var authorized = new AetherEconomySPI.TxContext(UUID.randomUUID(), tx.sourcePlugin(), tx.category(),
                        tx.ownerId(), tx.actorId(), tx.explicitIslandId(), tx.anchor(), tx.fundingPolicy(), false, false, tx.note());
                var hold = economy.reserveDeposit(authorized, 100_000, lease).join();
                assertTrue(hold.ok(), hold.errorCode());
                assertEquals(0, bank.cachedBalanceScaled(host.id()));
                assertEquals(0, bank.cachedBalanceScaled(tenant.id()));
                var receipt = economy.commitDeposit(hold.token(), 100_000).join();
                assertTrue(receipt.success(), receipt.errorCode());
                assertEquals(15_000, receipt.allocation().rentDeltaScaled());
                assertEquals(85_000, receipt.allocation().treasuryDeltaScaled());
                assertEquals(15_000, bank.cachedBalanceScaled(host.id()));
                assertEquals(85_000, bank.cachedBalanceScaled(tenant.id()));
                assertSame(receipt, economy.commitDeposit(hold.token(), 100_000).join());
            }
        }
    }

    @Test void concurrentDebitsAndFailedWalletSplitsPreserveFunds() throws Exception {
        Fixture fixture = fixture(false);
        UUID id = fixture.island().id();
        try (var bank = fixture.open(); var workers = Executors.newFixedThreadPool(16)) {
            bank.depositAtomic(id, null, 2_000, TxSource.ADMIN_ADJUST, "test", "", 10_000);
            var operations = new CompletableFuture<?>[16];
            for (int t = 0; t < operations.length; t++) {
                operations[t] = CompletableFuture.runAsync(() -> {
                    for (int i = 0; i < 40; i++) {
                        var credit = i % 2 == 0
                                ? bank.depositExact(id, null, 1, 10_000, TxSource.ECOSYSTEM_DIRECT, "test")
                                : bank.depositSplit(id, null, 1, 10_000, TxSource.VAULT_PROXY_INCOME, "shop", candidate -> {
                                    try {
                                        Thread.sleep(1);
                                        return true;
                                    } catch (InterruptedException ex) {
                                        Thread.currentThread().interrupt();
                                        return false;
                                    }
                                });
                        assertTrue(credit.success(), credit.errorCode());
                        var debit = bank.withdrawAtomic(id, null, 1, TxSource.ISLAND_CORE_ACTION, "test", "");
                        assertTrue(debit.success(), debit.errorCode());
                    }
                }, workers);
            }
            CompletableFuture.allOf(operations).orTimeout(10, TimeUnit.SECONDS).join();
            assertEquals(2_000, bank.cachedBalanceScaled(id));
            var rejected = bank.depositSplit(id, null, 1_000, 2_500, TxSource.VAULT_PROXY_INCOME, "test", candidate -> {
                assertEquals(500, candidate.deltaScaled());
                assertEquals(500, candidate.overflowScaled());
                assertEquals(2_000, bank.cachedBalanceScaled(id));
                var reentrant = bank.withdrawAtomic(id, null, 1, TxSource.VAULT_PROXY_EXPENSE, "test", "");
                assertEquals("bank-busy", reentrant.errorCode());
                return false;
            });
            assertFalse(rejected.success());
            assertEquals(2_000, bank.cachedBalanceScaled(id));
        }
        try (var bank = fixture.open()) {
            assertEquals(2_000, bank.cachedBalanceScaled(id));
            long ledgerSum = 0;
            for (int page = 1; ; page++) {
                var ledger = bank.queryLedger(id, page, 100).join();
                if (ledger.isEmpty()) break;
                ledgerSum += ledger.stream().mapToLong(entry -> entry.deltaScaled()).sum();
            }
            assertEquals(2_000, ledgerSum);
        }
    }

    @Test void flushesMultipleBatchesWhileAccountsKeepAcceptingCredits() throws Exception {
        Fixture fixture = fixture(false);
        var islands = java.util.stream.IntStream.range(0, 300).mapToObj(ignored -> island(UUID.randomUUID())).toList();
        var spatial = fixture.api().spatial();
        for (Island island : islands) when(spatial.getIslandById(island.id())).thenReturn(Optional.of(island));
        try (var bank = fixture.open(); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Island island : islands) {
                var credit = bank.depositAtomic(island.id(), null, 1, TxSource.ADMIN_ADJUST, "test", "", 100);
                assertTrue(credit.success(), credit.errorCode());
            }
            var start = new java.util.concurrent.CountDownLatch(1);
            var flushes = workers.submit(() -> {
                start.await();
                for (int i = 0; i < 8; i++) bank.flush();
                return null;
            });
            var deposits = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int worker = 0; worker < 8; worker++) {
                deposits.add(workers.submit(() -> {
                    start.await();
                    for (Island island : islands) {
                        var credit = bank.depositAtomic(island.id(), null, 1, TxSource.ADMIN_ADJUST, "test", "", 100);
                        assertTrue(credit.success(), credit.errorCode());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var task : deposits) task.get(10, TimeUnit.SECONDS);
            flushes.get(10, TimeUnit.SECONDS);
            bank.flush();
        }
        try (var bank = fixture.open()) {
            for (Island island : islands) {
                assertEquals(9, bank.cachedBalanceScaled(island.id()));
                assertEquals(9, bank.queryLedger(island.id(), 1, 20).join().stream().mapToLong(entry -> entry.deltaScaled()).sum());
            }
        }
    }

    @Test void shutdownPersistsOutstandingAutomaticCreditsAsOneLedgerEntry() throws Exception {
        Fixture fixture = fixture(false);
        fixture.configure("treasury.ledger-coalescing.window-seconds", 300);
        UUID id = fixture.island().id();
        try (var bank = fixture.open()) {
            for (int i = 0; i < 1_000; i++) {
                assertTrue(bank.depositAtomic(id, null, 50, TxSource.ECOSYSTEM_DIRECT, "AetherChests", "", 100_000).success());
            }
            assertEquals(50_000, bank.cachedBalanceScaled(id));
        }
        try (var bank = fixture.open()) {
            assertEquals(50_000, bank.cachedBalanceScaled(id));
            var ledger = bank.queryLedger(id, 1, 30).join();
            assertEquals(1, ledger.size());
            assertEquals(50_000, ledger.getFirst().deltaScaled());
            assertEquals("Combined deposits x1000", ledger.getFirst().note());
            bank.refreshRanking();
            assertEquals(1, bank.rankOf(id));
        }
    }

    @Test void clusterDebitsUseAuthoritativeBalanceAcrossTwoInstances() throws Exception {
        Fixture fixture = fixture(true);
        UUID id = fixture.island().id();
        try (var first = fixture.open(); var second = fixture.open()) {
            assertTrue(first.depositAtomic(id, null, 100, TxSource.ADMIN_ADJUST, "test", "", 100).success());
            assertEquals(0, second.cachedBalanceScaled(id));
            assertTrue(second.withdrawAtomic(id, null, 80, TxSource.ADMIN_ADJUST, "test", "").success());
            assertFalse(first.withdrawAtomic(id, null, 30, TxSource.ADMIN_ADJUST, "test", "").success());
            assertEquals(20, first.cachedBalanceScaled(id));
            assertEquals(2, second.queryLedger(id, 1, 10).join().size());
        }
    }

    @Test void clusterWalletCallReleasesSqlBeforeCompensationAndNeverExposesPendingCredits() throws Exception {
        Fixture fixture = fixture(true);
        UUID id = fixture.island().id();
        UUID actor = fixture.island().owner();
        try (var first = fixture.open(); var second = fixture.open()) {
            assertTrue(first.depositExact(id, actor, 100, 100, TxSource.ADMIN_ADJUST, "test").success());
            var debit = first.withdrawSplit(id, actor, 20, TxSource.MANUAL_WITHDRAW, "test", candidate -> {
                assertEquals(80, second.transactionBalanceScaled(id));
                assertTrue(second.withdrawAtomic(id, actor, 10, TxSource.ADMIN_ADJUST, "peer", "").success());
                return false;
            });
            assertFalse(debit.success());
            assertEquals(90, second.transactionBalanceScaled(id));
            var reversal = first.queryLedger(id, 1, 10).join().getFirst();
            assertEquals(TxSource.REFUND, reversal.source());
            assertEquals(actor, reversal.actorId());
            assertEquals(20, reversal.deltaScaled());
            assertTrue(reversal.note().startsWith("wallet-rollback:"));

            var credit = first.depositSplit(id, actor, 30, 200, TxSource.MANUAL_DEPOSIT, "test", candidate -> {
                assertEquals(90, second.transactionBalanceScaled(id));
                assertFalse(second.withdrawAtomic(id, actor, 100, TxSource.ADMIN_ADJUST, "peer", "").success());
                return false;
            });
            assertFalse(credit.success());
            assertEquals(90, first.transactionBalanceScaled(id));
        }
    }

    @Test void configAppliesIndependentIncomeAndExpenseRules() throws Exception {
        Fixture fixture = fixture(false);
        var config = fixture.config();
        var resolver = new CallerPolicyResolver(config);
        assertNull(resolver.match("AetherChests", true));
        assertNull(resolver.match("AetherChests", false));
        assertEquals(0.25, resolver.match("ShopGUIPlus", true).share());
        assertEquals(com.aether.economy.AetherEconomySPI.FundingPolicy.TREASURY_ONLY, resolver.match("QuickShop-Hikari", false).fundingPolicy());
        fixture.configure("external-shop-bridge.income.filter-mode", "BLACKLIST");
        resolver.reload(fixture.config());
        assertNull(resolver.match("Essentials", true));
        assertNotNull(resolver.match("OtherShop", true));
        assertNull(resolver.match("OtherShop", false));
        assertNull(resolver.match("", true));
    }

    @Test void targetUsesPhysicalIslandThenCurrentThenUniqueOwner() throws Exception {
        Fixture fixture = fixture(false);
        var api = fixture.api();
        var spatial = api.spatial();
        UUID actor = fixture.island().owner();
        Island memberOf = island(UUID.randomUUID());
        when(memberOf.membership().isMember(actor)).thenReturn(true);
        when(memberOf.permissions().getSetting(BankFlags.ROUTING)).thenReturn(true);
        when(spatial.getIslandById(memberOf.id())).thenReturn(Optional.of(memberOf));
        when(spatial.getIslandsByMember(actor)).thenReturn(List.of(fixture.island(), memberOf));
        when(spatial.getCurrentIslandOf(actor)).thenReturn(Optional.of(memberOf));
        var router = new TargetIslandResolver(api, fixture::config);
        var rule = new CallerPolicyResolver(fixture.config()).match("QuickShop", true);
        assertSame(memberOf, router.resolve(actor, false, memberOf.id(), rule));
        assertSame(memberOf, router.resolve(actor, true, null, rule));
        assertSame(fixture.island(), router.resolve(actor, false, null, rule));
        UUID onlyMember = UUID.randomUUID();
        when(memberOf.membership().isMember(onlyMember)).thenReturn(true);
        when(fixture.island().membership().isMember(onlyMember)).thenReturn(true);
        when(spatial.getIslandsByMember(onlyMember)).thenReturn(List.of(fixture.island(), memberOf));
        assertNull(router.resolve(onlyMember, false, null, rule));
        var meta = mock(PlayerMetaContainer.class);
        String memberIslandId = memberOf.id().toString();
        when(api.players().meta(actor)).thenReturn(meta);
        when(meta.get(TargetIslandResolver.PRIMARY)).thenReturn(Optional.of(memberIslandId));
        assertSame(memberOf, router.resolve(actor, false, null, rule));
        fixture.configure("external-shop-bridge.multi-island.prefer-explicit-primary", false);
        assertSame(fixture.island(), router.resolve(actor, false, null, rule));
        fixture.configure("external-shop-bridge.multi-island.prefer-owner-over-member", false);
        assertNull(router.resolve(actor, false, null, rule));
        fixture.configure("external-shop-bridge.multi-island.ambiguous-fallback", "MOST_RECENT_VISITED");
        when(meta.get(TargetIslandResolver.LAST_VISITED)).thenReturn(Optional.of(memberIslandId));
        assertSame(memberOf, router.resolve(actor, false, null, rule));
    }

    @Test void vaultRegistersHighestAndKeepsCachedProxyReferencesAcrossProviderChanges() throws Throwable {
        Fixture fixture = fixture(false);
        var api = fixture.api();
        var owner = mock(OfflinePlayer.class);
        Island island = fixture.island();
        UUID ownerId = island.owner();
        var flags = island.permissions();
        when(owner.getUniqueId()).thenReturn(ownerId);
        var plugin = mock(Plugin.class);
        when(api.plugin()).thenReturn(plugin);
        when(plugin.getName()).thenReturn("AetherSky");
        when(plugin.isEnabled()).thenReturn(true);
        when(api.spatial().getIslandAt("world", 15, 32)).thenReturn(Optional.of(island));
        when(flags.getSetting(BankFlags.ROUTING)).thenReturn(true);
        when(flags.getSetting(BankFlags.INCOME)).thenReturn(true);
        var raw = mock(Economy.class);
        when(raw.getName()).thenReturn("First provider");
        when(raw.getBalance(owner)).thenReturn(42.0);
        var services = mock(ServicesManager.class);
        var registrations = new java.util.ArrayList<RegisteredServiceProvider<Economy>>();
        registrations.add(new RegisteredServiceProvider<>(Economy.class, raw, ServicePriority.Normal, plugin));
        when(services.getKnownServices()).thenReturn(List.of(Economy.class));
        when(services.getRegistrations(Economy.class)).thenReturn(registrations);
        var sandbox = mock(Server.class);
        try (var bukkit = mockStatic(Bukkit.class); var bank = fixture.open()) {
            bukkit.when(Bukkit::getServer).thenReturn(sandbox);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(Bukkit::getServicesManager).thenReturn(services);
            var policies = new CallerPolicyResolver(fixture.config());
            var islands = new TargetIslandResolver(api, fixture::config);
            try (var proxy = new VaultProxyHost(api, bank, fixture::config, policies, islands)) {
                var captures = org.mockito.ArgumentCaptor.forClass(Economy.class);
                proxy.refresh();
                verify(services).register(eq(Economy.class), captures.capture(), eq(plugin), eq(ServicePriority.Highest));
                var cached = assertInstanceOf(ExternalShopBridge.class, captures.getValue());
                assertEquals(42.0, cached.getBalance(owner));
                assertTrue(cached.hasBankSupport());
                fixture.configure("external-shop-bridge.expose-vault-bank-api", false);
                assertFalse(cached.hasBankSupport());
                fixture.configure("external-shop-bridge.expose-vault-bank-api", true);
                assertTrue(cached.depositAt(owner, 0.25, "world", 15, 32, "QuickShop"));
                verify(raw, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
                var response = cached.bankBalance("aethersky:" + fixture.island().id());
                assertTrue(response.transactionSuccess());
                assertEquals(0.25, response.balance);
                var replacement = mock(Economy.class);
                when(replacement.getName()).thenReturn("Second provider");
                registrations.clear();
                registrations.add(new RegisteredServiceProvider<>(Economy.class, replacement, ServicePriority.Normal, plugin));
                proxy.refresh();
                assertEquals("Second provider", cached.getName());
                registrations.clear();
                proxy.refresh();
                assertFalse(cached.depositPlayer(owner, 1.0).transactionSuccess());
            }
        }
    }

    @Test void startsWithoutVaultOnTheAddonClassLoader() throws Exception {
        String hostName = VaultProxyHost.class.getName();
        var loader = new ClassLoader(getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.milkbowl.vault.")) throw new ClassNotFoundException(name);
                String walletCalls = hostName.replace("VaultProxyHost", "GlobalWalletCalls");
                if (!name.equals(hostName) && !name.startsWith(hostName + "$")
                        && !name.equals(walletCalls) && !name.startsWith(walletCalls + "$")) return super.loadClass(name, resolve);
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) return loaded;
                try (var input = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] bytes = input.readAllBytes();
                    loaded = defineClass(name, bytes, 0, bytes.length);
                    if (resolve) resolveClass(loaded);
                    return loaded;
                } catch (java.io.IOException ex) {
                    throw new ClassNotFoundException(name, ex);
                }
            }
        };
        var fixture = fixture(false);
        Class<?> host = loader.loadClass(hostName);
        try (var bukkit = mockStatic(Bukkit.class); var bank = fixture.open()) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            var ctor = host.getConstructor(AetherSkyProvider.class, IslandBankServiceImpl.class, java.util.function.Supplier.class,
                    CallerPolicyResolver.class, TargetIslandResolver.class);
            java.util.function.Supplier<BankConfig> config = fixture::config;
            try (var instance = (AutoCloseable) ctor.newInstance(fixture.api(), bank, config,
                    new CallerPolicyResolver(config.get()), new TargetIslandResolver(fixture.api(), config))) {
                host.getMethod("refresh").invoke(instance);
                assertEquals(false, host.getMethod("isRegistered").invoke(instance));
                bukkit.verify(Bukkit::getServicesManager, never());
            }
        }
    }

    @Test void routesRealCallerAndHandlesSubCentMethodsAndCachedCoordinateDispatch() throws Throwable {
        Fixture fixture = fixture(false);
        var config = fixture.config();
        var api = fixture.api();
        var island = fixture.island();
        var actor = island.owner();
        var flags = island.permissions();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(actor);
        when(api.spatial().getIslandAt("sky", 1, 2)).thenReturn(Optional.of(island));
        when(api.spatial().getCurrentIslandOf(actor)).thenReturn(Optional.of(island));
        when(api.spatial().hasIslandContext(actor)).thenReturn(true);
        when(flags.getSetting(BankFlags.ROUTING)).thenReturn(true);
        when(flags.getSetting(BankFlags.INCOME)).thenReturn(true);
        when(flags.getSetting(BankFlags.EXPENSE)).thenReturn(true);
        when(flags.hasPermission(actor, BankFlags.SHOP)).thenReturn(true);
        var plugin = mock(Plugin.class);
        when(api.plugin()).thenReturn(plugin);
        when(plugin.getName()).thenReturn("AetherSky");
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("bank-test"));
        var raw = mock(Economy.class);
        when(raw.getName()).thenReturn("Essentials");
        var micro = new EconomyResponse(0.004, 10, EconomyResponse.ResponseType.SUCCESS, "");
        when(raw.depositPlayer(player, 0.004)).thenReturn(micro);
        when(raw.withdrawPlayer(player, 0.004)).thenReturn(micro);
        when(raw.has(player, 0.004)).thenReturn(true);
        when(raw.depositPlayer(eq(player), anyDouble())).thenAnswer(call -> {
            double amount = call.getArgument(1);
            return amount == 0.004 ? micro : new EconomyResponse(amount, 10, EconomyResponse.ResponseType.SUCCESS, "");
        });
        var providerPlugin = mock(Plugin.class);
        when(providerPlugin.getName()).thenReturn("Essentials");
        var registration = new RegisteredServiceProvider<>(Economy.class, raw, ServicePriority.Normal, providerPlugin);
        var services = mock(ServicesManager.class);
        when(services.getKnownServices()).thenReturn(List.of(Economy.class));
        when(services.getRegistrations(Economy.class)).thenReturn(List.of(registration));
        var paper = mock(Server.class);
        var shop = mock(JavaPlugin.class);
        var vault = mock(JavaPlugin.class);
        when(shop.getName()).thenReturn("ShopGUIPlus");
        when(vault.getName()).thenReturn("VaultUnlocked");
        var walletTasks = new java.util.ArrayDeque<Runnable>();
        var runWalletImmediately = new java.util.concurrent.atomic.AtomicBoolean();
        var scheduler = mock(io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class);
        doAnswer(call -> {
            java.util.function.Consumer<io.papermc.paper.threadedregions.scheduler.ScheduledTask> task = call.getArgument(1);
            if (runWalletImmediately.get()) task.accept(null);
            else walletTasks.add(() -> task.accept(null));
            return null;
        }).when(scheduler).run(eq(plugin), any());
        try (var bukkit = mockStatic(Bukkit.class); var javaPlugin = mockStatic(JavaPlugin.class); var bank = fixture.open()) {
            bukkit.when(Bukkit::getServer).thenReturn(paper);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(Bukkit::getGlobalRegionScheduler).thenReturn(scheduler);
            bukkit.when(Bukkit::getServicesManager).thenReturn(services);
            var pluginManager = mock(org.bukkit.plugin.PluginManager.class);
            var chests = mock(Plugin.class);
            when(chests.getName()).thenReturn("AetherChests");
            when(pluginManager.getPlugins()).thenReturn(new Plugin[]{chests, shop});
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            bukkit.when(() -> Bukkit.getPlayer(actor)).thenReturn(player);
            javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(ShopStub.class)).thenReturn(shop);
            javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(ShopStub.VaultFrame.class)).thenReturn(vault);
            var policies = new CallerPolicyResolver(config);
            var islands = new TargetIslandResolver(api, fixture::config);
            try (var proxy = new VaultProxyHost(api, bank, fixture::config, policies, islands)) {
                var captures = org.mockito.ArgumentCaptor.forClass(Economy.class);
                proxy.refresh();
                verify(services).register(eq(Economy.class), captures.capture(), eq(plugin), eq(ServicePriority.Highest));
                var economy = assertInstanceOf(ExternalShopBridge.class, captures.getValue());
                javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(economy.getClass())).thenReturn(vault);
                when(raw.getBalance(player)).thenReturn(5.0);
                when(api.spatial().hasIslandContext(actor)).thenReturn(false);
                javaPlugin.clearInvocations();
                assertEquals(5, ShopStub.balance(economy, player));
                assertSame(micro, ShopStub.withdraw(economy, player, 0.004));
                javaPlugin.verifyNoInteractions();
                when(api.spatial().hasIslandContext(actor)).thenReturn(true);

                assertTrue(ShopStub.deposit(economy, player, 4).transactionSuccess());
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                assertTrue(proxy.status().contains("ShopGUIPlus=1"));
                assertEquals("Essentials", economy.getName());
                when(raw.has(player, 9)).thenReturn(true);
                assertFalse(ShopStub.has(economy, player, 10));
                assertFalse(ShopStub.withdraw(economy, player, 10).transactionSuccess());
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                verify(raw, never()).withdrawPlayer(player, 9);

                fixture.configure("external-shop-bridge.expense.funding-policy", "TREASURY_ONLY");
                policies.reload(fixture.config());
                assertFalse(ShopStub.has(economy, player, 2));
                assertFalse(ShopStub.withdraw(economy, player, 2).transactionSuccess());
                verify(raw, never()).withdrawPlayer(player, 1);

                fixture.configure("external-shop-bridge.expense.funding-policy", "WALLET_FIRST");
                policies.reload(fixture.config());
                when(raw.has(player, 4)).thenReturn(true);
                when(raw.has(player, 5)).thenReturn(true);
                when(raw.withdrawPlayer(player, 5)).thenReturn(
                        new EconomyResponse(5, 0, EconomyResponse.ResponseType.SUCCESS, ""));
                assertTrue(ShopStub.has(economy, player, 5));
                assertTrue(ShopStub.withdraw(economy, player, 5).transactionSuccess());
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                verify(raw).withdrawPlayer(player, 5);
                fixture.configure("external-shop-bridge.expense.funding-policy", "TREASURY_FIRST");
                policies.reload(fixture.config());

                fixture.configure("external-shop-bridge.income.whitelist-plugins", List.of("AetherChests"));
                policies.reload(fixture.config());
                assertTrue(ShopStub.deposit(economy, player, 1).transactionSuccess());
                verify(raw).depositPlayer(player, 1);
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                fixture.configure("external-shop-bridge.income.whitelist-plugins", config.settings().externalShopBridge().income().whitelistPlugins());
                policies.reload(fixture.config());

                var registered = new RegisteredServiceProvider<Economy>(Economy.class, economy, ServicePriority.Highest, plugin);
                when(services.getRegistrations(Economy.class)).thenReturn(List.of(registered, registration));
                var bridge = new VaultEconomyBridge();
                assertTrue(bridge.init(null));
                assertTrue(economy.depositAt(player, 0.1, "sky", 1, 2, "QuickShop"));
                assertTrue(economy.depositAtAsync(player, 0.1, "sky", 1, 2, "quickshop").join());
                assertTrue(proxy.status().contains("quickshop=2") || proxy.status().contains("QuickShop=2"));
                var refund = ShopStub.withdrawRefundable(economy, player, 0.2);
                assertNotNull(refund);
                assertTrue(refund.getAsBoolean());
                assertFalse(refund.getAsBoolean());
                assertEquals(120, bank.cachedBalanceScaled(island.id()));
                when(raw.has(player, 1)).thenReturn(true);
                when(raw.withdrawPlayer(player, 1)).thenReturn(
                        new EconomyResponse(1, 4, EconomyResponse.ResponseType.SUCCESS, ""));
                var mixedRefund = ShopStub.withdrawRefundable(economy, player, 2.2);
                assertNotNull(mixedRefund);
                assertEquals(0, bank.cachedBalanceScaled(island.id()));
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
                runWalletImmediately.set(true);
                assertTrue(mixedRefund.getAsBoolean());
                assertFalse(mixedRefund.getAsBoolean());
                assertEquals(120, bank.cachedBalanceScaled(island.id()));
                verify(scheduler).run(eq(plugin), any());
                clearInvocations(scheduler);
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
                runWalletImmediately.set(false);
                assertTrue(ShopStub.withdraw(economy, player, 0.2).transactionSuccess());
                when(services.getRegistrations(Economy.class)).thenReturn(List.of(registration));

                assertSame(micro, ShopStub.deposit(economy, player, 0.004));
                assertSame(micro, ShopStub.withdraw(economy, player, 0.004));
                assertTrue(ShopStub.has(economy, player, 0.004));
                assertTrue(economy.depositAt(player, 0.004, "sky", 1, 2, "QuickShop"));
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                assertEquals("below-currency-precision", economy.bankDeposit("aethersky:" + island.id(), 0.004).errorMessage);
                fixture.configure("external-shop-bridge.sub-cent-policy", "ROUND_UP_MIN_CENT");
                assertTrue(economy.depositAt(player, 0.004, "sky", 1, 2, "QuickShop"));
                assertEquals(101, bank.cachedBalanceScaled(island.id()));
                assertEquals(0.01, ShopStub.deposit(economy, player, 0.004).amount);
                assertEquals(101, bank.cachedBalanceScaled(island.id()));
                verify(raw).depositPlayer(player, 0.01);
                assertSame(micro, ShopStub.withdraw(economy, player, 0.004));
                assertEquals(101, bank.cachedBalanceScaled(island.id()));
                assertTrue(ShopStub.has(economy, player, 0.004));
                assertTrue(ShopStub.withdraw(economy, player, 0.01).transactionSuccess());
                assertEquals(100, bank.cachedBalanceScaled(island.id()));
                fixture.configure("external-shop-bridge.sub-cent-policy", "REJECT");
                assertEquals("below-currency-precision", ShopStub.deposit(economy, player, 0.004).errorMessage);
                assertFalse(ShopStub.withdraw(economy, player, 0.004).transactionSuccess());
                assertFalse(ShopStub.has(economy, player, 0.004));
                assertFalse(economy.depositAt(player, 0.004, "sky", 1, 2, "QuickShop"));
                for (int i = 0; i < 1_000; i++) {
                    assertTrue(economy.depositAt(player, 0.01, "sky", 1, 2, "QuickShop"));
                }
                assertEquals(1_100, bank.cachedBalanceScaled(island.id()));

                fixture.configure("treasury.default-capacity", 11.00);
                fixture.configure("external-shop-bridge.income.on-bank-full", "REJECT_OVERFLOW");
                policies.reload(fixture.config());
                assertFalse(economy.depositAt(player, 0.5, "sky", 1, 2, "QuickShop"));
                assertEquals(1100, bank.cachedBalanceScaled(island.id()));
                verify(raw, never()).depositPlayer(player, 0.5);
                fixture.configure("external-shop-bridge.income.on-bank-full", "OVERFLOW_TO_PERSONAL");
                policies.reload(fixture.config());
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
                var pending = economy.depositAtAsync(player, 0.5, "sky", 1, 2, "QuickShop");
                assertFalse(pending.isDone());
                verify(raw, never()).depositPlayer(player, 0.5);
                bukkit.when(Bukkit::isGlobalTickThread).thenReturn(true);
                walletTasks.remove().run();
                assertTrue(pending.join());
                verify(raw).depositPlayer(player, 0.5);

                bukkit.when(Bukkit::isGlobalTickThread).thenReturn(false);
                var cancelled = economy.depositAtAsync(player, 0.6, "sky", 1, 2, "QuickShop");
                assertTrue(cancelled.cancel(false));
                walletTasks.remove().run();
                verify(raw, never()).depositPlayer(player, 0.6);

                clearInvocations(raw, scheduler);
                assertTrue(ShopStub.has(economy, player, 0.5));
                var debit = ShopStub.withdraw(economy, player, 0.5);
                assertTrue(debit.transactionSuccess());
                assertEquals(10.50, debit.balance);
                verifyNoInteractions(raw, scheduler);
                assertEquals(5, ShopStub.balance(economy, player));
                verify(raw).getBalance(player);

                when(providerPlugin.getName()).thenReturn("XConomy");
                proxy.refresh();
                assertTrue(ShopStub.deposit(economy, player, 1).transactionSuccess());
                when(raw.has(player, 0.25)).thenReturn(true);
                when(raw.withdrawPlayer(player, 0.25)).thenReturn(
                        new EconomyResponse(0.25, 4.75, EconomyResponse.ResponseType.SUCCESS, ""));
                assertTrue(ShopStub.withdraw(economy, player, 11).transactionSuccess());
                verify(raw).withdrawPlayer(player, 0.25);
                assertEquals(0, bank.cachedBalanceScaled(island.id()));
                verifyNoInteractions(scheduler);
                when(providerPlugin.getName()).thenReturn("Essentials");
                proxy.refresh();
                runWalletImmediately.set(true);
                assertTrue(ShopStub.deposit(economy, player, 1).transactionSuccess());
                assertEquals(25, bank.cachedBalanceScaled(island.id()));
                verify(scheduler).run(eq(plugin), any());
                runWalletImmediately.set(false);
                clearInvocations(scheduler);
                fixture.configure("external-shop-bridge.async-wallet-marshalling.sync-timeout-ms", 15);
                clearInvocations(raw);
                assertFalse(ShopStub.deposit(economy, player, 1).transactionSuccess());
                verify(scheduler).run(eq(plugin), any());
                walletTasks.remove().run();
                verifyNoInteractions(raw);

                when(api.isFolia()).thenReturn(true);
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
                clearInvocations(scheduler);
                assertTrue(ShopStub.deposit(economy, player, 1).transactionSuccess());
                verifyNoInteractions(scheduler);
                when(api.isFolia()).thenReturn(false);
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);

                fixture.configure("external-shop-bridge.expense.enabled", false);
                policies.reload(fixture.config());
                clearInvocations(raw);
                javaPlugin.clearInvocations();
                assertEquals(5, ShopStub.balance(economy, player));
                assertSame(micro, ShopStub.withdraw(economy, player, 0.004));
                javaPlugin.verifyNoInteractions();
                verifyNoInteractions(scheduler);
                fixture.configure("external-shop-bridge.async-wallet-marshalling.marshal-unrouted-async-writes", true);
                fixture.configure("external-shop-bridge.async-wallet-marshalling.sync-timeout-ms", 2_500);
                runWalletImmediately.set(true);
                assertSame(micro, ShopStub.withdraw(economy, player, 0.004));
                verify(scheduler).run(eq(plugin), any());
                when(plugin.isEnabled()).thenReturn(false);
                clearInvocations(scheduler, raw);
                assertTimeout(java.time.Duration.ofMillis(50), () ->
                        assertFalse(ShopStub.withdraw(economy, player, 0.004).transactionSuccess()));
                assertFalse(economy.depositAtAsync(player, 0.01, "sky", 1, 2, "QuickShop").join());
                verifyNoInteractions(scheduler, raw);
                when(plugin.isEnabled()).thenReturn(true);
                doThrow(new IllegalStateException("server is stopping")).when(scheduler).run(eq(plugin), any());
                assertTimeout(java.time.Duration.ofMillis(50), () ->
                        assertFalse(ShopStub.withdraw(economy, player, 0.004).transactionSuccess()));
                verifyNoInteractions(raw);

                var core = mock(com.aether.sky.api.economy.EconomyService.class);
                when(api.economy()).thenReturn(core);
                when(core.isVaultHookEnabled()).thenReturn(false);
                proxy.refresh();
                assertFalse(proxy.isRegistered());
                assertSame(micro, ShopStub.deposit(economy, player, 0.004));
                when(core.isVaultHookEnabled()).thenReturn(true);
                proxy.refresh();
                assertTrue(proxy.isRegistered());
            }
        }
    }

    @Test void auditsStalePendingAndReleasesOnlyItsReservation() throws Exception {
        var fixture = fixture(true);
        var island = fixture.island();
        var islandId = island.id();
        var actor = island.owner();
        var stale = UUID.randomUUID();
        var fresh = UUID.randomUUID();
        var orphan = UUID.randomUUID();
        UUID orphanKey = UUID.randomUUID();
        long now = System.currentTimeMillis();
        long old = now - fixture.config().stalePendingMillis() - 10_000;
        var context = mock(AddonContext.class);
        var logger = mock(net.kyori.adventure.text.logger.slf4j.ComponentLogger.class);
        when(context.logger()).thenReturn(logger);
        when(fixture.api().spatial().getIslandById(orphan)).thenReturn(Optional.of(island));
        try (var bank = fixture.open()) {
            assertTrue(bank.depositExact(island.id(), actor, 90, 100, TxSource.MANUAL_DEPOSIT, "").success());
            assertTrue(bank.depositExact(orphan, actor, 1, 100, TxSource.MANUAL_DEPOSIT, "").success());
            assertTrue(bank.withdrawAtomic(orphan, actor, 1, TxSource.MANUAL_WITHDRAW, "", "").success());
            when(fixture.api().spatial().getIslandById(orphan)).thenReturn(Optional.empty());
            try (var db = fixture.api().database().getConnection(); var statement = db.prepareStatement(
                    "INSERT INTO test_island_bank_pending (tx_key,island_id,amount,delta,actor_id,created_at,wallet_before_scaled) VALUES (?,?,?,?,?,?,?)")) {
                for (var row : List.of(new IslandBankServiceImpl.PendingTx(stale, island.id(), 8, 8, actor, old, 1234L),
                        new IslandBankServiceImpl.PendingTx(fresh, island.id(), 2, 2, actor, now, null),
                        new IslandBankServiceImpl.PendingTx(orphanKey, orphan, 1, 1, actor, old, null))) {
                    statement.setString(1, row.key().toString());
                    statement.setString(2, row.islandId().toString());
                    statement.setLong(3, row.reservedScaled());
                    statement.setLong(4, row.deltaScaled());
                    statement.setString(5, row.actor().toString());
                    statement.setLong(6, row.createdAtMs());
                    statement.setObject(7, row.walletBeforeScaled());
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            assertEquals(java.util.Set.of(stale, orphanKey),
                    bank.findStalePending(fixture.config().stalePendingMillis()).stream()
                            .map(IslandBankServiceImpl.PendingTx::key).collect(java.util.stream.Collectors.toSet()));
            assertEquals(1234L, bank.pending(stale).walletBeforeScaled());
            assertNull(bank.pending(fresh).walletBeforeScaled());
            new BankInterestAndUpkeepTask(context, bank, fixture::config).run();
            verify(logger).error(startsWith("Stale bank settlement:"), eq(stale), eq(islandId), eq(8L), eq(actor), eq(old));
            assertFalse(bank.depositExact(island.id(), actor, 8, 100, TxSource.MANUAL_DEPOSIT, "").success());
            assertFalse(bank.clearPending(fresh));
            assertTrue(bank.clearPending(stale));
            assertFalse(bank.clearPending(stale));
            assertEquals(90, bank.transactionBalanceScaled(island.id()));
            assertTrue(bank.depositExact(island.id(), actor, 8, 100, TxSource.MANUAL_DEPOSIT, "").success());
            assertFalse(bank.depositExact(island.id(), actor, 1, 100, TxSource.MANUAL_DEPOSIT, "").success());
            assertTrue(bank.clearPending(orphanKey));
            try (var db = fixture.api().database().getConnection();
                 var statement = db.prepareStatement("SELECT 1 FROM test_island_banks WHERE island_id=?")) {
                statement.setString(1, orphan.toString());
                try (var rows = statement.executeQuery()) {
                    assertFalse(rows.next());
                }
            }
        }
    }

    @Test void appliesInterestAndUpkeepOncePerIntervalAndCarriesUnpaidDebt() throws Exception {
        var fixture = fixture(false);
        var island = fixture.island();
        var id = island.id();
        try (var bank = fixture.open()) {
            assertTrue(bank.depositExact(id, null, 1000, 2000, TxSource.MANUAL_DEPOSIT, "test").success());
            bank.flush();
            assertEquals(0, bank.applyMaintenance(island, 1000, 1000, 2000, true, 500, 0.1, 0.02, 100, 40, true));
            assertEquals(1020, bank.cachedBalanceScaled(id));
            assertEquals(0, bank.applyMaintenance(island, 1500, 1000, 2000, true, 500, 0.1, 0.02, 100, 40, true));
            assertEquals(1020, bank.cachedBalanceScaled(id));
            assertEquals(80, bank.applyMaintenance(island, 2000, 1000, 2000, false, 500, 0.1, 0.02, 100, 1100, true));
            assertEquals(0, bank.cachedBalanceScaled(id));
            assertTrue(bank.depositExact(id, null, 100, 2000, TxSource.MANUAL_DEPOSIT, "test").success());
            bank.flush();
            assertEquals(0, bank.applyMaintenance(island, 3000, 1000, 2000, false, 500, 0.1, 0.02, 100, 0, true));
            assertEquals(20, bank.cachedBalanceScaled(id));
            var journal = bank.queryLedger(id, 1, 20).join();
            assertTrue(journal.stream().anyMatch(entry -> entry.source() == TxSource.INTEREST && entry.deltaScaled() == 60));
            assertTrue(journal.stream().anyMatch(entry -> entry.source() == TxSource.UPKEEP_TAX && entry.deltaScaled() == -80));
        }
    }

    @Test void maintenanceMarksRankingDirtyInvalidatesPlaceholdersAndClosePreservesHeldCredit() throws Exception {
        var fixture = fixture(false);
        var placeholders = mock(com.aether.sky.api.placeholder.PlaceholderRegistry.class);
        when(fixture.api().placeholders()).thenReturn(placeholders);
        var island = fixture.island();
        var id = island.id();
        var bank = fixture.open();
        assertTrue(bank.depositExact(id, null, 1000, 2000, TxSource.MANUAL_DEPOSIT, "test").success());
        bank.flush();
        bank.refreshRanking();
        assertEquals(1000L, bank.topBalancesSnapshot().getFirst().balanceScaled());
        clearInvocations(placeholders);

        assertEquals(0, bank.applyMaintenance(island, 1000, 1000, 2000, true, 500, 0.1, 0.02, 100, 40, true));
        bank.refreshRanking();
        assertEquals(1020L, bank.topBalancesSnapshot().getFirst().balanceScaled());
        verify(placeholders).invalidatePlayer(island.owner(), "bank");
        verify(placeholders).invalidateGlobal("bank");

        UUID txId = UUID.randomUUID();
        assertTrue(bank.reserveMachineCredit(id, txId, null, 50, 2000, false, "test").success());
        bank.close();
        assertTrue(bank.finishMachineCredit(id, txId, null, 50, 0, "test", "release"));
    }

    @Test void commandDistinguishesBusinessErrorsAndLocalizesARejectedSettlement() throws Exception {
        var fixture = fixture(false);
        fixture.configure("treasury.default-capacity", 10);
        fixture.configure("treasury.min-transaction", 1);
        var island = fixture.island();
        UUID id = island.id();
        UUID actor = island.owner();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(actor);
        when(player.hasPermission(SkyPermissions.PLAYER_BANK_USE)).thenReturn(true);
        when(island.permissions().hasPermission(actor, BankFlags.DEPOSIT)).thenReturn(true);
        when(island.permissions().hasPermission(actor, BankFlags.WITHDRAW)).thenReturn(true);
        var messages = com.aether.config.paper.MessageBundle.inMemory(java.util.Map.of(
                "bank.full", "full", "bank.wallet-empty", "wallet empty", "bank.bank-empty", "bank empty",
                "bank.below-minimum", "minimum <min>", "bank.exceeds-capacity", "capacity <remaining>",
                "bank.insufficient-wallet", "wallet needs <amount>", "bank.too-many-decimals", "too many decimals",
                "bank.error.wallet-transfer-failed", "wallet rejected"));
        var output = new java.util.ArrayList<String>();
        doAnswer(invocation -> {
            output.add(com.aether.text.SafeMiniMessage.plainText(invocation.getArgument(0)));
            return null;
        }).when(player).sendMessage(any(net.kyori.adventure.text.Component.class));
        var economy = mock(EconomyService.class);
        when(fixture.api().economy()).thenReturn(economy);
        when(economy.formatScaled(anyLong())).thenAnswer(call -> MoneyMath.decimal(call.getArgument(0)).toPlainString());
        var context = mock(AddonContext.class);
        when(context.api()).thenReturn(fixture.api());
        try (var bukkit = mockStatic(Bukkit.class); var bank = fixture.open()) {
            var commands = new BankCommands(context, bank, null, new TargetIslandResolver(fixture.api(), fixture::config),
                    null, messages, fixture::config);
            assertEquals(0, commands.transfer(player, island, "all", false));
            assertEquals("bank empty", output.getLast());
            assertEquals(0, commands.transfer(player, island, "all", true));
            assertEquals("wallet empty", output.getLast());
            assertEquals(0, commands.transfer(player, island, "0.99", true));
            assertEquals("minimum 1.00", output.getLast());
            assertEquals(0, commands.transfer(player, island, "1.000", true));
            assertEquals("too many decimals", output.getLast());
            assertEquals(0, commands.transfer(player, island, "11", true));
            assertEquals("capacity 10.00", output.getLast());
            assertEquals(0, commands.transfer(player, island, "2", true));
            assertEquals("wallet needs 2.00", output.getLast());
            verify(economy, never()).withdrawScaled(any(), anyLong());

            when(economy.hasScaled(actor, 200)).thenReturn(true);
            assertEquals(0, commands.transfer(player, island, "2", true));
            assertEquals("wallet rejected", output.getLast());
            assertEquals(0, bank.cachedBalanceScaled(id));
            assertTrue(bank.depositExact(id, actor, 1000, 1000, TxSource.ADMIN_ADJUST, "test").success());
            assertEquals(0, commands.transfer(player, island, "all", true));
            assertEquals("full", output.getLast());
        }
    }

    @Test void bankCommandResolvesBoundIslandAndUiGuardsNullableOrOfflineViewers() throws Exception {
        Fixture fixture = fixture(false);
        var api = fixture.api();
        Island preferred = fixture.island();
        Island other = island(UUID.randomUUID());
        UUID viewerId = preferred.owner();
        when(other.membership().isMember(viewerId)).thenReturn(true);
        when(preferred.gameModeId()).thenReturn("sky");
        when(other.gameModeId()).thenReturn("sky");
        when(api.spatial().getIslandsByMember(viewerId)).thenReturn(List.of(preferred, other));
        var meta = mock(PlayerMetaContainer.class);
        UUID preferredId = preferred.id();
        when(meta.get(TargetIslandResolver.PRIMARY)).thenReturn(Optional.of(preferredId.toString()));
        when(api.players().meta(viewerId)).thenReturn(meta);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(viewerId);
        when(player.hasPermission(SkyPermissions.PLAYER_BANK_USE)).thenReturn(true);
        var mode = mock(com.aether.sky.api.addon.GameModeAddon.class);
        when(mode.gameModeId()).thenReturn("sky");

        var context = mock(AddonContext.class);
        var ui = mock(com.aether.sky.addon.ui.api.UiMountService.class);
        var panel = mock(com.aether.sky.addon.ui.api.MenuExtensionRegistry.class);
        var services = com.aether.extension.ServiceRegistry.create();
        var addons = mock(com.aether.sky.api.addon.AddonManager.class);
        when(api.addons()).thenReturn(addons);
        var uiAddon = mock(com.aether.sky.api.addon.AetherAddon.class);
        when(addons.getAddon("as_ui")).thenReturn(Optional.of(uiAddon));
        when(api.services()).thenReturn(services);
        when(context.api()).thenReturn(api);
        when(context.dataFolder()).thenReturn(java.nio.file.Files.createTempDirectory(directory, "settings"));
        var messages = mock(com.aether.config.paper.MessageBundle.class);
        when(messages.defaultLocale()).thenReturn(java.util.Locale.ENGLISH);
        when(messages.render(java.util.Locale.ENGLISH, "bank.title"))
                .thenReturn(net.kyori.adventure.text.Component.text("Bank"));
        var action = mock(com.aether.sky.addon.ui.api.UiActionContext.class);
        when(action.viewer()).thenReturn(player);
        when(action.island()).thenReturn(preferred);
        var permissions = preferred.permissions();
        when(permissions.hasPermission(viewerId, BankFlags.LOG)).thenReturn(true);
        var delayed = new CompletableFuture<List<com.aether.sky.api.spi.IslandBankService.LedgerEntry>>();
        when(action.arg(0, "ALL")).thenReturn("ALL");
        when(player.isOnline()).thenReturn(true);
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(action).runOnViewer(any());
        try (var bank = spy(fixture.open())) {
            doReturn(delayed).when(bank).queryLedger(preferredId, 1, 100, IslandBankServiceImpl.LedgerFilter.ALL, viewerId);
            var commands = new BankCommands(context, bank, null, new TargetIslandResolver(api, fixture::config), null, messages, fixture::config);
            assertSame(preferred, commands.ownIsland(player, mode));
            commands.ensureUiMounted();
            services.register(com.aether.sky.addon.ui.api.UiMountService.class, ui, "as_ui", com.aether.extension.ServicePriority.NORMAL);
            services.register(com.aether.sky.addon.ui.api.MenuExtensionRegistry.class, panel, "as_ui", com.aether.extension.ServicePriority.NORMAL);
            commands.ensureUiMounted();
            commands.ensureUiMounted();
            var button = org.mockito.ArgumentCaptor.forClass(com.aether.sky.addon.ui.api.PanelButton.class);
            verify(panel).registerButton(eq("main"), button.capture());
            assertEquals(120, button.getValue().priority());
            assertNotNull(button.getValue().displaySupplier().apply(mock(com.aether.sky.addon.ui.api.UiSessionContext.class)));
            @SuppressWarnings("unchecked")
            var callback = (org.mockito.ArgumentCaptor<java.util.function.Consumer<com.aether.sky.addon.ui.api.UiActionContext>>)
                    (Object) org.mockito.ArgumentCaptor.forClass(java.util.function.Consumer.class);
            verify(ui).registerAction(eq("bank:open-ledger"), callback.capture());
            callback.getValue().accept(action);
            verify(bank).queryLedger(preferredId, 1, 100, IslandBankServiceImpl.LedgerFilter.ALL, viewerId);
            when(player.isOnline()).thenReturn(false);
            delayed.complete(List.of());
            verify(ui, never()).openMenu(eq("bank-ledger"), any(), anyMap(), anyMap());
        }
    }

    private static final class Fixture {
        private final AddonContext context;
        private final AetherSkyProvider api;
        private final Island island;
        private BankConfig config;

        Fixture(AddonContext context, AetherSkyProvider api, BankConfig config, Island island) {
            this.context = context;
            this.api = api;
            this.config = config;
            this.island = island;
        }

        AetherSkyProvider api() { return api; }
        BankConfig config() { return config; }
        Island island() { return island; }
        IslandBankServiceImpl open() throws SQLException { return new IslandBankServiceImpl(api, this::config); }

        void configure(String path, Object value) throws Exception {
            var yaml = new YamlConfiguration();
            var file = context.dataFolder().resolve("config.yml").toFile();
            yaml.load(file);
            yaml.set(path, value);
            yaml.save(file);
            config = BankConfig.load(context);
        }
    }

    private Fixture fixture(boolean distributed) throws Exception {
        var context = mock(AddonContext.class);
        when(context.dataFolder()).thenReturn(java.nio.file.Files.createTempDirectory(directory, "settings"));
        when(context.resources()).thenReturn(com.aether.config.core.ResourceProvider.fromClassLoader(getClass().getClassLoader()));
        var config = BankConfig.load(context);
        var api = mock(AetherSkyProvider.class);
        var sql = new Sqlite(directory.resolve("bank.db"));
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
        when(executors.io()).thenReturn(Runnable::run);
        when(spatial.getIslandById(island.id())).thenReturn(Optional.of(island));
        when(spatial.allActiveIslands()).thenReturn(List.of(island));
        when(sync.isDistributed()).thenReturn(distributed);
        when(players.meta(any())).thenReturn(PlayerMetaContainer.EMPTY);
        return new Fixture(context, api, config, island);
    }

    private static Island island(UUID owner) {
        UUID id = UUID.randomUUID();
        var island = mock(Island.class);
        var identity = mock(IslandIdentity.class);
        var membership = mock(IslandMembership.class);
        when(island.id()).thenReturn(id);
        when(island.owner()).thenReturn(owner);
        when(island.identity()).thenReturn(identity);
        when(island.membership()).thenReturn(membership);
        when(island.permissions()).thenReturn(mock(IslandPermissionView.class));
        when(identity.name()).thenReturn("Test Island");
        when(identity.createdAt()).thenReturn(Instant.EPOCH);
        return island;
    }

    private static final class Sqlite implements DatabaseService {
        private final Path file;
        private boolean migrated;

        Sqlite(Path file) { this.file = file; }

        @Override public boolean isSqlite() { return true; }
        @Override public String tablePrefix() { return "test_"; }
        @Override public Connection getConnection() throws SQLException {
            return DriverManager.getConnection("jdbc:sqlite:" + file);
        }

        @Override public synchronized int migrate(String namespace, List<SchemaMigrationStep> steps) throws SQLException {
            if (!migrated) {
                try (var connection = getConnection()) {
                    for (var step : steps) step.apply(connection, dialectKind(), tablePrefix());
                }
                migrated = true;
            }
            return 1;
        }

        @Override public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> action) {
            try (var connection = getConnection()) {
                return CompletableFuture.completedFuture(action.apply(connection));
            } catch (SQLException ex) {
                return CompletableFuture.failedFuture(ex);
            }
        }

        @Override public CompletableFuture<Void> executeAsync(SqlConsumer<Connection> action) {
            return queryAsync(connection -> {
                action.accept(connection);
                return null;
            });
        }
    }
}
