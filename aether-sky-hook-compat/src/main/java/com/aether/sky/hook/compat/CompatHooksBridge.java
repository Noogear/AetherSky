package com.aether.sky.hook.compat;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Isolated entry bridge for optional compatibility hooks so {@code aether-sky-dist} does not
 * require third-party hook APIs on its own compile classpath.
 */
public final class CompatHooksBridge {

    private CompatHooksBridge() {
    }

    public static void registerAll(Plugin plugin, String pluginVersion, Consumer<Predicate<UUID>> afkSink) {
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                registerPlaceholderAPI(pluginVersion);
                plugin.getComponentLogger().info("Registered PlaceholderAPI expansion (%aethersky_*%).");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("PlaceholderAPI hook failed: {}", ex.getMessage());
            }
        }
        try {
            VaultEconomyHook vault = VaultEconomyHook.discover();
            if (vault.isAvailable()) {
                plugin.getComponentLogger().info("Hooked Vault economy provider.");
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Vault hook skipped: {}", ex.getMessage());
        }
        if (Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) {
            try {
                WorldGuardHook.install(plugin);
                plugin.getComponentLogger().info("Hooked WorldGuard custom flag (aethersky-allow).");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("WorldGuard hook skipped: {}", ex.getMessage());
            }
        }
        if (Bukkit.getPluginManager().isPluginEnabled("BlueMap")) {
            try {
                BlueMapHook.install(plugin);
                plugin.getComponentLogger().info("Hooked BlueMap island boundary markers.");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("BlueMap hook skipped: {}", ex.getMessage());
            }
        }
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
}
