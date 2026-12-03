package com.aether.sky.hook.compat;

import com.aether.common.format.NumberFormatConfig;
import com.aether.common.format.NumberFormatUtil;
import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link EconomyService} implementation backed by AetherLib's zero-hard-dependency {@link VaultEconomyBridge}.
 */
public final class VaultEconomyService implements EconomyService {

    private final VaultEconomyBridge bridge;
    private final Supplier<String> fallbackCurrencySymbol;
    private final Supplier<NumberFormatConfig> numberFormatConfig;

    public VaultEconomyService(VaultEconomyBridge bridge) {
        this(bridge, () -> "$", () -> NumberFormatConfig.DEFAULT);
    }

    public VaultEconomyService(VaultEconomyBridge bridge, Supplier<String> fallbackCurrencySymbol) {
        this(bridge, fallbackCurrencySymbol, () -> NumberFormatConfig.DEFAULT);
    }

    public VaultEconomyService(
            VaultEconomyBridge bridge,
            Supplier<String> fallbackCurrencySymbol,
            Supplier<NumberFormatConfig> numberFormatConfig
    ) {
        this.bridge = Objects.requireNonNull(bridge, "bridge");
        this.fallbackCurrencySymbol = Objects.requireNonNull(fallbackCurrencySymbol, "fallbackCurrencySymbol");
        this.numberFormatConfig = Objects.requireNonNull(numberFormatConfig, "numberFormatConfig");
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
        if (bridge.isAvailable()) {
            return bridge.format(amount);
        }
        NumberFormatConfig cfg = numberFormatConfig.get();
        String sym = fallbackCurrencySymbol.get();
        if (cfg != null) {
            NumberFormatConfig effective = (sym != null && !sym.isBlank())
                    ? new NumberFormatConfig(cfg.locale(), cfg.compact(), cfg.precision(), cfg.roundingMode(),
                    cfg.compactStep(), cfg.compactSuffixes(), sym, cfg.currencyPrefix(), cfg.currencySeparator())
                    : cfg;
            return NumberFormatUtil.formatCurrency(amount, effective);
        }
        return (sym != null ? sym : "") + NumberFormatUtil.formatPattern(amount, "#,##0.##");
    }
}
