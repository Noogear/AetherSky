package com.aether.sky.dist;

import com.aether.hook.DeferredPluginHook;
import com.aether.runtime.PaperRuntime;
import com.aether.sky.api.world.PasteResult;
import com.aether.sky.api.world.SchematicCaptureOptions;
import com.aether.sky.api.world.SchematicPasteOptions;
import com.aether.sky.api.world.WorldEditEngine;
import com.aether.sky.core.AetherSkyCore;
import com.aether.sky.core.config.CoreConfig;
import com.aether.sky.core.world.VoidChunkGenerator;
import com.aether.sky.hook.compat.CompatHooksBridge;
import com.aether.sky.world.fawe.FaweWorldEditEngine;
import com.aether.sky.world.nativeengine.NativeFoliaWorldEngine;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Paper/Folia plugin entrypoint wiring {@link AetherSkyCore}, dual world-edit engines
 * (with deferred FAWE mounting for {@code load: STARTUP}), and optional compat bridges.
 */
public final class AetherSkyPlugin extends JavaPlugin {

    private final VoidChunkGenerator voidGenerator = new VoidChunkGenerator();
    private @Nullable AetherSkyCore core;

    @Override
    public void onEnable() {
        try {
            this.core = new AetherSkyCore(this, this::selectWorldEngine);
            getComponentLogger().info("Runtime={} | Selected WorldEditEngine={}",
                    core.isFolia() ? "Folia" : "Paper", core.worldEdit().engineId());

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
    }

    @Override
    public @Nullable ChunkGenerator getDefaultWorldGenerator(String worldName, @Nullable String id) {
        return voidGenerator;
    }

    private WorldEditEngine selectWorldEngine(AetherSkyCore core) {
        CoreConfig.WorldEngineSection cfg = core.config().worldEngine();
        boolean faweEnabled = Bukkit.getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
        boolean faweInstalled = faweEnabled || Bukkit.getPluginManager().getPlugin("FastAsyncWorldEdit") != null;
        boolean folia = PaperRuntime.isFolia();

        return switch (cfg.mode()) {
            case NATIVE_FOLIA -> new NativeFoliaWorldEngine(
                    this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
            case FAWE_ONLY -> {
                if (faweEnabled) {
                    yield new FaweWorldEditEngine(
                            core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this);
                }
                if (!faweInstalled) {
                    throw new IllegalStateException("world-engine.mode is FAWE_ONLY, but FastAsyncWorldEdit is not installed.");
                }
                // load: STARTUP runs before POSTWORLD plugins enable; hold a swappable proxy until FAWE enables.
                NativeFoliaWorldEngine fallback = new NativeFoliaWorldEngine(
                        this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
                SwappableWorldEditEngine proxy = new SwappableWorldEditEngine(fallback);
                DeferredPluginHook.whenEnabled(this, "FastAsyncWorldEdit", () -> {
                    proxy.swap(new FaweWorldEditEngine(
                            core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this));
                    getComponentLogger().info("Mounted FaweWorldEditEngine after FastAsyncWorldEdit enabled.");
                });
                yield proxy;
            }
            case AUTO -> {
                if (faweEnabled && (!folia || cfg.allowFaweOnFolia())) {
                    yield new FaweWorldEditEngine(
                            core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this);
                }
                if (faweInstalled && folia && !cfg.allowFaweOnFolia()) {
                    getComponentLogger().warn("FAWE detected on Folia, falling back to NativeFoliaWorldEngine "
                            + "(set world-engine.allow-fawe-on-folia: true only if using a Folia-patched FAWE fork).");
                    yield new NativeFoliaWorldEngine(
                            this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
                }
                NativeFoliaWorldEngine nativeEngine = new NativeFoliaWorldEngine(
                        this, core.executors(), cfg.nativeChunksPerTick(), cfg.clipboardCacheSize(), cfg.nativePasteTimeBudgetMs());
                if (faweInstalled && (!folia || cfg.allowFaweOnFolia())) {
                    SwappableWorldEditEngine proxy = new SwappableWorldEditEngine(nativeEngine);
                    DeferredPluginHook.whenEnabled(this, "FastAsyncWorldEdit", () -> {
                        try {
                            proxy.swap(new FaweWorldEditEngine(
                                    core.executors(), folia, cfg.allowFaweOnFolia(), cfg.clipboardCacheSize(), this));
                            getComponentLogger().info("Upgraded WorldEditEngine -> FAWE after FastAsyncWorldEdit enabled.");
                        } catch (Throwable ex) {
                            getComponentLogger().warn("Failed to upgrade WorldEditEngine to FAWE; keeping NativeFoliaWorldEngine: {}",
                                    String.valueOf(ex.getMessage()));
                        }
                    });
                    yield proxy;
                }
                yield nativeEngine;
            }
        };
    }

    private static final class SwappableWorldEditEngine implements WorldEditEngine {
        private volatile WorldEditEngine delegate;

        private SwappableWorldEditEngine(WorldEditEngine initial) {
            this.delegate = initial;
        }

        private void swap(WorldEditEngine next) {
            this.delegate = next;
        }

        @Override
        public String engineId() {
            return delegate.engineId();
        }

        @Override
        public boolean isFoliaSafe() {
            return delegate.isFoliaSafe();
        }

        @Override
        public CompletableFuture<PasteResult> paste(
                Path schematicFile,
                World world,
                int originX,
                int originY,
                int originZ,
                SchematicPasteOptions options
        ) {
            return delegate.paste(schematicFile, world, originX, originY, originZ, options);
        }

        @Override
        public CompletableFuture<Void> clearRegion(
                World world,
                int minBlockX,
                int maxBlockX,
                int minBlockZ,
                int maxBlockZ,
                @Nullable Collection<Long> dirtyChunks
        ) {
            return delegate.clearRegion(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ, dirtyChunks);
        }

        @Override
        public CompletableFuture<Void> setBiome(
                World world,
                int minBlockX,
                int maxBlockX,
                int minBlockZ,
                int maxBlockZ,
                Biome biome
        ) {
            return delegate.setBiome(world, minBlockX, maxBlockX, minBlockZ, maxBlockZ, biome);
        }

        @Override
        public CompletableFuture<Void> captureRegion(
                World world,
                int minBlockX,
                int minBlockY,
                int minBlockZ,
                int maxBlockX,
                int maxBlockY,
                int maxBlockZ,
                Path targetFile
        ) {
            return delegate.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, targetFile);
        }

        @Override
        public CompletableFuture<Void> captureRegion(
                World world,
                int minBlockX,
                int minBlockY,
                int minBlockZ,
                int maxBlockX,
                int maxBlockY,
                int maxBlockZ,
                Path targetFile,
                SchematicCaptureOptions options
        ) {
            return delegate.captureRegion(world, minBlockX, minBlockY, minBlockZ, maxBlockX, maxBlockY, maxBlockZ, targetFile, options);
        }

        @Override
        public CompletableFuture<List<PreviewBlock>> readPreviewBlocks(Path schematicFile, int maxBlocks) {
            return delegate.readPreviewBlocks(schematicFile, maxBlocks);
        }

        @Override
        public CompletableFuture<Map<String, Integer>> analyzeBlockCounts(Path schematicFile) {
            return delegate.analyzeBlockCounts(schematicFile);
        }

        @Override
        public void invalidateCache() {
            delegate.invalidateCache();
        }
    }
}
