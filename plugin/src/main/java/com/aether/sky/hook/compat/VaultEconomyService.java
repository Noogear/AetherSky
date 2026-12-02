package com.aether.sky.hook.compat;

import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.Objects;
import java.util.UUID;

/**
 * {@link EconomyService} implementation backed by AetherLib's zero-hard-dependency {@link VaultEconomyBridge}.
 */
public final class VaultEconomyService implements EconomyService {

    private final VaultEconomyBridge bridge;

    public VaultEconomyService(VaultEconomyBridge bridge) {
        this.bridge = Objects.requireNonNull(bridge, "bridge");
    }

    @Override
    public boolean isAvailable() {
        return bridge.isAvailable();
    }

    @Override
    public double balance(UUID playerId) {
        if (!bridge.isAvailable()) {
            return 0.0;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.getBalance(player);
    }

    @Override
    public boolean has(UUID playerId, double amount) {
        if (!bridge.isAvailable() || amount <= 0.0) {
            return true;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.has(player, amount);
    }

    @Override
    public boolean withdraw(UUID playerId, double amount) {
        if (!bridge.isAvailable() || amount <= 0.0) {
            return true;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.withdraw(player, amount);
    }

    @Override
    public boolean deposit(UUID playerId, double amount) {
        if (!bridge.isAvailable() || amount <= 0.0) {
            return true;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return bridge.deposit(player, amount);
    }

    @Override
    public String format(double amount) {
        return bridge.format(amount);
    }
}
