package com.aether.sky.hook.compat;

import com.aether.hook.DeferredPluginHook;
import com.aether.hook.economy.VaultEconomyBridge;
import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Isolated entry bridge for optional compatibility hooks backed by {@code aether-hook}.
 */
public final class CompatHooksBridge {

    private static final VaultEconomyBridge VAULT_BRIDGE = new VaultEconomyBridge();
    private static volatile @Nullable AutoCloseable vaultBinding;

    private CompatHooksBridge() {
    }

    public static void registerAll(Plugin plugin, String pluginVersion, Consumer<Predicate<UUID>> afkSink) {
        DeferredPluginHook.whenEnabled(plugin, "PlaceholderAPI", () -> {
            try {
                registerPlaceholderAPI(pluginVersion);
                plugin.getComponentLogger().info("Registered PlaceholderAPI expansion (%aethersky_*%).");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("PlaceholderAPI hook failed: {}", String.valueOf(ex.getMessage()));
            }
        });
        DeferredPluginHook.whenEnabled(plugin, "WorldGuard", () -> {
            try {
                WorldGuardHook.install(plugin);
                plugin.getComponentLogger().info("Hooked WorldGuard custom flag (aethersky-allow).");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("WorldGuard hook skipped: {}", String.valueOf(ex.getMessage()));
            }
        });
        DeferredPluginHook.whenEnabled(plugin, "BlueMap", () -> {
            try {
                BlueMapHook.install(plugin);
                plugin.getComponentLogger().info("Hooked BlueMap island boundary markers.");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("BlueMap hook skipped: {}", String.valueOf(ex.getMessage()));
            }
        });
        try {
            ReflectiveCompatBridge.installDynmapIfPresent(plugin);
            ReflectiveCompatBridge.installCustomItemProtectionBridges(plugin);
            if (afkSink != null) {
                afkSink.accept(ReflectiveCompatBridge.createAfkChecker());
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Reflective compat bridge partial failure: {}", ex.getMessage());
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
        new AetherSkyPlaceholderExpansion(pluginVersion).register();
    }

    public static void registerEconomyListener(Plugin plugin, Consumer<EconomyService> economySink) {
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
        vaultBinding = VAULT_BRIDGE.bindDynamic(plugin, plugin.getSLF4JLogger());
        economySink.accept(new VaultEconomyService(VAULT_BRIDGE));
    }

    public static EconomyService discoverEconomy() {
        VAULT_BRIDGE.init(null);
        return VAULT_BRIDGE.isAvailable() ? new VaultEconomyService(VAULT_BRIDGE) : EconomyService.NOOP;
    }
}
