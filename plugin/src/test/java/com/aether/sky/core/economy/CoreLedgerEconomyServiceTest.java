package com.aether.sky.core.economy;

import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.AccountType;
import com.aether.economy.ledger.CurrencyId;
import com.aether.economy.ledger.CurrencyRegistry;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.ExpenseRequest;
import com.aether.economy.ledger.IslandRoutingPolicyProvider;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.ledger.LedgerWork;
import com.aether.economy.ledger.MacroSnapshot;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.RoutingPlan;
import com.aether.economy.ledger.TransferReceipt;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.EconomyService.ChargeRequest;
import com.aether.sky.api.economy.EconomyService.ChargeStatus;
import com.aether.sky.api.island.Island;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoreLedgerEconomyServiceTest {

    private static final class StubLedger implements EconomyLedgerService {
        final CurrencyId coins = new CurrencyId(0, "coins");
        final CurrencyRegistry registry = new CurrencyRegistry(List.of(new CurrencySpec(
                coins, "Coins", "$", 2, 0, Long.MAX_VALUE, true, true, 0, true, null)));
        final Map<AccountId, Long> balances = new ConcurrentHashMap<>();
        volatile IslandRoutingPolicyProvider policy;

        @Override public CurrencyRegistry currencies() { return registry; }
        @Override public long balanceMinor(AccountId account, CurrencyId currency) {
            return balances.getOrDefault(account, 0L);
        }
        private static boolean isSystem(AccountId id) {
            return id.type() == AccountType.SYSTEM_MINT || id.type() == AccountType.TAX_SINK;
        }
        @Override public TransferReceipt executeAtomic(MultiLegTransfer tx) {
            long sum = 0L;
            for (LedgerLeg leg : tx.legs()) {
                sum += leg.deltaMinor();
                if (!isSystem(leg.account())) {
                    long cur = balances.getOrDefault(leg.account(), 0L);
                    long next = cur + leg.deltaMinor();
                    if (leg.checkBalance() && next < 0L) {
                        return TransferReceipt.rejected(tx.txId(), EconomyError.INSUFFICIENT_FUNDS);
                    }
                    if (leg.deltaMinor() > 0L && leg.maxCapMinor() > 0L && next > leg.maxCapMinor()) {
                        return TransferReceipt.rejected(tx.txId(), EconomyError.CAPACITY);
                    }
                }
            }
            if (sum != 0L) return TransferReceipt.rejected(tx.txId(), EconomyError.UNBALANCED);
            long[] after = new long[tx.legs().size()];
            for (int i = 0; i < tx.legs().size(); i++) {
                LedgerLeg leg = tx.legs().get(i);
                if (!isSystem(leg.account())) {
                    long next = balances.merge(leg.account(), leg.deltaMinor(), Long::sum);
                    after[i] = next;
                }
            }
            return TransferReceipt.ok(tx.txId(), after);
        }
        @Override public CompletionStage<TransferReceipt> submit(MultiLegTransfer tx) {
            return CompletableFuture.completedFuture(executeAtomic(tx));
        }
        @Override public <T> CompletionStage<T> transact(LedgerWork<T> work) {
            return CompletableFuture.failedFuture(new UnsupportedOperationException());
        }
        @Override public void registerRoutingPolicy(@Nullable IslandRoutingPolicyProvider provider) { this.policy = provider; }
        @Override public @Nullable IslandRoutingPolicyProvider routingPolicy() { return policy; }
        @Override public MacroSnapshot macroSnapshot(CurrencyId currency) {
            return new MacroSnapshot(currency, 0, 0, 0, 0, Map.of());
        }
    }

    @Test
    void previewsChargesAndRefundsAtomicallyAcrossTreasuryAndWallet() {
        UUID actor = UUID.randomUUID();
        UUID islandId = UUID.randomUUID();
        var api = mock(AetherSkyProvider.class);
        var island = mock(Island.class);
        when(island.id()).thenReturn(islandId);
        when(island.owner()).thenReturn(actor);

        var ledger = new StubLedger();
        ledger.balances.put(AccountId.island(islandId), 6_000L);
        ledger.balances.put(AccountId.player(actor), 4_000L);

        // Simple treasury-first routing policy stub
        ledger.registerRoutingPolicy(new IslandRoutingPolicyProvider() {
            @Override
            public RoutingPlan planExpense(ExpenseRequest req, EconomyLedgerService l) {
                long bank = Math.min(l.balanceMinor(AccountId.island(islandId), req.currency()), req.amountMinor());
                long wallet = req.amountMinor() - bank;
                var legs = new java.util.ArrayList<LedgerLeg>();
                if (bank > 0) legs.add(new LedgerLeg(AccountId.island(islandId), req.currency(), -bank, true, Long.MAX_VALUE));
                if (wallet > 0) legs.add(new LedgerLeg(AccountId.player(req.ownerId()), req.currency(), -wallet, true, Long.MAX_VALUE));
                legs.add(new LedgerLeg(req.destination(), req.currency(), req.amountMinor(), false, Long.MAX_VALUE));
                return RoutingPlan.allow(bank > 0 ? islandId : null, -bank, -wallet, 0L, null, legs, null);
            }
            @Override
            public RoutingPlan planIncome(com.aether.economy.ledger.IncomeRequest req, EconomyLedgerService l) {
                return RoutingPlan.reject(EconomyError.ROUTING_REJECTED, null);
            }
            @Override
            public long spendableMinor(UUID playerId, @Nullable UUID id, CurrencyId currency, EconomyLedgerService l) {
                return l.balanceMinor(AccountId.player(playerId), currency) + l.balanceMinor(AccountId.island(islandId), currency);
            }
        });

        var serviceRef = new AtomicReference<EconomyLedgerService>(ledger);
        var config = mock(CoreConfig.class);
        when(config.effectiveEconomy()).thenReturn(CoreConfig.EconomySection.DEFAULTS);
        when(config.effectiveHooks()).thenReturn(new CoreConfig.HooksSection(true, true, true, true, true));

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            var eco = new CoreLedgerEconomyService(api, serviceRef::get, () -> config);

            assertFalse(eco.hasScaled(actor, 4_100));
            assertFalse(eco.withdrawScaled(actor, 4_100));

            var request = ChargeRequest.forAction("core:expand", island, actor, 100.0);
            assertTrue(eco.canAfford(request));
            assertEquals(6_000L, ledger.balanceMinor(AccountId.island(islandId), ledger.coins));
            assertEquals(4_000L, ledger.balanceMinor(AccountId.player(actor), ledger.coins));

            var result = eco.charge(request);
            assertEquals(ChargeStatus.CHARGED, result.status());
            assertEquals(6_000L, result.receipt().bankChargedScaled());
            assertEquals(4_000L, result.receipt().personalChargedScaled());
            assertEquals(0L, ledger.balanceMinor(AccountId.island(islandId), ledger.coins));
            assertEquals(0L, ledger.balanceMinor(AccountId.player(actor), ledger.coins));

            eco.refund(result.receipt(), "db-failed");
            assertEquals(6_000L, ledger.balanceMinor(AccountId.island(islandId), ledger.coins));
            assertEquals(4_000L, ledger.balanceMinor(AccountId.player(actor), ledger.coins));

            var bankOnly = eco.charge(ChargeRequest.forAction("core:expand", island, actor, 60.0));
            assertEquals(ChargeStatus.CHARGED, bankOnly.status());
            assertEquals(6_000L, bankOnly.receipt().bankChargedScaled());
            assertNull(bankOnly.receipt().personalPayerId());
            eco.refund(bankOnly.receipt(), "db-failed");
            assertEquals(6_000L, ledger.balanceMinor(AccountId.island(islandId), ledger.coins));

            var defaults = CoreConfig.EconomySection.DEFAULTS;
            when(config.effectiveEconomy()).thenReturn(new CoreConfig.EconomySection(true, defaults.defaultFundingPolicy(),
                    defaults.currencySymbol(), defaults.currencyPrecision(), true, defaults.costs()));
            assertEquals("$12.30", eco.formatScaled(1_230));

            serviceRef.set(null);
            assertEquals(ChargeStatus.ECONOMY_UNAVAILABLE,
                    eco.charge(ChargeRequest.forAction("core:create", null, actor, 100)).status());
        }
    }
}
