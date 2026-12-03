package com.aether.sky.hook.compat;

import com.aether.common.format.NumberFormatConfig;
import com.aether.hook.DeferredPluginHook;
import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.economy.EconomyService;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Isolated entry bridge for optional compatibility hooks backed by {@code aether-hook}.
 */
public final class CompatHooksBridge {

    private static final VaultEconomyBridge VAULT_BRIDGE = new VaultEconomyBridge();
    private static volatile @Nullable AutoCloseable vaultBinding;

    private CompatHooksBridge() {
    }

    public static void registerAll(
            Plugin plugin,
            String pluginVersion,
            CoreConfig.HooksSection hooksConfig,
            Consumer<Predicate<UUID>> afkSink
    ) {
        registerAll(plugin, pluginVersion, () -> hooksConfig != null ? hooksConfig : CoreConfig.HooksSection.DEFAULTS, afkSink);
    }

    public static void registerAll(
            Plugin plugin,
            String pluginVersion,
            Supplier<CoreConfig.HooksSection> hooksConfigSupplier,
            Consumer<Predicate<UUID>> afkSink
    ) {
        registerAll(plugin, pluginVersion, hooksConfigSupplier, afkSink, null);
    }

    public static void registerAll(
            Plugin plugin,
            String pluginVersion,
            Supplier<CoreConfig.HooksSection> hooksConfigSupplier,
            Consumer<Predicate<UUID>> afkSink,
            @Nullable Supplier<CoreConfig.UiSection> uiConfigSupplier
    ) {
        Supplier<CoreConfig.HooksSection> safeSupplier = hooksConfigSupplier != null
                ? hooksConfigSupplier
                : () -> CoreConfig.HooksSection.DEFAULTS;
        CoreConfig.HooksSection hooks = safeSupplier.get();
        if (hooks.placeholderApiEnabled()) {
            DeferredPluginHook.whenEnabled(plugin, "PlaceholderAPI", () -> {
                try {
                    registerPlaceholderAPI(pluginVersion, uiConfigSupplier);
                    plugin.getComponentLogger().info("Registered PlaceholderAPI expansion (%aethersky_*%).");
                } catch (Throwable ex) {
                    plugin.getComponentLogger().warn("PlaceholderAPI hook failed: {}", String.valueOf(ex.getMessage()));
                }
            });
        }
        if (hooks.worldGuardEnabled()) {
            String wgFlag = hooks.effectiveWorldGuardFlagName();
            DeferredPluginHook.whenEnabled(plugin, "WorldGuard", () -> {
                try {
                    WorldGuardHook.install(plugin, wgFlag);
                    plugin.getComponentLogger().info("Hooked WorldGuard custom flag ({}).", wgFlag);
                } catch (Throwable ex) {
                    plugin.getComponentLogger().warn("WorldGuard hook skipped: {}", String.valueOf(ex.getMessage()));
                }
            });
        }
        if (hooks.blueMapEnabled()) {
            String bmLabel = hooks.effectiveBlueMapMarkerSetLabel();
            DeferredPluginHook.whenEnabled(plugin, "BlueMap", () -> {
                try {
                    BlueMapHook.install(plugin, bmLabel, safeSupplier);
                    plugin.getComponentLogger().info("Hooked BlueMap island boundary markers ({}).", bmLabel);
                } catch (Throwable ex) {
                    plugin.getComponentLogger().warn("BlueMap hook skipped: {}", String.valueOf(ex.getMessage()));
                }
            });
        }
        try {
            if (hooks.dynmapEnabled()) {
                ReflectiveCompatBridge.installDynmapIfPresent(plugin, hooks.effectiveDynmapMarkerSetLabel(), safeSupplier);
            }
            if (hooks.customItemProtectionEnabled()) {
                ReflectiveCompatBridge.installCustomItemProtectionBridges(plugin);
            }
            if (afkSink != null) {
                afkSink.accept(hooks.afkCheckEnabled() ? ReflectiveCompatBridge.createAfkChecker() : id -> false);
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Reflective compat bridge partial failure: {}", ex.getMessage());
        }
    }

    public static void refreshHotReload(
            Supplier<CoreConfig.HooksSection> hooksConfigSupplier,
            @Nullable Consumer<Predicate<UUID>> afkSink
    ) {
        if (hooksConfigSupplier == null) {
            return;
        }
        CoreConfig.HooksSection hooks = hooksConfigSupplier.get();
        if (afkSink != null) {
            afkSink.accept(hooks.afkCheckEnabled() ? ReflectiveCompatBridge.createAfkChecker() : id -> false);
        }
        try {
            if (hooks.blueMapEnabled() && Bukkit.getServer() != null && Bukkit.getPluginManager().isPluginEnabled("BlueMap")) {
                BlueMapHook.refreshConfig(hooksConfigSupplier);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void unregisterAll() {
        AutoCloseable binding = vaultBinding;
        vaultBinding = null;
        if (binding != null) {
            try {
                binding.close();
            } catch (Exception ignored) {
            }
        }
        VAULT_BRIDGE.reset();
        try {
            if (Bukkit.getPluginManager().isPluginEnabled("BlueMap")) {
                BlueMapHook.uninstall();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void registerPlaceholderAPI(String pluginVersion) {
        registerPlaceholderAPI(pluginVersion, null);
    }

    public static void registerPlaceholderAPI(
            String pluginVersion,
            @Nullable Supplier<CoreConfig.UiSection> uiConfigSupplier
    ) {
        new AetherSkyPlaceholderExpansion(pluginVersion, uiConfigSupplier).register();
    }

    public static void registerEconomyListener(
            Plugin plugin,
            Consumer<EconomyService> economySink,
            Supplier<String> currencySymbolSupplier
    ) {
        registerEconomyListener(plugin, economySink, currencySymbolSupplier, () -> NumberFormatConfig.DEFAULT, () -> true);
    }

    public static void registerEconomyListener(
            Plugin plugin,
            Consumer<EconomyService> economySink,
            Supplier<String> currencySymbolSupplier,
            Supplier<NumberFormatConfig> numberFormatSupplier,
            java.util.function.BooleanSupplier vaultEnabledSupplier
    ) {
        if (economySink == null) {
            return;
        }
        AutoCloseable prev = vaultBinding;
        if (prev != null) {
            try {
                prev.close();
            } catch (Exception ignored) {
            }
        }
        if (vaultEnabledSupplier != null && !vaultEnabledSupplier.getAsBoolean()) {
            economySink.accept(EconomyService.NOOP);
            return;
        }
        vaultBinding = VAULT_BRIDGE.bindDynamic(plugin, plugin.getSLF4JLogger());
        economySink.accept(new VaultEconomyService(
                VAULT_BRIDGE,
                currencySymbolSupplier,
                numberFormatSupplier != null ? numberFormatSupplier : () -> NumberFormatConfig.DEFAULT
        ));
    }

    public static EconomyService discoverEconomy(Supplier<String> currencySymbolSupplier) {
        return discoverEconomy(currencySymbolSupplier, () -> NumberFormatConfig.DEFAULT, () -> true);
    }

    public static EconomyService discoverEconomy(
            Supplier<String> currencySymbolSupplier,
            Supplier<NumberFormatConfig> numberFormatSupplier,
            java.util.function.BooleanSupplier vaultEnabledSupplier
    ) {
        if (vaultEnabledSupplier != null && !vaultEnabledSupplier.getAsBoolean()) {
            return EconomyService.NOOP;
        }
        VAULT_BRIDGE.init(null);
        return new VaultEconomyService(
                VAULT_BRIDGE,
                currencySymbolSupplier,
                numberFormatSupplier != null ? numberFormatSupplier : () -> NumberFormatConfig.DEFAULT
        );
    }
}
