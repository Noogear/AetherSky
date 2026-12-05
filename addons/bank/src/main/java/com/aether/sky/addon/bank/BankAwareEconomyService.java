package com.aether.sky.addon.bank;

import com.aether.sky.api.economy.EconomyService;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Reports the active bank integration while retaining Core's single charge policy and raw wallet channel. */
record BankAwareEconomyService(EconomyService core, BooleanSupplier bank, BooleanSupplier proxy) implements EconomyService {
    @Override public boolean isAvailable() { return core.isAvailable(); }
    @Override public boolean isFailClosed() { return core.isFailClosed(); }
    @Override public String providerName() { return bank.getAsBoolean() ? "AS-Bank + " + core.providerName() : core.providerName(); }
    @Override public boolean isVaultHookEnabled() { return core.isVaultHookEnabled(); }
    @Override public boolean isProxyActive() { return proxy.getAsBoolean(); }
    @Override public ChargeResult preview(ChargeRequest request) { return core.preview(request); }
    @Override public ChargeResult charge(ChargeRequest request) { return core.charge(request); }
    @Override public void refund(@Nullable ChargeReceipt receipt, String reason) { core.refund(receipt, reason); }
    @Override public long balanceScaled(UUID player) { return core.balanceScaled(player); }
    @Override public boolean hasScaled(UUID player, long amount) { return core.hasScaled(player, amount); }
    @Override public boolean withdrawScaled(UUID player, long amount) { return core.withdrawScaled(player, amount); }
    @Override public boolean depositScaled(UUID player, long amount) { return core.depositScaled(player, amount); }
    @Override public String formatScaled(long amount) { return core.formatScaled(amount); }
}
