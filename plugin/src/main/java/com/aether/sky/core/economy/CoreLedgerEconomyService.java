package com.aether.sky.core.economy;

import com.aether.common.format.NumberFormatConfig;
import com.aether.common.format.NumberFormatter;
import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.ExpenseRequest;
import com.aether.economy.ledger.FundingPolicy;
import com.aether.economy.ledger.IslandRoutingPolicyProvider;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.MoneyMath128;
import com.aether.economy.MoneyMath128.Rounding;
import com.aether.economy.ledger.MultiLegTransfer;
import com.aether.economy.ledger.RoutedTransferReceipt;
import com.aether.economy.ledger.RoutingPlan;
import com.aether.economy.ledger.TxChannel;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

import static com.aether.sky.api.economy.EconomyService.ChargeStatus.*;

/**
 * Pure ABI-v3 {@link EconomyService} backed directly by {@link EconomyLedgerService}.
 * Zero {@code BigDecimal} allocations on hot paths; island + wallet expenses execute in a single
 * atomic multi-leg transfer via {@link EconomyLedgerService#routeExpense(ExpenseRequest)}.
 */
public final class CoreLedgerEconomyService implements EconomyService {
    private static final int SKY_SCALE = 2;

    private final AetherSkyProvider api;
    private final Supplier<EconomyLedgerService> ledgerSupplier;
    private final Supplier<CoreConfig> config;

    private record LocalCurrencyFormat(int precision, NumberFormatter formatter) {}
    private volatile LocalCurrencyFormat currencyFormat;

    public CoreLedgerEconomyService(AetherSkyProvider api, Supplier<EconomyLedgerService> ledgerSupplier,
                                    Supplier<CoreConfig> config) {
        this.api = api;
        this.ledgerSupplier = ledgerSupplier;
        this.config = config;
    }

    @Override
    public boolean isAvailable() {
        return config.get().effectiveEconomy().enabled() && ledgerSupplier.get() != null;
    }

    @Override
    public boolean isFailClosed() {
        return config.get().effectiveHooks().economyFailClosed();
    }

    @Override
    public String providerName() {
        return ledgerSupplier.get() != null ? "AetherEconomy" : "NONE";
    }

    @Override
    public boolean isVaultHookEnabled() {
        return ledgerSupplier.get() != null;
    }

    @Override
    public ChargeResult preview(ChargeRequest request) {
        CoreConfig.EconomySection settings = config.get().effectiveEconomy();
        long amountScaled = request.amountScaled();
        if (!settings.enabled() || amountScaled <= 0L || request.adminBypass() || bypasses(request)) {
            return new ChargeResult(FREE, null, "");
        }
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) {
            return isFailClosed() ? rejected(ECONOMY_UNAVAILABLE, amountScaled) : new ChargeResult(FREE, null, "");
        }
        CurrencySpec currency = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, currency.scale());
        if (amountMinor <= 0L) {
            return new ChargeResult(FREE, null, "");
        }
        ExpenseRequest expense = buildExpenseRequest(request, settings, currency, amountMinor);
        if (expense == null) {
            return isFailClosed() ? rejected(ECONOMY_UNAVAILABLE, amountScaled) : new ChargeResult(FREE, null, "");
        }
        IslandRoutingPolicyProvider policy = ledger.routingPolicy();
        if (policy != null) {
            RoutingPlan plan = policy.planExpense(expense, ledger);
            if (!plan.allowed()) {
                return rejected(mapError(plan.error()), amountScaled);
            }
            long bankMinor = -plan.treasuryDeltaMinor();
            long walletMinor = -plan.walletDeltaMinor();
            if (bankMinor > 0L && plan.islandId() != null
                    && ledger.balanceMinor(AccountId.island(plan.islandId()), currency.id()) < bankMinor) {
                return rejected(INSUFFICIENT_FUNDS, amountScaled);
            }
            if (walletMinor > 0L
                    && ledger.balanceMinor(AccountId.player(expense.ownerId()), currency.id()) < walletMinor) {
                return rejected(INSUFFICIENT_FUNDS, amountScaled);
            }
            long bankScaled = toScaled(bankMinor, currency.scale());
            long walletScaled = toScaled(walletMinor, currency.scale());
            return new ChargeResult(CHARGED, new ChargeReceipt(
                    request.reasonCode(), plan.islandId(), expense.actorId(),
                    bankScaled, walletScaled > 0L ? expense.ownerId() : null, walletScaled
            ), formatScaled(amountScaled));
        }
        if (expense.fundingPolicy() == FundingPolicy.TREASURY_ONLY) {
            return rejected(isFailClosed() ? ECONOMY_UNAVAILABLE : INSUFFICIENT_FUNDS, amountScaled);
        }
        if (ledger.balanceMinor(AccountId.player(expense.ownerId()), currency.id()) < amountMinor) {
            return rejected(INSUFFICIENT_FUNDS, amountScaled);
        }
        return new ChargeResult(CHARGED, new ChargeReceipt(
                request.reasonCode(), null, expense.actorId(),
                0L, expense.ownerId(), amountScaled
        ), formatScaled(amountScaled));
    }

    @Override
    public ChargeResult charge(ChargeRequest request) {
        CoreConfig.EconomySection settings = config.get().effectiveEconomy();
        long amountScaled = request.amountScaled();
        if (!settings.enabled() || amountScaled <= 0L || request.adminBypass() || bypasses(request)) {
            return new ChargeResult(FREE, null, "");
        }
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) {
            return isFailClosed() ? rejected(ECONOMY_UNAVAILABLE, amountScaled) : new ChargeResult(FREE, null, "");
        }
        CurrencySpec currency = ledger.currencies().primary();
        long amountMinor = toMinor(amountScaled, currency.scale());
        if (amountMinor <= 0L) {
            return new ChargeResult(FREE, null, "");
        }
        ExpenseRequest expense = buildExpenseRequest(request, settings, currency, amountMinor);
        if (expense == null) {
            return isFailClosed() ? rejected(ECONOMY_UNAVAILABLE, amountScaled) : new ChargeResult(FREE, null, "");
        }
        RoutedTransferReceipt routed = ledger.routeExpense(expense);
        if (!routed.success()) {
            return rejected(mapError(routed.error()), amountScaled);
        }
        long bankScaled = toScaled(-routed.treasuryDeltaMinor(), currency.scale());
        long walletScaled = toScaled(-routed.walletDeltaMinor(), currency.scale());
        return new ChargeResult(CHARGED, new ChargeReceipt(
                request.reasonCode(), routed.islandId(), expense.actorId(),
                bankScaled, walletScaled > 0L ? expense.ownerId() : null, walletScaled
        ), formatScaled(amountScaled));
    }

    @Override
    public void refund(@Nullable ChargeReceipt receipt, String reason) {
        if (receipt == null || !receipt.hasCharge()) {
            return;
        }
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null) {
            api.plugin().getLogger().severe("Economy refund unavailable (" + reason + "): " + receipt);
            return;
        }
        CurrencySpec currency = ledger.currencies().primary();
        long bankMinor = receipt.bankChargedScaled() > 0L && receipt.islandId() != null
                ? toMinor(receipt.bankChargedScaled(), currency.scale()) : 0L;
        long walletMinor = receipt.personalChargedScaled() > 0L && receipt.personalPayerId() != null
                ? toMinor(receipt.personalChargedScaled(), currency.scale()) : 0L;
        long totalMinor = MoneyMath.addClamped(bankMinor, walletMinor);
        if (totalMinor <= 0L) {
            return;
        }
        List<LedgerLeg> legs = new ArrayList<>(3);
        legs.add(new LedgerLeg(AccountId.systemMint("sky_refund"), currency.id(), -totalMinor, false, Long.MAX_VALUE));
        if (bankMinor > 0L) {
            legs.add(new LedgerLeg(AccountId.island(receipt.islandId()), currency.id(), bankMinor, false, Long.MAX_VALUE));
        }
        if (walletMinor > 0L) {
            legs.add(new LedgerLeg(AccountId.player(receipt.personalPayerId()), currency.id(), walletMinor, false, Long.MAX_VALUE));
        }
        var transfer = new MultiLegTransfer(
                UUID.randomUUID(), TxChannel.REFUND, "AetherSky", receipt.actorId(),
                legs, false, reason
        );
        var res = ledger.executeAtomic(transfer);
        if (!res.success()) {
            api.plugin().getLogger().severe("Economy refund failed (" + reason + "): " + receipt + " / " + res.error());
        }
    }

    @Override
    public long balanceScaled(UUID player) {
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null || player == null) {
            return 0L;
        }
        CurrencySpec currency = ledger.currencies().primary();
        long minor = ledger.balanceMinor(AccountId.player(player), currency.id());
        return toScaled(minor, currency.scale());
    }

    @Override
    public boolean hasScaled(UUID player, long amountScaled) {
        return amountScaled >= 0L && balanceScaled(player) >= amountScaled;
    }

    @Override
    public boolean withdrawScaled(UUID player, long amountScaled) {
        return changeWallet(player, amountScaled, false);
    }

    @Override
    public boolean depositScaled(UUID player, long amountScaled) {
        return changeWallet(player, amountScaled, true);
    }

    private boolean changeWallet(UUID player, long amountScaled, boolean credit) {
        if (amountScaled <= 0L) {
            return amountScaled == 0L;
        }
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (ledger == null || player == null) {
            return false;
        }
        CurrencySpec currency = ledger.currencies().primary();
        long minor = toMinor(amountScaled, currency.scale());
        if (minor <= 0L) {
            return false;
        }
        long delta = credit ? minor : -minor;
        var transfer = new MultiLegTransfer(
                UUID.randomUUID(),
                credit ? TxChannel.REFUND : TxChannel.ISLAND_ACTION,
                "AetherSky",
                player,
                List.of(
                        new LedgerLeg(AccountId.player(player), currency.id(), delta, !credit, currency.maxBalanceMinor()),
                        new LedgerLeg(credit ? AccountId.systemMint("sky_wallet") : AccountId.taxSink("sky_wallet"),
                                currency.id(), -delta, false, Long.MAX_VALUE)
                ),
                false,
                "sky_wallet"
        );
        return ledger.executeAtomic(transfer).success();
    }

    @Override
    public String formatScaled(long amountScaled) {
        CoreConfig.EconomySection settings = config.get().effectiveEconomy();
        EconomyLedgerService ledger = ledgerSupplier.get();
        if (settings.useVaultFormat() && ledger != null) {
            CurrencySpec primary = ledger.currencies().primary();
            return primary.symbol() + MoneyMath128.formatMinor(amountScaled, SKY_SCALE);
        }
        LocalCurrencyFormat cached = currencyFormat;
        if (cached == null || cached.precision() != settings.currencyPrecision()) {
            cached = new LocalCurrencyFormat(settings.currencyPrecision(), NumberFormatter.of(new NumberFormatConfig(
                    Locale.ROOT, false, settings.currencyPrecision(), RoundingMode.HALF_EVEN,
                    1_000L, NumberFormatConfig.DEFAULT_WESTERN_SUFFIXES, "", true, ""
            )));
            currencyFormat = cached;
        }
        return settings.currencySymbol() + cached.formatter().formatMinor(amountScaled, SKY_SCALE);
    }

    private @Nullable ExpenseRequest buildExpenseRequest(
            ChargeRequest request,
            CoreConfig.EconomySection settings,
            CurrencySpec currency,
            long amountMinor
    ) {
        var island = request.island();
        UUID owner = island != null ? island.owner() : request.fallbackOwnerId();
        UUID actor = request.actorId() != null ? request.actorId() : owner;
        UUID payer = actor != null ? actor : owner;
        if (payer == null) {
            return null;
        }
        FundingPolicy policy = request.fundingPolicyOverride() != null
                ? request.fundingPolicyOverride()
                : settings.defaultFundingPolicy();
        TxChannel channel = resolveChannel(request.reasonCode());
        return new ExpenseRequest(
                UUID.randomUUID(),
                channel,
                "AetherSky",
                currency.id(),
                payer,
                actor,
                island != null ? island.id() : null,
                null,
                amountMinor,
                policy,
                true,
                AccountId.taxSink(channel.name().toLowerCase(Locale.ROOT)),
                false,
                request.reasonCode()
        );
    }

    private static TxChannel resolveChannel(String reasonCode) {
        if (reasonCode == null) return TxChannel.ISLAND_ACTION;
        String lower = reasonCode.toLowerCase(Locale.ROOT);
        if (lower.contains("upgrade")) return TxChannel.ISLAND_UPGRADE;
        if (lower.contains("warp")) return TxChannel.ISLAND_WARP;
        return TxChannel.ISLAND_ACTION;
    }

    private static ChargeStatus mapError(@Nullable EconomyError error) {
        if (error == null) return FAILED;
        return switch (error) {
            case NO_PERMISSION -> BANK_NO_PERMISSION;
            case INSUFFICIENT_FUNDS, DAILY_BUDGET_EXCEEDED -> INSUFFICIENT_FUNDS;
            case UNKNOWN_CURRENCY, ISLAND_CURRENCY_DISABLED -> ECONOMY_UNAVAILABLE;
            default -> FAILED;
        };
    }

    private boolean bypasses(ChargeRequest request) {
        if (!request.checkActorBypassPerm() || request.actorId() == null || Bukkit.getServer() == null) {
            return false;
        }
        var player = Bukkit.getPlayer(request.actorId());
        return player != null && (player.hasPermission(SkyPermissions.BYPASS_COST)
                || request.extraBypassPermission() != null && player.hasPermission(request.extraBypassPermission()));
    }

    private ChargeResult rejected(ChargeStatus status, long amountScaled) {
        return new ChargeResult(status, null, formatScaled(amountScaled));
    }

    private static long toMinor(long amountScaled, int targetScale) {
        return MoneyMath128.scaleShift(amountScaled, SKY_SCALE, targetScale, Rounding.HALF_UP);
    }

    private static long toScaled(long amountMinor, int sourceScale) {
        return MoneyMath128.scaleShift(amountMinor, sourceScale, SKY_SCALE, Rounding.FLOOR);
    }
}
