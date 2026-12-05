package com.aether.sky.addon.bank;

import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.economy.MoneyMath;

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
            var yaml = settings.yaml();
            long now = System.currentTimeMillis();
            if (now - lastPrune >= TimeUnit.HOURS.toMillis(1)) {
                bank.pruneLedger();
                lastPrune = now;
            }
            boolean interest = yaml.getBoolean("interest.enabled");
            boolean upkeep = yaml.getBoolean("upkeep.enabled");
            if (!interest && !upkeep) return;
            long interval = TimeUnit.HOURS.toMillis(Math.clamp(yaml.getInt("interest.interval-hours", 24), 1, 8760));
            long activity = TimeUnit.DAYS.toMillis(Math.clamp(yaml.getInt("interest.activity-days", 7), 1, 3650));
            long tier = settings.money("interest.first-tier-limit", 100_000);
            long limit = settings.money("interest.max-interest", 5_000);
            double firstRate = yaml.getDouble("interest.first-tier-rate", 0.01);
            double excessRate = yaml.getDouble("interest.excess-rate", 0.002);
            if (!Double.isFinite(firstRate) || !Double.isFinite(excessRate) || firstRate < 0 || excessRate < 0) {
                throw new IllegalArgumentException("Invalid interest rate");
            }
            long perRadius = settings.money("upkeep.per-radius-block", 0);
            long perLevel = settings.money("upkeep.per-level", 0);
            boolean carry = upkeep && "DEBT".equalsIgnoreCase(yaml.getString("upkeep.insufficient-funds", "WARN"));
            bank.flush();
            for (var island : context.api().spatial().allActiveIslands()) {
                int level = island.meta().get(com.aether.sky.api.island.IslandMetaKey.ofInt(
                        new org.bukkit.NamespacedKey("as_level", "level"))).orElse(0);
                long tax = upkeep ? MoneyMath.addClamped(MoneyMath.multiplyRate(perRadius, island.geometry().protectionRadius()),
                        MoneyMath.multiplyRate(perLevel, Math.max(0, level))) : 0;
                long unpaid = bank.applyMaintenance(island, now, interval, bank.capacityScaled(island),
                        interest && now - island.identity().lastActiveAt().toEpochMilli() <= activity,
                        tier, firstRate, excessRate, limit, tax, carry);
                if (unpaid > 0 && !carry) context.logger().warn("Island {} owes {} in unpaid bank upkeep.", island.id(), MoneyMath.decimal(unpaid));
            }
        } catch (java.sql.SQLException | IllegalArgumentException ex) {
            context.logger().error("Island bank maintenance failed", ex);
        } finally {
            running.set(false);
        }
    }
}
