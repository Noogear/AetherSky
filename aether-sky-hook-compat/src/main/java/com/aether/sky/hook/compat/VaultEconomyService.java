package com.aether.sky.hook.compat;

import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;

/**
 * {@link EconomyService} implementation backed by {@link VaultEconomyHook}.
 */
public final class VaultEconomyService implements EconomyService {

    private final VaultEconomyHook hook;

    public VaultEconomyService(VaultEconomyHook hook) {
        this.hook = hook;
    }

    @Override
    public boolean isAvailable() {
        return hook.isAvailable();
    }

    @Override
    public double balance(UUID playerId) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return hook.balance(player);
    }

    @Override
    public boolean has(UUID playerId, double amount) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return hook.has(player, amount);
    }

    @Override
    public boolean withdraw(UUID playerId, double amount) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return hook.withdraw(player, amount);
    }

    @Override
    public boolean deposit(UUID playerId, double amount) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerId);
        return hook.deposit(player, amount);
    }

    @Override
    public String format(double amount) {
        return hook.format(amount);
    }
}
