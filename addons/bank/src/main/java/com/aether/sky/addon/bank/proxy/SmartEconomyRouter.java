package com.aether.sky.addon.bank.proxy;

import com.aether.sky.addon.bank.BankFlags;
import com.aether.sky.addon.bank.IslandBankServiceImpl;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.spi.IslandBankService.BankTxResult;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.BooleanSupplier;

public final class SmartEconomyRouter {
    record Withdrawal(BankTxResult result, @Nullable BooleanSupplier refund) {}

    private final AetherSkyProvider api;
    private final IslandBankServiceImpl bank;
    private final TargetIslandResolver islands;

    public SmartEconomyRouter(AetherSkyProvider api, IslandBankServiceImpl bank, TargetIslandResolver islands) {
        this.api = api;
        this.bank = bank;
        this.islands = islands;
    }

    @Nullable Island target(UUID player, boolean online, @Nullable UUID anchor, CallerPolicyResolver.Rule rule, boolean income) {
        if (!bank.isAvailable()) return null;
        Island island = islands.resolve(player, online, anchor, rule);
        if (island == null || !island.permissions().getSetting(BankFlags.ROUTING)
                || !island.permissions().getSetting(income ? BankFlags.INCOME : BankFlags.EXPENSE)) return null;
        boolean coop = !TargetIslandResolver.member(island, player);
        if (income ? coop && !island.permissions().hasPermission(player, BankFlags.DEPOSIT)
                : (coop || rule.requireSpend()) && !island.permissions().hasPermission(player, BankFlags.SHOP)) return null;
        return island;
    }

    BankTxResult splitDeposit(Island island, UUID actor, long amount, long share, long cap, CallerPolicyResolver.Rule rule,
                              String caller, TxSource source, Economy raw, OfflinePlayer player, String name, String world) {
        return bank.depositSplit(island.id(), actor, share, cap, source, caller,
                candidate -> (!rule.rejectOverflow() || candidate.overflowScaled() == 0)
                        && (candidate.deltaScaled() == amount || walletTransaction(
                                raw, player, name, world, true, amount - candidate.deltaScaled())));
    }

    Withdrawal splitWithdrawal(Island island, UUID actor, long amount, CallerPolicyResolver.PaymentMode mode,
                               String caller, Economy raw, OfflinePlayer player, String name, String world,
                               boolean refundable) {
        long bankBalance;
        try {
            bankBalance = bank.transactionBalanceScaled(island.id());
        } catch (IllegalStateException ex) {
            api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not read bank balance", ex);
            return new Withdrawal(new BankTxResult(false, 0, 0, 0, "storage-error"), null);
        }
        long bankPart = mode == CallerPolicyResolver.PaymentMode.PERSONAL_FIRST_THEN_BANK
                ? amount - Math.min(amount, scaledBalance(raw, player, name, world))
                : Math.min(amount, bankBalance);
        if (bankPart > bankBalance) return new Withdrawal(new BankTxResult(false, 0, bankBalance, 0, "insufficient-funds"), null);
        long personal = amount - bankPart;
        BankTxResult debit;
        if (bankPart > 0) {
            debit = personal == 0 ? bank.withdrawAtomic(island.id(), actor, bankPart, TxSource.VAULT_PROXY_EXPENSE, caller, "")
                    : bank.withdrawSplit(island.id(), actor, bankPart, TxSource.VAULT_PROXY_EXPENSE, caller,
                            candidate -> walletTransaction(raw, player, name, world, false, personal));
        } else {
            boolean paid = personal == 0 || walletTransaction(raw, player, name, world, false, personal);
            debit = new BankTxResult(paid, 0, bankBalance, 0, paid ? null : "wallet-withdrawal-failed");
        }
        return new Withdrawal(debit, debit.success() && refundable
                ? () -> refund(island, actor, bankPart, caller, raw, player, name, world, personal) : null);
    }

    boolean refund(Island island, UUID actor, long bankPart, String caller, Economy raw, OfflinePlayer player,
                   String name, String world, long personal) {
        boolean bankRefund = bankPart == 0 || bank.depositExact(island.id(), actor, bankPart, Long.MAX_VALUE, TxSource.REFUND, caller).success();
        boolean walletRefund = personal == 0 || walletTransaction(raw, player, name, world, true, personal);
        return bankRefund && walletRefund;
    }

    private boolean walletTransaction(Economy raw, OfflinePlayer player, String name, String world, boolean deposit, long amount) {
        try {
            EconomyResponse response = rawTransfer(raw, player, name, world, deposit, MoneyMath.fromScaled(amount));
            return response != null && response.transactionSuccess();
        } catch (RuntimeException ex) {
            api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Wallet transaction failed", ex);
            return false;
        }
    }

    static double rawBalance(Economy raw, OfflinePlayer player, String name, String world) {
        if (player != null) return world == null ? raw.getBalance(player) : raw.getBalance(player, world);
        return world == null ? raw.getBalance(name) : raw.getBalance(name, world);
    }

    static long scaledBalance(Economy raw, OfflinePlayer player, String name, String world) {
        double value = rawBalance(raw, player, name, world);
        return Double.isNaN(value) || value < 0 ? 0 : MoneyMath.toScaled(value);
    }

    static boolean rawHas(Economy raw, OfflinePlayer player, String name, String world, double amount) {
        if (player != null) return world == null ? raw.has(player, amount) : raw.has(player, world, amount);
        return world == null ? raw.has(name, amount) : raw.has(name, world, amount);
    }

    static EconomyResponse rawTransfer(Economy raw, OfflinePlayer player, String name, String world, boolean deposit, double amount) {
        if (player != null) {
            if (world == null) return deposit ? raw.depositPlayer(player, amount) : raw.withdrawPlayer(player, amount);
            return deposit ? raw.depositPlayer(player, world, amount) : raw.withdrawPlayer(player, world, amount);
        }
        if (world == null) return deposit ? raw.depositPlayer(name, amount) : raw.withdrawPlayer(name, amount);
        return deposit ? raw.depositPlayer(name, world, amount) : raw.withdrawPlayer(name, world, amount);
    }
}
