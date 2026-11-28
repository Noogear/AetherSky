package com.aether.sky.hook.compat;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.Nullable;

/**
 * Strongly-typed soft hook around Vault {@link Economy}.
 */
public final class VaultEconomyHook {

    private final @Nullable Economy economy;

    private VaultEconomyHook(@Nullable Economy economy) {
        this.economy = economy;
    }

    public static VaultEconomyHook discover() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            return new VaultEconomyHook(null);
        }
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        return new VaultEconomyHook(rsp != null ? rsp.getProvider() : null);
    }

    public boolean isAvailable() {
        return economy != null;
    }

    public double balance(OfflinePlayer player) {
        return economy != null ? economy.getBalance(player) : 0.0;
    }

    public boolean has(OfflinePlayer player, double amount) {
        return economy == null || amount <= 0.0 || economy.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0.0) {
            return true;
        }
        return economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0.0) {
            return true;
        }
        return economy.depositPlayer(player, amount).transactionSuccess();
    }

    public String format(double amount) {
        return economy != null ? economy.format(amount) : String.format(java.util.Locale.ROOT, "%.2f", amount);
    }
}
