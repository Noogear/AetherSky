package com.aether.sky.addon.economy;

import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.text.DecimalFormat;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link EconomyService} implementation backed by {@code aether-hook}'s dynamic {@link VaultEconomyBridge}.
 */
public final class VaultEconomyService implements EconomyService {

    private final VaultEconomyBridge bridge;
    private final Supplier<EconomyConfig> config;

    public VaultEconomyService(VaultEconomyBridge bridge, Supplier<EconomyConfig> config) {
        this.bridge = bridge;
        this.config = config;
    }

    @Override
    public boolean isAvailable() {
        return config.get().enabled() && bridge.isAvailable();
    }

    @Override
    public double balance(UUID playerId) {
        if (!isAvailable() || playerId == null || Bukkit.getServer() == null) {
            return 0.0;
        }
        return bridge.getBalance(Bukkit.getOfflinePlayer(playerId));
    }

    @Override
    public boolean has(UUID playerId, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        if (!isAvailable() || playerId == null || Bukkit.getServer() == null) {
            return false;
        }
        return bridge.has(Bukkit.getOfflinePlayer(playerId), amount);
    }

    @Override
    public boolean withdraw(UUID playerId, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        if (!isAvailable() || playerId == null || Bukkit.getServer() == null) {
            return false;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.withdraw(player, amount);
    }

    @Override
    public boolean deposit(UUID playerId, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        if (!isAvailable() || playerId == null || Bukkit.getServer() == null) {
            return false;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.deposit(player, amount);
    }

    @Override
    public String format(double amount) {
        if (bridge.isAvailable()) {
            return bridge.format(amount);
        }
        EconomyConfig cfg = config.get();
        try {
            return cfg.effectiveCurrencySymbol() + new DecimalFormat(cfg.effectiveNumberFormat()).format(amount);
        } catch (IllegalArgumentException ignored) {
            return cfg.effectiveCurrencySymbol() + String.format(java.util.Locale.ROOT, "%.2f", amount);
        }
    }
}
