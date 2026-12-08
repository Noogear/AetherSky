package com.aether.sky.addon.bank;

import com.aether.economy.ledger.AccountId;
import com.aether.economy.ledger.AnchorLocation;
import com.aether.economy.ledger.CurrencyId;
import com.aether.economy.ledger.CurrencySpec;
import com.aether.economy.ledger.EconomyError;
import com.aether.economy.ledger.EconomyLedgerService;
import com.aether.economy.ledger.ExpenseRequest;
import com.aether.economy.ledger.FundingPolicy;
import com.aether.economy.ledger.IncomeRequest;
import com.aether.economy.ledger.IslandRoutingPolicyProvider;
import com.aether.economy.ledger.LedgerLeg;
import com.aether.economy.MoneyMath128;
import com.aether.economy.MoneyMath128.Rounding;
import com.aether.economy.ledger.RoutingPlan;
import com.aether.economy.ledger.TxChannel;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Native {@link IslandRoutingPolicyProvider} powering AetherEconomy multi-leg routing for
 * AetherSky, AetherShop, AetherChests, and AetherMinions — zero Vault proxy overhead.
 */
final class SkyIslandRoutingPolicyProvider implements IslandRoutingPolicyProvider {
    private static final int SKY_SCALE = 2;

    private final AetherSkyProvider api;
    private final IslandBankServiceImpl bank;
    private final @Nullable BankGovernanceAndUpgrades governance;
    private final BankPlayerMode modes;
    private final Supplier<BankConfig> config;

    SkyIslandRoutingPolicyProvider(
            AetherSkyProvider api,
            IslandBankServiceImpl bank,
            @Nullable BankGovernanceAndUpgrades governance,
            BankPlayerMode modes,
            Supplier<BankConfig> config
    ) {
        this.api = Objects.requireNonNull(api, "api");
        this.bank = Objects.requireNonNull(bank, "bank");
        this.governance = governance;
        this.modes = Objects.requireNonNull(modes, "modes");
        this.config = Objects.requireNonNull(config, "config");
    }

    @Override
    public RoutingPlan planExpense(ExpenseRequest req, EconomyLedgerService ledger) {
        CurrencySpec spec = ledger.currencies().require(req.currency());
        BankConfig cfg = config.get();
        UUID ownerId = req.ownerId();
        UUID actorId = req.actorId() != null ? req.actorId() : ownerId;
        long amount = req.amountMinor();

        boolean bankAllowed = bank.isAvailable() && spec.islandBankAllowed();
        Island island = bankAllowed ? resolveIsland(req.explicitIslandId(), req.anchor(), ownerId, cfg) : null;
        boolean routingEnabled = island != null
                && island.permissions().getSetting(BankFlags.ROUTING)
                && island.permissions().getSetting(BankFlags.EXPENSE);

        FundingPolicy effectivePolicy = req.fundingPolicy();
        if (effectivePolicy != FundingPolicy.TREASURY_ONLY
                && modes.mode(actorId) == BankPlayerMode.Mode.PERSONAL) {
            effectivePolicy = FundingPolicy.WALLET_ONLY;
        }

        IslandPermission permFlag = expensePermission(req.channel());
        boolean canUseBank = routingEnabled && hasBankAccess(island, actorId, permFlag);
        long islandBal = island != null ? Math.max(0L, ledger.balanceMinor(AccountId.island(island.id()), req.currency())) : 0L;
        long islandCap = island != null ? toMinorCap(bank.capacityScaled(island), spec.scale(), spec.maxBalanceMinor()) : 0L;
        long budgetLimitMinor = Long.MAX_VALUE;
        if (canUseBank && req.enforceDailyBudget() && governance != null) {
            long remScaled = governance.remainingDailyBudget(island, actorId, false);
            if (remScaled >= 0L) {
                budgetLimitMinor = MoneyMath128.scaleShift(remScaled, SKY_SCALE, spec.scale(), Rounding.FLOOR);
            }
        }

        long treasuryPart;
        long walletPart;
        switch (effectivePolicy) {
            case WALLET_ONLY -> {
                treasuryPart = 0L;
                walletPart = amount;
            }
            case TREASURY_ONLY -> {
                if (!bankAllowed || island == null || !routingEnabled) {
                    return RoutingPlan.reject(EconomyError.INSUFFICIENT_FUNDS, island != null ? island.id() : req.explicitIslandId());
                }
                if (!canUseBank) {
                    return RoutingPlan.reject(EconomyError.NO_PERMISSION, island.id());
                }
                if (amount > budgetLimitMinor) {
                    return RoutingPlan.reject(EconomyError.DAILY_BUDGET_EXCEEDED, island.id());
                }
                if (amount > islandBal) {
                    return RoutingPlan.reject(EconomyError.INSUFFICIENT_FUNDS, island.id());
                }
                treasuryPart = amount;
                walletPart = 0L;
            }
            case TREASURY_FIRST -> {
                if (canUseBank) {
                    long spendableTreasury = Math.min(islandBal, budgetLimitMinor);
                    treasuryPart = Math.min(spendableTreasury, amount);
                    walletPart = amount - treasuryPart;
                } else {
                    treasuryPart = 0L;
                    walletPart = amount;
                }
            }
            case WALLET_FIRST -> {
                long walletBal = Math.max(0L, ledger.balanceMinor(AccountId.player(ownerId), req.currency()));
                walletPart = Math.min(walletBal, amount);
                long remainder = amount - walletPart;
                if (remainder > 0L) {
                    if (!canUseBank) {
                        return RoutingPlan.reject(
                                routingEnabled ? EconomyError.NO_PERMISSION : EconomyError.INSUFFICIENT_FUNDS,
                                island != null ? island.id() : null);
                    }
                    if (remainder > budgetLimitMinor) {
                        return RoutingPlan.reject(EconomyError.DAILY_BUDGET_EXCEEDED, island.id());
                    }
                    if (remainder > islandBal) {
                        return RoutingPlan.reject(EconomyError.INSUFFICIENT_FUNDS, island.id());
                    }
                    treasuryPart = remainder;
                } else {
                    treasuryPart = 0L;
                }
            }
            default -> {
                treasuryPart = 0L;
                walletPart = amount;
            }
        }

        List<LedgerLeg> legs = new ArrayList<>(3);
        if (treasuryPart > 0L) {
            legs.add(new LedgerLeg(AccountId.island(island.id()), req.currency(), -treasuryPart, true, islandCap));
        }
        if (walletPart > 0L) {
            legs.add(new LedgerLeg(AccountId.player(ownerId), req.currency(), -walletPart, true, spec.maxBalanceMinor()));
        }
        legs.add(new LedgerLeg(req.destination(), req.currency(), amount, false, Long.MAX_VALUE));

        final Island finalIsland = island;
        final long finalTreasury = treasuryPart;
        Runnable onCommitted = (finalIsland != null && finalTreasury > 0L) ? () -> {
            long scaled = MoneyMath128.scaleShift(finalTreasury, spec.scale(), SKY_SCALE, Rounding.HALF_UP);
            if (req.enforceDailyBudget() && governance != null && scaled > 0L) {
                governance.tryConsumeDailyBudget(finalIsland, actorId, scaled, false);
            }
            long newBalScaled = bank.cachedBalanceScaled(finalIsland.id());
            bank.recordRoutedLedgerEntry(
                    finalIsland.id(), actorId, -scaled, newBalScaled,
                    expenseTxSource(req.channel()), req.sourcePlugin(),
                    req.note() != null ? req.note() : "", true
            );
        } : null;

        return RoutingPlan.allow(
                finalIsland != null && finalTreasury > 0L ? finalIsland.id() : null,
                -finalTreasury, -walletPart, 0L, null, legs, onCommitted
        );
    }

    @Override
    public RoutingPlan planIncome(IncomeRequest req, EconomyLedgerService ledger) {
        CurrencySpec spec = ledger.currencies().require(req.currency());
        BankConfig cfg = config.get();
        UUID ownerId = req.ownerId();
        UUID actorId = req.actorId() != null ? req.actorId() : ownerId;
        long amount = req.amountMinor();

        boolean bankAllowed = bank.isAvailable() && spec.islandBankAllowed();
        Island island = bankAllowed ? resolveIsland(req.explicitIslandId(), req.anchor(), ownerId, cfg) : null;
        if (island == null
                || !island.permissions().getSetting(BankFlags.ROUTING)
                || !island.permissions().getSetting(BankFlags.INCOME)) {
            return directPlayerIncome(req, spec);
        }

        boolean isMachine = req.channel() == TxChannel.SELL_CHEST || req.channel() == TxChannel.MINION_AUTO;
        long islandBal = Math.max(0L, ledger.balanceMinor(AccountId.island(island.id()), req.currency()));
        long islandCap = toMinorCap(bank.capacityScaled(island), spec.scale(), spec.maxBalanceMinor());
        long islandSpace = islandCap == Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, islandCap - islandBal);

        // Tenant machine rent split (non-member operating machine on host island)
        if (isMachine && !BankPlayerMode.member(island, ownerId)) {
            BankConfig.TenantRent rentCfg = cfg.settings().machines().tenantRent();
            double rentRate = island.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1.0);
            if (rentCfg.enabled()
                    && rentRate >= rentCfg.minRate() && rentRate <= rentCfg.maxRate()
                    && island.permissions().hasPermission(ownerId, BankFlags.TENANT_MACHINE)) {
                long desiredRent = Math.clamp(Math.round(amount * rentRate), 0L, amount);
                if (desiredRent > islandSpace && cfg.machineOverflow() == BankConfig.MachineOverflow.REJECT_OVERFLOW) {
                    return RoutingPlan.reject(EconomyError.CAPACITY, island.id());
                }
                long actualRent = Math.min(desiredRent, islandSpace);
                long ownerPart = amount - actualRent;
                List<LedgerLeg> legs = new ArrayList<>(3);
                legs.add(new LedgerLeg(req.source(), req.currency(), -amount, false, Long.MAX_VALUE));
                if (actualRent > 0L) {
                    legs.add(new LedgerLeg(AccountId.island(island.id()), req.currency(), actualRent, false, islandCap));
                }
                if (ownerPart > 0L) {
                    legs.add(new LedgerLeg(AccountId.player(ownerId), req.currency(), ownerPart, false, spec.maxBalanceMinor()));
                }
                Runnable onCommitted = actualRent > 0L ? () -> {
                    long scaled = MoneyMath128.scaleShift(actualRent, spec.scale(), SKY_SCALE, Rounding.HALF_UP);
                    bank.recordRoutedLedgerEntry(
                            island.id(), actorId, scaled, bank.cachedBalanceScaled(island.id()),
                            TxSource.TENANT_RENT, req.sourcePlugin(),
                            req.note() != null ? req.note() : "", false
                    );
                } : null;
                return RoutingPlan.allow(island.id(), 0L, ownerPart, actualRent, island.id(), legs, onCommitted);
            }
            return directPlayerIncome(req, spec);
        }

        // Member / owner income split
        if (!isMachine
                && modes.mode(ownerId) == BankPlayerMode.Mode.PERSONAL
                && cfg.settings().governance().allowPlayerPersonalBypass()) {
            return directPlayerIncome(req, spec);
        }

        double taxRate = cfg.taxRate(island);
        long desiredTreasury = taxRate <= 0.0 ? 0L : taxRate >= 1.0 ? amount : Math.clamp(Math.round(amount * taxRate), 0L, amount);
        if (desiredTreasury > islandSpace && isMachine && cfg.machineOverflow() == BankConfig.MachineOverflow.REJECT_OVERFLOW) {
            return RoutingPlan.reject(EconomyError.CAPACITY, island.id());
        }
        long treasuryPart = Math.min(desiredTreasury, islandSpace);
        long walletPart = amount - treasuryPart;
        if (treasuryPart <= 0L) {
            return directPlayerIncome(req, spec);
        }

        List<LedgerLeg> legs = new ArrayList<>(3);
        legs.add(new LedgerLeg(req.source(), req.currency(), -amount, false, Long.MAX_VALUE));
        legs.add(new LedgerLeg(AccountId.island(island.id()), req.currency(), treasuryPart, false, islandCap));
        if (walletPart > 0L) {
            legs.add(new LedgerLeg(AccountId.player(ownerId), req.currency(), walletPart, false, spec.maxBalanceMinor()));
        }
        TxSource txSource = isMachine ? TxSource.ECOSYSTEM_DIRECT : TxSource.SHOP_INCOME;
        Runnable onCommitted = () -> {
            long scaled = MoneyMath128.scaleShift(treasuryPart, spec.scale(), SKY_SCALE, Rounding.HALF_UP);
            bank.recordRoutedLedgerEntry(
                    island.id(), actorId, scaled, bank.cachedBalanceScaled(island.id()),
                    txSource, req.sourcePlugin(), req.note() != null ? req.note() : "", false
            );
        };
        return RoutingPlan.allow(island.id(), treasuryPart, walletPart, 0L, null, legs, onCommitted);
    }

    @Override
    public long spendableMinor(UUID playerId, @Nullable UUID islandId, CurrencyId currency, EconomyLedgerService ledger) {
        long wallet = Math.max(0L, ledger.balanceMinor(AccountId.player(playerId), currency));
        CurrencySpec spec = ledger.currencies().require(currency);
        if (!bank.isAvailable() || !spec.islandBankAllowed() || modes.mode(playerId) == BankPlayerMode.Mode.PERSONAL) {
            return wallet;
        }
        Island island = resolveIsland(islandId, null, playerId, config.get());
        if (island == null
                || !island.permissions().getSetting(BankFlags.ROUTING)
                || !island.permissions().getSetting(BankFlags.EXPENSE)
                || !hasBankAccess(island, playerId, BankFlags.SHOP)) {
            return wallet;
        }
        long treasury = Math.max(0L, ledger.balanceMinor(AccountId.island(island.id()), currency));
        if (governance != null) {
            long remScaled = governance.remainingDailyBudget(island, playerId, false);
            if (remScaled >= 0L) {
                treasury = Math.min(treasury, MoneyMath128.scaleShift(remScaled, SKY_SCALE, spec.scale(), Rounding.FLOOR));
            }
        }
        return MoneyMath.addClamped(wallet, treasury);
    }

    private RoutingPlan directPlayerIncome(IncomeRequest req, CurrencySpec spec) {
        List<LedgerLeg> legs = List.of(
                new LedgerLeg(req.source(), req.currency(), -req.amountMinor(), false, Long.MAX_VALUE),
                new LedgerLeg(AccountId.player(req.ownerId()), req.currency(), req.amountMinor(), false, spec.maxBalanceMinor())
        );
        return RoutingPlan.allow(null, 0L, req.amountMinor(), 0L, null, legs, null);
    }

    private @Nullable Island resolveIsland(@Nullable UUID explicitIslandId, @Nullable AnchorLocation anchor,
                                           UUID playerId, BankConfig cfg) {
        if (explicitIslandId != null) {
            return api.spatial().getIslandById(explicitIslandId).orElse(null);
        }
        if (anchor != null) {
            if (cfg.isFreeWorld(anchor.world())) {
                return null;
            }
            return api.spatial().getIslandAt(anchor.world(), anchor.x(), anchor.z()).orElse(null);
        }
        var current = api.spatial().getCurrentIslandOf(playerId);
        if (current.isPresent()) {
            Island isl = current.get();
            if (BankPlayerMode.member(isl, playerId) || isl.membership().isActiveCoop(playerId)) {
                return isl;
            }
        }
        return api.spatial().getIslandByMember(playerId).orElse(null);
    }

    private static boolean hasBankAccess(Island island, UUID actorId, IslandPermission permission) {
        if (island.membership().isBanned(actorId)) {
            return false;
        }
        boolean memberOrCoop = BankPlayerMode.member(island, actorId)
                || (island.membership().isActiveCoop(actorId) && island.permissions().getSetting(BankFlags.COOP));
        return memberOrCoop && island.permissions().hasPermission(actorId, permission);
    }

    private static IslandPermission expensePermission(TxChannel channel) {
        return switch (channel) {
            case ISLAND_ACTION, ISLAND_UPGRADE, ISLAND_WARP -> BankFlags.ISLAND;
            case MANUAL_GUI, QUICK_SELL, SELL_BASKET, PLAYER_SHOP, AUCTION_BIN, AUCTION_BID, BUY_ORDER, BLACK_MARKET, MINION_UPGRADE -> BankFlags.SHOP;
            default -> BankFlags.USE;
        };
    }

    private static TxSource expenseTxSource(TxChannel channel) {
        return switch (channel) {
            case ISLAND_UPGRADE -> TxSource.ISLAND_UPGRADE;
            case ISLAND_WARP -> TxSource.ISLAND_ADDON_ACTION;
            case ISLAND_ACTION -> TxSource.ISLAND_CORE_ACTION;
            case MANUAL_GUI, QUICK_SELL, SELL_BASKET, PLAYER_SHOP, AUCTION_BIN, AUCTION_BID, BUY_ORDER, BLACK_MARKET -> TxSource.SHOP_EXPENSE;
            default -> TxSource.ISLAND_ADDON_ACTION;
        };
    }

    private static long toMinorCap(long capScaled, int targetScale, long currencyMaxMinor) {
        if (capScaled == Long.MAX_VALUE) {
            return currencyMaxMinor;
        }
        long shifted = MoneyMath128.scaleShift(capScaled, SKY_SCALE, targetScale, Rounding.FLOOR);
        return Math.min(shifted, currencyMaxMinor);
    }
}
