package com.aether.sky.api.economy;

import java.util.UUID;

/**
 * Optional economy service SPI (typically backed by Vault) used for island, biome, warp, and blueprint fees.
 */
public interface EconomyService {

    EconomyService NOOP = new EconomyService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public double balance(UUID playerId) {
            return 0.0;
        }

        @Override
        public boolean has(UUID playerId, double amount) {
            return true;
        }

        @Override
        public boolean withdraw(UUID playerId, double amount) {
            return true;
        }

        @Override
        public boolean deposit(UUID playerId, double amount) {
            return true;
        }

        @Override
        public String format(double amount) {
            return String.format(java.util.Locale.ROOT, "%.2f", amount);
        }
    };

    boolean isAvailable();

    double balance(UUID playerId);

    boolean has(UUID playerId, double amount);

    boolean withdraw(UUID playerId, double amount);

    boolean deposit(UUID playerId, double amount);

    String format(double amount);
}
