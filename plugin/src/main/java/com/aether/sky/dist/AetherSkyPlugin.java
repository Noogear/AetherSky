package com.aether.sky.dist;

import com.aether.runtime.hub.AetherServiceHub;

import com.aether.hook.DeferredPluginHook;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.hook.compat.CompatHooksBridge;
import com.aether.sky.world.AetherWorldEditEngineAdapter;
import com.aether.world.AetherWorldEngine;
import com.aether.world.WorldEngineConfig;

import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;


/**
 * Paper/Folia plugin entrypoint wiring {@link AetherSkyCore}, the world engine and optional compat bridges.
 */
public final class AetherSkyPlugin extends JavaPlugin {

    private final VoidChunkGenerator voidGenerator = new VoidChunkGenerator();
    private @Nullable AetherSkyCore core;

    @Override
    public void onEnable() {
        if (!AetherServiceHub.validateEnvironment(this)) {
            return;
        }
        try {
            this.core = new AetherSkyCore(this, this::selectWorldEngine);
            getComponentLogger().info("Runtime={} | World engine={} | Capabilities={}",
                    core.isFolia() ? "Folia" : "Paper", core.worldEdit().engineId(), core.worldEdit().capabilities());
            if (core.config().effectiveWorldEngine().mode() == CoreConfig.EngineMode.FAST
                    && core.worldEdit().capabilities().values().stream().anyMatch(status -> !"ACTIVE".equals(status))) {
                getComponentLogger().warn(
                        "world-engine.mode is FAST, but one or more accelerated capabilities fell back to compatible mode: {}",
                        core.worldEdit().capabilities());
            }

            core.startup();
            CompatHooksBridge.reconcile(
                    this,
                    core.placeholderRegistryImpl(),
                    core.messages(),
                    core.config().effectiveHooks()
            );
        } catch (Throwable ex) {
            getComponentLogger().error("Failed to enable AetherSky", ex);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        DeferredPluginHook.detachAll(this);
        CompatHooksBridge.unregisterAll();
        if (core != null) {
            core.shutdown();
            core = null;
        }
        AetherServiceHub.closePluginScope(this);
    }

    @Override
    public @Nullable ChunkGenerator getDefaultWorldGenerator(String worldName, @Nullable String id) {
        return voidGenerator;
    }

    private WorldEditEngine selectWorldEngine(AetherSkyCore core) {
        CoreConfig.WorldEngineSection cfg = core.config().effectiveWorldEngine();
        return new AetherWorldEditEngineAdapter(new AetherWorldEngine(
                this, core.executors().compute(), new WorldEngineConfig(
                        WorldEngineConfig.Mode.valueOf(cfg.mode().name()), cfg.writeChunksPerTick(),
                        cfg.clearChunksPerTick(), cfg.writeTimeBudgetMs(), cfg.clearTimeBudgetMs(),
                        cfg.schematicCacheSize(), cfg.clearCustomChunkData(), cfg.preservedChunkDataNamespaces() == null
                        ? Set.of() : Set.copyOf(cfg.preservedChunkDataNamespaces()))));
    }
}
