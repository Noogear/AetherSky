package com.aether.sky.dist;

import com.aether.hook.DeferredPluginHook;
import com.aether.kernel.AetherPlugin;
import com.aether.kernel.ComponentContext;
import com.aether.kernel.ComponentLifecycle;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.hook.compat.CompatHooksBridge;
import com.aether.sky.world.AetherWorldEditEngineAdapter;
import com.aether.world.AetherWorldEngine;
import com.aether.world.WorldEngineConfig;
import org.bukkit.generator.ChunkGenerator;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Paper/Folia component entrypoint wiring {@link AetherSkyCore}, world engine, and compat bridges.
 */
public final class AetherSkyPlugin extends AetherPlugin {

    private final VoidChunkGenerator voidGenerator = new VoidChunkGenerator();
    private @Nullable AetherSkyCore core;

    @Override
    protected List<Object> components() {
        return List.of(
                new CoreComponent(),
                new CompatComponent()
        );
    }

    private final class CoreComponent implements ComponentLifecycle.Enableable {
        @Override
        public void enable(ComponentContext ctx) throws Exception {
            core = new AetherSkyCore(AetherSkyPlugin.this, AetherSkyPlugin.this::selectWorldEngine, ctx.container());
            core.attachReloader(ctx.reloader());
            ctx.onReload(core::prepareReload);
            ctx.onClose(() -> {
                if (core != null) {
                    core.shutdown();
                    core = null;
                }
            });
            getComponentLogger().info("Runtime={} | World engine={} | Capabilities={}",
                    core.isFolia() ? "Folia" : "Paper", core.worldEdit().engineId(), core.worldEdit().capabilities());
            if (core.config().effectiveWorldEngine().mode() == CoreConfig.EngineMode.FAST
                    && core.worldEdit().capabilities().values().stream().anyMatch(status -> !"ACTIVE".equals(status))) {
                getComponentLogger().warn(
                        "world-engine.mode is FAST, but one or more accelerated capabilities fell back to compatible mode: {}",
                        core.worldEdit().capabilities());
            }
            core.startup();
            ctx.registerDiagnostics("sky", () -> Map.of(
                    "runtime", core != null && core.isFolia() ? "Folia" : "Paper",
                    "worldEngine", core == null ? "none" : core.worldEdit().engineId(),
                    "islands", core == null ? 0 : core.spatial().allActiveIslands().size(),
                    "addons", core == null ? 0 : core.addons().addons().size()
            ));
        }
    }

    private final class CompatComponent implements ComponentLifecycle.PostEnableable {
        @Override
        public void postEnable(ComponentContext ctx) {
            ctx.onClose(() -> {
                DeferredPluginHook.detachAll(AetherSkyPlugin.this);
                CompatHooksBridge.unregisterAll();
            });
            CompatHooksBridge.reconcile(AetherSkyPlugin.this, core.config().effectiveHooks());
        }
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
