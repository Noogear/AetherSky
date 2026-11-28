package com.aether.sky.hook.compat;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs an optional-plugin hook as soon as the target plugin is available.
 *
 * <p>A one-shot {@code isPluginEnabled(name)} check inside {@code onEnable} is unreliable for
 * optional dependencies: AetherSky is a Paper plugin while most hook targets (PacketEvents, Vault,
 * PlaceholderAPI, WorldGuard, BlueMap, ...) are legacy plugins, and Paper does not order a
 * {@code required: false} dependency relative to them. The check then runs before the target is
 * enabled and the hook is silently skipped for the whole server lifetime.
 *
 * <p>This helper tries immediately (covering the "already enabled" case) and, when the target is
 * still loading, stays dormant until {@link PluginEnableEvent} reports that exact plugin. That is
 * event-driven — no polling task and no per-tick work — and the listener unregisters itself the
 * moment the hook runs, so steady-state cost is zero.
 */
public final class DeferredPluginHook implements Listener {

    /** Every hook that may still be armed, so the owning plugin can detach them on disable. */
    private static final List<DeferredPluginHook> PENDING = new CopyOnWriteArrayList<>();

    private final Plugin owner;
    private final String pluginName;
    private final Runnable hook;
    private final AtomicBoolean fired = new AtomicBoolean(false);
    private final AtomicBoolean listening = new AtomicBoolean(false);

    private DeferredPluginHook(Plugin owner, String pluginName, Runnable hook) {
        this.owner = owner;
        this.pluginName = pluginName;
        this.hook = hook;
    }

    /**
     * @param owner      plugin registering the listener (used for event registration)
     * @param pluginName Bukkit plugin name to wait for, e.g. {@code "packetevents"}
     * @param hook       the hook body; must be idempotent-safe because it can run immediately or later
     */
    public static void install(Plugin owner, String pluginName, Runnable hook) {
        DeferredPluginHook deferred = new DeferredPluginHook(owner, pluginName, hook);
        PENDING.add(deferred);
        deferred.attempt();
    }

    /** Detaches every still-armed listener; called from the owning plugin's {@code onDisable}. */
    public static void detachAll() {
        for (DeferredPluginHook deferred : PENDING) {
            deferred.detach();
        }
        PENDING.clear();
    }

    private void attempt() {
        if (fired.get()) {
            return;
        }
        if (Bukkit.getPluginManager().isPluginEnabled(pluginName)) {
            if (fired.compareAndSet(false, true)) {
                detach();
                PENDING.remove(this);
                try {
                    hook.run();
                } catch (Throwable error) {
                    owner.getComponentLogger().warn("Deferred hook for {} failed: {}",
                            pluginName, String.valueOf(error.getMessage()));
                }
            }
            return;
        }
        arm();
    }

    private void arm() {
        if (!owner.isEnabled() || !listening.compareAndSet(false, true)) {
            return;
        }
        try {
            Bukkit.getPluginManager().registerEvents(this, owner);
        } catch (Throwable error) {
            listening.set(false);
            PENDING.remove(this);
            owner.getComponentLogger().warn("Could not watch for plugin {}: {}",
                    pluginName, String.valueOf(error.getMessage()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginEnable(PluginEnableEvent event) {
        // Cheap name screen first: this fires for every plugin enable, so avoid any work when the
        // name does not match.
        if (fired.get() || !pluginName.equalsIgnoreCase(event.getPlugin().getName())) {
            return;
        }
        attempt();
    }

    private void detach() {
        if (listening.compareAndSet(true, false)) {
            try {
                HandlerList.unregisterAll(this);
            } catch (Throwable ignored) {
            }
        }
    }
}
