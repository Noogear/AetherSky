package com.aether.sky.core;

import com.aether.runtime.executor.BackgroundIoExecutor;
import com.aether.sky.api.AetherExecutors;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Paper/Folia runtime facade delegating to {@link com.aether.runtime.PaperRuntime} and
 * {@link BackgroundIoExecutor}.
 */
public final class PaperRuntime {

    private PaperRuntime() {
    }

    public static boolean isFolia() {
        return com.aether.runtime.PaperRuntime.isFolia();
    }

    public static boolean isCurrentThreadAsync() {
        return com.aether.runtime.PaperRuntime.isCurrentThreadAsync();
    }

    public static void callEvent(Event event) {
        com.aether.runtime.PaperRuntime.callEvent(event);
    }

    public static void callEventAsync(@Nullable Plugin plugin, Supplier<? extends Event> eventSupplier) {
        com.aether.runtime.PaperRuntime.callEventAsync(plugin, eventSupplier);
    }

    public static final class AetherExecutorsImpl implements AetherExecutors {
        private final BackgroundIoExecutor ioPool;
        private final BackgroundIoExecutor computePool;

        public AetherExecutorsImpl(int ioThreads, int computeThreads) {
            this.ioPool = new BackgroundIoExecutor("AetherSky-IO", Math.max(1, ioThreads));
            this.computePool = new BackgroundIoExecutor("AetherSky-Compute", Math.max(1, computeThreads));
        }

        @Override
        public Executor io() {
            return ioPool;
        }

        @Override
        public Executor compute() {
            return computePool;
        }

        public void shutdown() {
            computePool.shutdownAndAwait(10_000L);
            ioPool.shutdownAndAwait(10_000L);
        }
    }
}
