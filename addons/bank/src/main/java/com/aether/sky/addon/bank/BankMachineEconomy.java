package com.aether.sky.addon.bank;

import com.aether.economy.AetherEconomySPI;
import com.aether.sky.addon.bank.proxy.GlobalWalletCalls;
import com.aether.sky.addon.bank.proxy.TargetIslandResolver;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.island.Island;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import com.aether.sky.api.spi.IslandBankService.TxSource;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

final class BankMachineEconomy implements AetherEconomySPI, AutoCloseable {
    private static final long RETRY_RETENTION_MS = 60_000;

    private record Route(Island treasury, Island host, double rentRate) {
        UUID treasuryId() { return treasury == null ? null : treasury.id(); }
        UUID hostId() { return host == null ? null : host.id(); }
    }

    private static final class Deposit {
        final TxContext context;
        final long amount;
        double treasuryRate;
        double rentRate;
        final CompletableFuture<ReservationResult> reservation = new CompletableFuture<>();
        final AtomicReference<CompletableFuture<TxReceipt>> settlement = new AtomicReference<>();

        Deposit(TxContext context, long amount) {
            this.context = context;
            this.amount = amount;
        }
    }

    private final AetherSkyProvider api;
    private final EconomyService wallet;
    private final IslandBankServiceImpl bank;
    private final Supplier<BankConfig> config;
    private final GlobalWalletCalls walletCalls;
    private final ConcurrentHashMap<UUID, Deposit> deposits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<DebitHandle>> debits = new ConcurrentHashMap<>();
    private volatile boolean closed;

    BankMachineEconomy(AetherSkyProvider api, EconomyService wallet, IslandBankServiceImpl bank, Supplier<BankConfig> config) {
        this.api = api;
        this.wallet = wallet;
        this.bank = bank;
        this.config = config;
        this.walletCalls = new GlobalWalletCalls(api.plugin());
    }

    @Override
    public CompletableFuture<ReservationResult> reserveDeposit(TxContext context, long amount, Duration lease) {
        if (closed || amount <= 0 || context.anchor() == null || context.category() != TxCategory.MACHINE_SALE) {
            return CompletableFuture.completedFuture(rejected("invalid-machine-deposit"));
        }
        long leaseMs = Math.clamp(lease.toMillis(), 1, 30_000);
        Deposit deposit = new Deposit(context, amount);
        Deposit existing = deposits.putIfAbsent(context.txId(), deposit);
        if (existing != null) {
            return existing.context.equals(context) && existing.amount == amount ? existing.reservation
                    : CompletableFuture.completedFuture(rejected("duplicate-transaction"));
        }
        CompletableFuture.supplyAsync(() -> reserve(deposit, leaseMs), api.executors().io())
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        report("Failed to reserve machine deposit", context.txId(), failure);
                        deposit.reservation.complete(rejected("bank-storage-error"));
                    } else {
                        deposit.reservation.complete(result);
                        if (result.ok()) {
                            CompletableFuture.delayedExecutor(leaseMs, TimeUnit.MILLISECONDS).execute(() ->
                                    cancelReservation(result.token(), "lease-expired"));
                        }
                    }
                    CompletableFuture.delayedExecutor(leaseMs + RETRY_RETENTION_MS, TimeUnit.MILLISECONDS)
                            .execute(() -> deposits.remove(context.txId(), deposit));
                });
        return deposit.reservation;
    }

    private ReservationResult reserve(Deposit deposit, long leaseMs) {
        TxContext context = deposit.context;
        if (closed) return rejected("economy-unavailable");
        Route route = route(context);
        if (route == null) return rejected("machine-no-access");
        long rent = MoneyMath.multiplyRate(deposit.amount, route.rentRate());
        long held = 0;
        boolean rentReserved = false;
        try {
            if (rent > 0) {
                var host = route.host();
                var result = bank.reserveMachineCredit(host.id(), rentId(context.txId()), context.ownerId(), rent,
                        bank.capacityScaled(host), true, context.sourcePlugin());
                if (!result.success()) return rejectedAt(result.errorCode(), host.id());
                rentReserved = true;
            }
            var island = route.treasury();
            deposit.rentRate = route.rentRate();
            deposit.treasuryRate = island == null ? 0 : config.get().taxRate(island);
            long tax = MoneyMath.multiplyRate(deposit.amount - rent, deposit.treasuryRate);
            if (tax > 0) {
                boolean reject = config.get().machineOverflow() == BankConfig.MachineOverflow.REJECT_OVERFLOW;
                var result = bank.reserveMachineCredit(island.id(), context.txId(), context.ownerId(), tax,
                        bank.capacityScaled(island), reject, context.sourcePlugin());
                if (!result.success()) {
                    releaseRent(context, route.hostId(), rent);
                    return rejectedAt(result.errorCode(), island.id());
                }
                held = result.deltaScaled();
            }
            long wallet = deposit.amount - held - rent;
            var allocation = new SplitAllocation(route.treasuryId(), held, wallet > 0 ? context.ownerId() : null,
                    wallet, tax - held, route.hostId(), rent);
            return new ReservationResult(new ReservationToken(context.txId(), deposit.amount,
                    System.currentTimeMillis() + leaseMs), null, allocation);
        } catch (SQLException ex) {
            try {
                if (rentReserved) releaseRent(context, route.hostId(), rent);
            } catch (SQLException releaseFailure) {
                ex.addSuppressed(releaseFailure);
            }
            report("Could not reserve treasury capacity", context.txId(), ex);
            return rejected("bank-storage-error");
        }
    }

    private void releaseRent(TxContext context, UUID host, long rent) throws SQLException {
        if (rent > 0) bank.finishMachineCredit(host, rentId(context.txId()), context.ownerId(), rent,
                0, context.sourcePlugin(), context.note(), TxSource.TENANT_RENT);
    }

    private static UUID rentId(UUID sale) {
        return UUID.nameUUIDFromBytes((sale + ":rent").getBytes(StandardCharsets.UTF_8));
    }

    private Route route(TxContext context) {
        var anchor = context.anchor();
        var owner = context.ownerId();
        Island island = api.spatial().getIslandAt(anchor.world(), anchor.x(), anchor.z()).orElse(null);
        if (island == null) {
            return !api.worlds().isIslandWorld(anchor.world()) && config.get().isFreeWorld(anchor.world())
                    ? new Route(null, null, 0) : null;
        }
        if (island.membership().isBanned(owner)
                || context.explicitIslandId() != null && !island.id().equals(context.explicitIslandId())) return null;
        if (TargetIslandResolver.member(island, owner) || island.permissions().hasPermission(owner, BankFlags.MACHINE_OPERATE)) {
            return new Route(island, null, 0);
        }
        var rent = config.get().settings().machines().tenantRent();
        if (!rent.enabled() || !island.permissions().hasPermission(owner, BankFlags.TENANT_MACHINE)) return null;
        double rate = island.meta().get(BankFlags.TENANT_RENT_RATE).orElse(-1d);
        if (rate < rent.minRate() || rate > rent.maxRate()) return null;
        var home = api.spatial().getIslandByMember(owner, island.gameModeId())
                .filter(other -> !other.id().equals(island.id()) && TargetIslandResolver.member(other, owner)).orElse(null);
        return new Route(home, island, rate);
    }

    @Override
    public CompletableFuture<TxReceipt> commitDeposit(ReservationToken token, long actualAmount) {
        if (actualAmount <= 0 || actualAmount > token.reservedScaled()) return failed(token, "invalid-amount");
        return resolve(token, actualAmount, "reservation-expired");
    }

    @Override
    public CompletableFuture<Void> cancelReservation(ReservationToken token, String reason) {
        return resolve(token, 0, reason).thenApply(ignored -> null);
    }

    private CompletableFuture<TxReceipt> resolve(ReservationToken token, long actualAmount, String reason) {
        Deposit deposit = deposits.get(token.txId());
        if (deposit == null) return failed(token, "reservation-missing");
        return deposit.reservation.thenCompose(reservation -> {
            if (!token.equals(reservation.token())) return failed(token, "reservation-missing");
            var outcome = new CompletableFuture<TxReceipt>();
            if (!deposit.settlement.compareAndSet(null, outcome)) return deposit.settlement.get();
            long amount = closed || System.currentTimeMillis() >= token.expiresAtEpochMs() ? 0 : actualAmount;
            settle(deposit, reservation.preview(), amount, reason).whenComplete((receipt, failure) -> {
                if (failure != null) {
                    report("Machine settlement needs reconciliation", token.txId(), failure);
                    outcome.complete(new TxReceipt(token.txId(), false, "settlement-unknown", null));
                } else {
                    outcome.complete(receipt);
                }
            });
            return outcome;
        });
    }

    private CompletableFuture<TxReceipt> settle(Deposit deposit, SplitAllocation preview, long amount, String reason) {
        var ctx = deposit.context;
        Route route = route(ctx);
        UUID islandId = preview.islandId();
        if (amount > 0 && (route == null || !Objects.equals(islandId, route.treasuryId())
                || !Objects.equals(preview.rentIslandId(), route.hostId()))) {
            amount = 0;
            reason = "machine-no-access";
        }
        long rent = MoneyMath.multiplyRate(amount, deposit.rentRate);
        long tax = MoneyMath.multiplyRate(amount - rent, deposit.treasuryRate);
        long treasury = Math.min(tax, preview.treasuryDeltaScaled());
        long walletAmount = amount - treasury - rent;
        String failureCode = amount == 0 ? reason : "wallet-deposit-failed";
        var paid = walletAmount == 0 ? CompletableFuture.completedFuture(true)
                : walletCalls.submit(() -> wallet.depositScaled(ctx.ownerId(), walletAmount), false,
                        config.get().proxy().syncMarshalTimeoutMs());
        return paid.thenComposeAsync(ok -> {
            boolean committed;
            try {
                var credit = new IslandBankServiceImpl.MachineCredit(islandId, ctx.txId(),
                        preview.treasuryDeltaScaled(), ok ? treasury : 0, TxSource.ECOSYSTEM_DIRECT);
                committed = preview.rentDeltaScaled() == 0
                        ? bank.finishMachineCredit(islandId, ctx.txId(), ctx.ownerId(), credit.held(), credit.actual(),
                                ctx.sourcePlugin(), ctx.note())
                        : bank.finishMachineSplit(credit, new IslandBankServiceImpl.MachineCredit(preview.rentIslandId(),
                                rentId(ctx.txId()), preview.rentDeltaScaled(), ok ? rent : 0, TxSource.TENANT_RENT),
                                ctx.ownerId(), ctx.sourcePlugin(), ctx.note());
            } catch (SQLException e) {
                return CompletableFuture.failedFuture(e);
            }
            if (!committed && ok && walletAmount > 0) {
                return walletCalls.submit(() -> wallet.withdrawScaled(ctx.ownerId(), walletAmount), false,
                        config.get().proxy().syncMarshalTimeoutMs()).thenApply(refunded ->
                        new TxReceipt(ctx.txId(), false, refunded ? "bank-storage-error" : "settlement-unknown", null));
            }
            if (!ok || !committed || treasury == 0 && walletAmount == 0 && rent == 0) {
                return CompletableFuture.completedFuture(new TxReceipt(ctx.txId(), false,
                        !committed ? "settlement-unknown" : failureCode, null));
            }
            var allocation = new SplitAllocation(islandId, treasury, walletAmount > 0 ? ctx.ownerId() : null,
                    walletAmount, tax - treasury, preview.rentIslandId(), rent);
            return CompletableFuture.completedFuture(new TxReceipt(ctx.txId(), true, null, allocation));
        }, api.executors().io());
    }

    @Override
    public CompletableFuture<DebitHandle> beginDebit(TxContext ctx, long amount) {
        return debits.computeIfAbsent(ctx.txId(), id -> {
            var result = walletCalls.submit(() -> debit(ctx, amount), deniedDebit(ctx, "economy-unavailable"),
                    config.get().proxy().syncMarshalTimeoutMs());
            CompletableFuture.delayedExecutor(RETRY_RETENTION_MS, TimeUnit.MILLISECONDS).execute(() -> debits.remove(id, result));
            return result;
        });
    }

    private DebitHandle debit(TxContext ctx, long amount) {
        if (closed || amount <= 0) return deniedDebit(ctx, "invalid-amount");
        var actor = ctx.actorId() != null ? ctx.actorId() : ctx.ownerId();
        var island = ctx.explicitIslandId() == null ? api.spatial().getCurrentIslandOf(actor).orElse(null)
                : api.spatial().getIslandById(ctx.explicitIslandId()).orElse(null);
        var gov = bank.governance();
        boolean checkBudget = ctx.enforceDailyBudget() && gov != null && island != null
                && ctx.fundingPolicy() != FundingPolicy.WALLET_ONLY;
        if (checkBudget && !gov.tryConsumeDailyBudget(island, actor, amount, false)) {
            return deniedDebit(ctx, "daily-budget-exceeded");
        }
        var request = new EconomyService.ChargeRequest("addon:" + ctx.category().name(), island, actor,
                ctx.ownerId(), amount, ctx.fundingPolicy(), false, false, null);
        var charge = wallet.charge(request);
        var receipt = charge.receipt();
        if (!charge.isOk() || receipt == null) {
            if (checkBudget) gov.releaseDailyBudget(island, actor, amount, false);
            return deniedDebit(ctx, charge.status().name());
        }
        if (checkBudget && receipt.bankChargedScaled() < amount) {
            gov.releaseDailyBudget(island, actor, amount - receipt.bankChargedScaled(), false);
        }
        long bankChargedForRefund = receipt.bankChargedScaled();
        var tx = new TxReceipt(ctx.txId(), true, null, new SplitAllocation(receipt.islandId(),
                -receipt.bankChargedScaled(), receipt.personalPayerId(), -receipt.personalChargedScaled(), 0));
        return new DebitHandle() {
            private CompletableFuture<TxReceipt> refund;
            @Override public TxReceipt receipt() { return tx; }
            @Override public synchronized CompletableFuture<TxReceipt> refund(String reason) {
                if (refund == null) {
                    var failure = new TxReceipt(ctx.txId(), false, "refund-failed", null);
                    refund = walletCalls.submit(() -> {
                        wallet.refund(receipt, reason);
                        if (checkBudget && bankChargedForRefund > 0) {
                            gov.releaseDailyBudget(island, actor, bankChargedForRefund, false);
                        }
                        return tx;
                    }, failure, config.get().proxy().syncMarshalTimeoutMs());
                }
                return refund;
            }
        };
    }

    private static DebitHandle deniedDebit(TxContext context, String reason) {
        var receipt = new TxReceipt(context.txId(), false, reason, null);
        return new DebitHandle() {
            @Override public TxReceipt receipt() { return receipt; }
            @Override public CompletableFuture<TxReceipt> refund(String ignored) {
                return CompletableFuture.completedFuture(receipt);
            }
        };
    }

    @Override public String routingSummary() {
        var bridge = config.get().proxy();
        return " - Aether economy SPI: AetherSky, AetherMinions, AetherChests\n"
                + " - External shop bridge: " + (bridge.enabled()
                    ? "income " + bridge.income().names() + ", expenses " + bridge.expense().names() : "disabled") + "\n"
                + " - Personal wallet: " + wallet.providerName() + " (Essentials pay, eco, and balance)\n"
                + " - Machine routing: STRICT_OWN_ISLAND with per-island commercial leasing, overflow " + config.get().machineOverflow() + "\n";
    }

    @Override public long personalWalletBalanceScaled(UUID playerId) { return wallet.balanceScaled(playerId); }
    @Override public long treasuryBalanceScaled(UUID islandId) { return bank.cachedBalanceScaled(islandId); }
    @Override public long spendableBalanceScaled(UUID playerId, UUID islandId) {
        long personal = personalWalletBalanceScaled(playerId);
        return islandId == null ? personal : MoneyMath.addClamped(personal, treasuryBalanceScaled(islandId));
    }

    private static ReservationResult rejectedAt(String error, UUID island) {
        return new ReservationResult(null, error, new SplitAllocation(island, 0, null, 0, 0));
    }

    private static ReservationResult rejected(String error) { return new ReservationResult(null, error, null); }
    private static CompletableFuture<TxReceipt> failed(ReservationToken token, String error) {
        return CompletableFuture.completedFuture(new TxReceipt(token.txId(), false, error, null));
    }

    private void report(String description, UUID id, Throwable failure) {
        api.plugin().getLogger().log(java.util.logging.Level.SEVERE, description + " (transaction " + id + ")", failure);
    }

    @Override public void close() {
        closed = true;
        walletCalls.close();
        deposits.values().forEach(deposit -> deposit.reservation.thenAccept(reservation -> {
            if (reservation.ok()) cancelReservation(reservation.token(), "economy-unavailable");
        }));
    }
}
