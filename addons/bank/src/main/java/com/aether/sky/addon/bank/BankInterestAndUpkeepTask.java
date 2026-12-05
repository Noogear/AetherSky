package com.aether.sky.addon.bank;

import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.economy.MoneyMath;
import com.aether.sky.api.spi.IslandValuationSPI;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

final class BankInterestAndUpkeepTask implements Runnable {
    private final AddonContext context;
    private final IslandBankServiceImpl bank;
    private final Supplier<BankConfig> config;
    private final AtomicBoolean running = new AtomicBoolean();
    private long lastPrune;

    BankInterestAndUpkeepTask(AddonContext context, IslandBankServiceImpl bank, Supplier<BankConfig> config) {
        this.context = context;
        this.bank = bank;
        this.config = config;
    }

    @Override public void run() {
        if (!running.compareAndSet(false, true)) return;
        try {
            BankConfig settings = config.get();
            for (var pending : bank.findStalePending(settings.stalePendingMillis())) {
                context.logger().error("Stale bank settlement: key={}, island={}, delta={}, actor={}, created={}. "
                                + "Reconcile the Vault result before clearing the reservation.",
                        pending.key(), pending.islandId(), pending.deltaScaled(), pending.actor(), pending.createdAtMs());
            }
            if (!bank.isAvailable()) return;
            var terms = settings.settings().interest();
            var costs = settings.settings().upkeep();
            long now = System.currentTimeMillis();
            if (now - lastPrune >= TimeUnit.HOURS.toMillis(1)) {
                bank.pruneLedger();
                lastPrune = now;
            }
            boolean interest = terms.enabled();
            boolean upkeep = costs.enabled();
            if (!interest && !upkeep) return;
            long interval = TimeUnit.HOURS.toMillis(Math.clamp(terms.intervalHours(), 1, 8760));
            long activity = TimeUnit.DAYS.toMillis(Math.clamp(terms.activityDays(), 1, 3650));
            long tier = BankConfig.money("interest.first-tier-limit", terms.firstTierLimit());
            long limit = BankConfig.money("interest.max-interest", terms.maxInterest());
            double firstRate = terms.firstTierRate();
            double excessRate = terms.excessRate();
            if (!Double.isFinite(firstRate) || !Double.isFinite(excessRate) || firstRate < 0 || excessRate < 0) {
                throw new IllegalArgumentException("Invalid interest rate");
            }
            long perRadius = BankConfig.money("upkeep.per-radius-block", costs.perRadiusBlock());
            long perPoint = BankConfig.money("upkeep.per-valuation-point", costs.perValuationPoint());
            boolean carry = upkeep && costs.insufficientFunds() == BankConfig.InsufficientFunds.DEBT;
            IslandValuationSPI valuation = context.api().services().find(IslandValuationSPI.class)
                    .orElse(island -> 0);
            bank.flush();
            for (var island : context.api().spatial().allActiveIslands()) {
                long points = upkeep && perPoint > 0 ? Math.max(0, valuation.valuationPoints(island)) : 0;
                long tax = upkeep ? MoneyMath.addClamped(MoneyMath.multiplyRate(perRadius, island.geometry().protectionRadius()),
                        MoneyMath.multiplyRate(perPoint, points)) : 0;
                long unpaid = bank.applyMaintenance(island, now, interval, bank.capacityScaled(island),
                        interest && now - island.identity().lastActiveAt().toEpochMilli() <= activity,
                        tier, firstRate, excessRate, limit, tax, carry);
                if (unpaid > 0 && !carry) context.logger().warn("Island {} owes {} in unpaid bank upkeep.", island.id(), MoneyMath.decimal(unpaid));
                if (bank.governance() != null) {
                    bank.governance().processBuffUpkeep(island, costs.insufficientFunds());
                }
            }
        } catch (java.sql.SQLException | IllegalArgumentException ex) {
            context.logger().error("Island bank maintenance failed", ex);
        } finally {
            running.set(false);
        }
    }
}
