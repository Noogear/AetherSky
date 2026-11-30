package com.aether.sky.api.spi;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Standard SPI for shared island bank and transaction ledger addons.
 */
public interface IslandBankService {

    record BankResult(boolean success, double newBalance, String reason) {
    }

    IslandBankService NOOP = new IslandBankService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public CompletableFuture<Double> balance(UUID islandId) {
            return CompletableFuture.completedFuture(0.0);
        }

        @Override
        public CompletableFuture<BankResult> deposit(UUID islandId, @Nullable UUID actorId, double amount, String reason) {
            return CompletableFuture.completedFuture(new BankResult(false, 0.0, "BANK_UNAVAILABLE"));
        }

        @Override
        public CompletableFuture<BankResult> withdraw(UUID islandId, @Nullable UUID actorId, double amount, String reason) {
            return CompletableFuture.completedFuture(new BankResult(false, 0.0, "BANK_UNAVAILABLE"));
        }
    };

    boolean isAvailable();

    CompletableFuture<Double> balance(UUID islandId);

    CompletableFuture<BankResult> deposit(UUID islandId, @Nullable UUID actorId, double amount, String reason);

    CompletableFuture<BankResult> withdraw(UUID islandId, @Nullable UUID actorId, double amount, String reason);
}
