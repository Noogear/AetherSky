package com.aether.sky.core.economy;

import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.EconomyService.ChargeRequest;
import com.aether.sky.api.economy.EconomyService.ChargeStatus;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandPermissionView;
import com.aether.sky.api.permission.PermissionRegistry;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandBankService.BankTxResult;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoreVaultEconomyServiceTest {
    @Test
    void previewsAndRefundsBothPartsAndSchedulesWalletRefundFromAnAsyncThread() {
        UUID actor = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var owner = mock(OfflinePlayer.class);
        var api = mock(AetherSkyProvider.class);
        var bank = mock(IslandBankService.class);
        var registry = mock(PermissionRegistry.class);
        var permissions = mock(IslandPermissionView.class);
        var island = mock(Island.class);
        var vault = mock(VaultEconomyBridge.class);
        var scheduler = mock(AetherScheduler.class);
        var config = mock(CoreConfig.class);
        var server = mock(Server.class);
        AtomicLong treasury = new AtomicLong(6_000);
        AtomicLong wallet = new AtomicLong(4_000);

        when(api.bank()).thenReturn(bank);
        when(api.permissions()).thenReturn(registry);
        when(config.effectiveEconomy()).thenReturn(CoreConfig.EconomySection.DEFAULTS);
        when(config.effectiveHooks()).thenReturn(new CoreConfig.HooksSection(true, true, 500, true, true, true));
        when(island.id()).thenReturn(id);
        when(island.owner()).thenReturn(actor);
        when(island.permissions()).thenReturn(permissions);
        var group = FlagGroup.of(new NamespacedKey("as_bank", "bank"), "as_bank:group.bank", 65);
        var spend = IslandPermission.of(new NamespacedKey("as_bank", "bank-spend-island"), group, false, false);
        when(registry.getPermission("as_bank:bank-spend-island")).thenReturn(Optional.of(spend));
        when(permissions.hasPermission(actor, spend)).thenReturn(true);

        when(bank.isAvailable()).thenReturn(true);
        when(bank.cachedBalanceScaled(id)).thenAnswer(call -> treasury.get());
        when(bank.transactionBalanceScaled(id)).thenAnswer(call -> treasury.get());
        when(bank.withdrawAtomic(id, actor, 6_000, TxSource.ISLAND_CORE_ACTION, "AetherSky", "core:expand"))
                .thenAnswer(call -> new BankTxResult(true, -6_000, treasury.addAndGet(-6_000), 0, null));
        when(bank.depositAtomic(id, actor, 6_000, TxSource.REFUND, "AetherSky", "db-failed", Long.MAX_VALUE))
                .thenAnswer(call -> new BankTxResult(true, 6_000, treasury.addAndGet(6_000), 0, null));
        when(vault.isAvailable()).thenReturn(true);
        when(vault.getBalance(owner)).thenAnswer(call -> wallet.get() / 100.0);
        when(vault.has(owner, 40)).thenAnswer(call -> wallet.get() >= 4_000);
        when(vault.withdraw(owner, 40)).thenAnswer(call -> wallet.compareAndSet(4_000, 0));
        when(vault.deposit(owner, 40)).thenAnswer(call -> wallet.compareAndSet(0, 4_000));

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(() -> Bukkit.getOfflinePlayer(actor)).thenReturn(owner);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            var eco = new CoreVaultEconomyService(api, vault, () -> config, scheduler);
            when(vault.has(owner, 41)).thenReturn(true);
            when(vault.withdraw(owner, 41)).thenReturn(true);
            assertFalse(eco.hasScaled(actor, 4_100));
            assertFalse(eco.withdrawScaled(actor, 4_100));
            verify(vault, never()).withdraw(owner, 41);
            var request = ChargeRequest.forAction("core:expand", island, actor, 100.0);
            assertTrue(eco.canAfford(request));
            assertEquals(6_000, treasury.get());
            assertEquals(4_000, wallet.get());
            var result = eco.charge(request);
            assertEquals(ChargeStatus.CHARGED, result.status());
            assertEquals(6_000, result.receipt().bankChargedScaled());
            assertEquals(4_000, result.receipt().personalChargedScaled());
            assertEquals(0, treasury.get() + wallet.get());

            eco.refund(result.receipt(), "db-failed");
            assertEquals(6_000, treasury.get());
            assertEquals(0, wallet.get());
            var scheduled = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runGlobal(scheduled.capture());
            scheduled.getValue().run();
            assertEquals(4_000, wallet.get());
            UUID otherOwner = UUID.randomUUID();
            when(island.owner()).thenReturn(otherOwner);
            var bankOnly = eco.charge(ChargeRequest.forAction("core:expand", island, actor, 60.0));
            assertEquals(ChargeStatus.CHARGED, bankOnly.status());
            assertEquals(actor, bankOnly.receipt().actorId());
            assertNull(bankOnly.receipt().personalPayerId());
            eco.refund(bankOnly.receipt(), "db-failed");
            verify(bank, times(2)).depositAtomic(id, actor, 6_000, TxSource.REFUND, "AetherSky", "db-failed", Long.MAX_VALUE);
            verify(scheduler, times(1)).runGlobal(any());

            var defaults = CoreConfig.EconomySection.DEFAULTS;
            when(config.effectiveEconomy()).thenReturn(new CoreConfig.EconomySection(true, defaults.defaultChargeTarget(),
                    defaults.bypassPermission(), defaults.currencySymbol(), defaults.numberFormat(), true, defaults.costs()));
            when(vault.format(12.3)).thenReturn("12.3 coins");
            assertEquals("12.3 coins", eco.formatScaled(1_230));
            when(vault.isAvailable()).thenReturn(false);
            assertEquals(ChargeStatus.ECONOMY_UNAVAILABLE,
                    eco.charge(ChargeRequest.forAction("core:create", null, actor, 100)).status());
        }
    }
}
