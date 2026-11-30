package com.aether.sky.api.addon;

import java.util.concurrent.CompletableFuture;

/**
 * Base contract for all AetherSky addons.
 */
public abstract class AetherAddon {

    private AddonContext context;
    private AddonState state = AddonState.DISCOVERED;

    public final void attachContext(AddonContext context) {
        this.context = context;
    }

    public final AddonContext context() {
        return context;
    }

    public final AddonState state() {
        return state;
    }

    public final void setState(AddonState state) {
        this.state = state;
    }

    /**
     * Called right after addon loading (ideal for registering permissions, settings, groups, and config codecs).
     */
    public void onLoad(AddonContext ctx) {
    }

    /**
     * Called once dependencies and core registries are ready (register listeners, commands, schematics).
     */
    public abstract void onEnable(AddonContext ctx);

    /**
     * Called once all addons and worlds have finished initialization.
     */
    public void onReady() {
    }

    /**
     * Called on {@code /aethersky reload} or addon reload.
     */
    public void onReload() {
    }

    /**
     * Async variant of {@link #onReload()} awaited before re-syncing dependent registries.
     */
    public CompletableFuture<Void> onReloadAsync() {
        onReload();
        return CompletableFuture.completedFuture(null);
    }

    public void onDisable() {
    }
}
