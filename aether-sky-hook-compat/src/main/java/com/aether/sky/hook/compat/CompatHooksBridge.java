package com.aether.sky.hook.compat;

import com.aether.hook.DeferredPluginHook;

import com.aether.sky.api.economy.EconomyService;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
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
        // Each of these targets is a legacy plugin that Paper may enable after us, so a bare
        // isPluginEnabled() check here would silently drop the hook for the whole server lifetime.
        DeferredPluginHook.whenEnabled(plugin, "PlaceholderAPI", () -> {
            try {
                registerPlaceholderAPI(pluginVersion);
                plugin.getComponentLogger().info("Registered PlaceholderAPI expansion (%aethersky_*%).");
            } catch (Throwable ex) {
                plugin.getComponentLogger().warn("PlaceholderAPI hook failed: {}", String.valueOf(ex.getMessage()));
            }
        });
        try {
            VaultEconomyHook vault = VaultEconomyHook.discover();
            if (vault.isAvailable()) {
                plugin.getComponentLogger().info("Hooked Vault economy provider.");
            } else if (Bukkit.getPluginManager().isPluginEnabled("Vault")) {
                plugin.getComponentLogger().info("Vault detected without an Economy provider yet; waiting for dynamic service registration.");
            }
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Vault hook skipped: {}", ex.getMessage());
        }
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
        Bukkit.getPluginManager().registerEvents(new Listener() {
            private static final String VAULT_ECONOMY_CLASS = "net.milkbowl.vault.economy.Economy";

            @EventHandler(priority = EventPriority.MONITOR)
            public void onServiceRegister(ServiceRegisterEvent event) {
                if (VAULT_ECONOMY_CLASS.equals(event.getProvider().getService().getName())) {
                    EconomyService discovered = discoverEconomy();
                    economySink.accept(discovered);
                    if (discovered.isAvailable()) {
                        plugin.getComponentLogger().info("Hooked Vault economy provider (dynamic service registration).");
                    }
                }
            }

            @EventHandler(priority = EventPriority.MONITOR)
            public void onServiceUnregister(ServiceUnregisterEvent event) {
                if (VAULT_ECONOMY_CLASS.equals(event.getProvider().getService().getName())) {
                    EconomyService discovered = discoverEconomy();
                    economySink.accept(discovered);
                    if (!discovered.isAvailable()) {
                        plugin.getComponentLogger().warn("Vault economy provider unregistered; falling back to NOOP.");
                    }
                }
            }
        }, plugin);
    }

    public static EconomyService discoverEconomy() {
        try {
            VaultEconomyHook hook = VaultEconomyHook.discover();
            if (hook.isAvailable()) {
                return new VaultEconomyService(hook);
            }
        } catch (Throwable ignored) {
        }
        return EconomyService.NOOP;
    }
}
