package com.aether.sky.core.economy;

import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.runtime.PaperRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.spi.IslandBankService;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

import static com.aether.sky.api.economy.EconomyService.ChargeStatus.*;

public final class CoreVaultEconomyService implements EconomyService {
    private final AetherSkyProvider api;
    private final VaultEconomyBridge vault;
    private final Supplier<CoreConfig> config;
    private final AetherScheduler scheduler;

    public CoreVaultEconomyService(AetherSkyProvider api, VaultEconomyBridge vault,
                                   Supplier<CoreConfig> config, AetherScheduler scheduler) {
        this.api = api;
        this.vault = vault;
        this.config = config;
        this.scheduler = scheduler;
    }

    @Override public boolean isAvailable() {
        return config.get().effectiveEconomy().enabled() && (walletAvailable() || api.bank().isAvailable());
    }

    @Override public boolean isFailClosed() { return config.get().effectiveHooks().economyFailClosed(); }

    @Override public String providerName() { return walletAvailable() ? vault.providerPluginName() : "NONE"; }

    @Override public boolean isVaultHookEnabled() { return config.get().effectiveHooks().vaultEconomyEnabled(); }

    private boolean walletAvailable() {
        return isVaultHookEnabled() && vault.isAvailable();
    }

    @Override public ChargeResult preview(ChargeRequest request) {
        return plan(request, api.bank(), false);
    }

    private ChargeResult plan(ChargeRequest request, IslandBankService bank, boolean transaction) {
        CoreConfig.EconomySection settings = config.get().effectiveEconomy();
        long amount = request.amountScaled();
        if (!settings.enabled() || amount <= 0 || request.adminBypass() || bypasses(request, settings)) {
            return new ChargeResult(FREE, null, "");
        }
        ChargeTarget target = request.targetOverride() != null ? request.targetOverride() : settings.defaultChargeTarget();
        var island = request.island();
        UUID owner = island != null ? island.owner() : request.fallbackOwnerId();
        UUID actor = request.actorId() != null ? request.actorId() : owner;
        UUID payer = target == ChargeTarget.OWNER || target == ChargeTarget.BANK_FIRST_THEN_OWNER ? owner : actor;
        boolean wantsBank = target != ChargeTarget.ACTOR && target != ChargeTarget.OWNER;
        boolean bankAvailable = wantsBank && bank.isAvailable() && island != null;
        boolean canUseBank = bankAvailable && actor != null && api.permissions()
                .getPermission("as_bank:bank-spend-island")
                .filter(permission -> island.permissions().hasPermission(actor, permission)).isPresent();
        boolean wallet = walletAvailable() && payer != null;
        if (target == ChargeTarget.BANK_ONLY && !bankAvailable && isFailClosed()) {
            return rejected(ECONOMY_UNAVAILABLE, amount);
        }
        if (target == ChargeTarget.BANK_ONLY && bankAvailable && !canUseBank) {
            return rejected(BANK_NO_PERMISSION, amount);
        }
        if (!wallet && !canUseBank) {
            if (bankAvailable) return rejected(BANK_NO_PERMISSION, amount);
            return isFailClosed() ? rejected(ECONOMY_UNAVAILABLE, amount) : new ChargeResult(FREE, null, "");
        }
        long bankBalance;
        try {
            bankBalance = !canUseBank ? 0 : transaction ? bank.transactionBalanceScaled(island.id()) : bank.cachedBalanceScaled(island.id());
        } catch (IllegalStateException ex) {
            api.plugin().getLogger().log(java.util.logging.Level.WARNING, "Could not price bank charge", ex);
            return rejected(FAILED, amount);
        }
        long bankPart = switch (target) {
            case BANK_ONLY -> bankAvailable ? amount : 0;
            case BANK_FIRST_THEN_ACTOR, BANK_FIRST_THEN_OWNER -> Math.min(bankBalance, amount);
            case PERSONAL_FIRST_THEN_BANK -> Math.min(bankBalance, amount - Math.min(amount, wallet ? balanceScaled(payer) : 0));
            default -> 0;
        };
        long personalPart = amount - bankPart;
        if (bankPart > bankBalance) return rejected(INSUFFICIENT_FUNDS, amount);
        if (personalPart > 0 && (!wallet || !hasScaled(payer, personalPart))) {
            if (bankAvailable && !canUseBank) return rejected(BANK_NO_PERMISSION, amount);
            return rejected(!wallet && target != ChargeTarget.BANK_ONLY && isFailClosed()
                    ? ECONOMY_UNAVAILABLE : INSUFFICIENT_FUNDS, amount);
        }
        return new ChargeResult(CHARGED, new ChargeReceipt(request.reasonCode(),
                island == null ? null : island.id(), actor, bankPart, personalPart == 0 ? null : payer, personalPart), formatScaled(amount));
    }

    private boolean bypasses(ChargeRequest request, CoreConfig.EconomySection settings) {
        if (!request.checkActorBypassPerm() || request.actorId() == null || Bukkit.getServer() == null) return false;
        var player = Bukkit.getPlayer(request.actorId());
        return player != null && (player.hasPermission(settings.bypassPermission())
                || request.extraBypassPermission() != null && player.hasPermission(request.extraBypassPermission()));
    }

    @Override public ChargeResult charge(ChargeRequest request) {
        IslandBankService bank = api.bank();
        ChargeResult planned = plan(request, bank, true);
        ChargeReceipt receipt = planned.receipt();
        if (receipt == null) return planned;
        if (receipt.bankChargedScaled() > 0) {
            TxSource source = request.reasonCode().startsWith("core:")
                    ? TxSource.ISLAND_CORE_ACTION : TxSource.ISLAND_ADDON_ACTION;
            var debit = bank.withdrawAtomic(receipt.islandId(), request.actorId(), receipt.bankChargedScaled(),
                    source, "AetherSky", receipt.reasonCode());
            if (!debit.success()) {
                return rejected("insufficient-funds".equals(debit.errorCode()) ? INSUFFICIENT_FUNDS : FAILED,
                        receipt.totalScaled());
            }
        }
        if (receipt.personalChargedScaled() > 0 && !withdrawScaled(receipt.personalPayerId(), receipt.personalChargedScaled())) {
            refundBank(bank, receipt, "wallet-withdrawal-failed");
            return rejected(walletAvailable() ? FAILED : ECONOMY_UNAVAILABLE, receipt.totalScaled());
        }
        return planned;
    }

    @Override public void refund(@Nullable ChargeReceipt receipt, String reason) {
        if (receipt == null || !receipt.hasCharge()) return;
        refundBank(api.bank(), receipt, reason);
        if (receipt.personalChargedScaled() == 0) return;
        Runnable refund = () -> {
            if (!vault.deposit(Bukkit.getOfflinePlayer(receipt.personalPayerId()), MoneyMath.fromScaled(receipt.personalChargedScaled()))) {
                api.plugin().getLogger().severe("Personal refund failed (" + reason + "): " + receipt);
            }
        };
        if (PaperRuntime.isCurrentThreadAsync()) scheduler.runGlobal(refund);
        else refund.run();
    }

    private void refundBank(IslandBankService bank, ChargeReceipt receipt, String reason) {
        if (receipt.bankChargedScaled() == 0) return;
        var result = bank.depositAtomic(receipt.islandId(), receipt.actorId(), receipt.bankChargedScaled(),
                TxSource.REFUND, "AetherSky", reason, Long.MAX_VALUE);
        if (!result.success() || result.overflowScaled() != 0) {
            api.plugin().getLogger().severe("Bank refund failed (" + reason + "): " + receipt + " / " + result);
        }
    }

    private ChargeResult rejected(ChargeStatus status, long amount) {
        return new ChargeResult(status, null, formatScaled(amount));
    }

    @Override public long balanceScaled(UUID player) {
        if (!walletAvailable()) return 0;
        double balance = vault.getBalance(Bukkit.getOfflinePlayer(player));
        return !Double.isFinite(balance) || balance < 0 ? 0 : MoneyMath.toScaled(balance);
    }

    @Override public boolean hasScaled(UUID player, long amount) {
        if (amount <= 0) return amount == 0;
        if (!walletAvailable()) return false;
        OfflinePlayer owner = Bukkit.getOfflinePlayer(player);
        double required = MoneyMath.fromScaled(amount);
        return coversDebit(owner, required) && vault.has(owner, required);
    }

    @Override public boolean withdrawScaled(UUID player, long amount) {
        if (amount <= 0) return amount == 0;
        if (!walletAvailable()) return false;
        OfflinePlayer owner = Bukkit.getOfflinePlayer(player);
        double required = MoneyMath.fromScaled(amount);
        return coversDebit(owner, required) && vault.withdraw(owner, required);
    }

    private boolean coversDebit(OfflinePlayer player, double required) {
        double balance = vault.getBalance(player);
        return Double.isFinite(balance) && balance >= required;
    }

    @Override public boolean depositScaled(UUID player, long amount) {
        return amount == 0 || walletAvailable() && vault.deposit(Bukkit.getOfflinePlayer(player), MoneyMath.fromScaled(amount));
    }

    private record LocalCurrencyFormat(String symbol, String pattern, DecimalFormat format) {}

    private final ThreadLocal<LocalCurrencyFormat> currencyFormat = new ThreadLocal<>();

    @Override public String formatScaled(long amount) {
        var settings = config.get().effectiveEconomy();
        if (settings.useVaultFormat() && walletAvailable()) return vault.format(MoneyMath.fromScaled(amount));
        try {
            var cached = currencyFormat.get();
            if (cached == null || !cached.pattern().equals(settings.numberFormat())
                    || !cached.symbol().equals(settings.currencySymbol())) {
                cached = new LocalCurrencyFormat(settings.currencySymbol(), settings.numberFormat(),
                        new DecimalFormat(settings.numberFormat(), DecimalFormatSymbols.getInstance(Locale.ROOT)));
                currencyFormat.set(cached);
            }
            return cached.symbol() + cached.format().format(MoneyMath.decimal(amount));
        } catch (IllegalArgumentException ex) {
            return MoneyMath.decimal(amount).toPlainString();
        }
    }
}
