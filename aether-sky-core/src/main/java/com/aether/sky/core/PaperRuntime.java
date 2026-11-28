package com.aether.sky.core;

import com.aether.sky.api.AetherExecutors;
import io.papermc.paper.ServerBuildInfo;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Paper/Folia runtime detection and dedicated off-thread executors.
 */
public final class PaperRuntime {

    private static final boolean FOLIA = detectFolia();

    private PaperRuntime() {
    }

    private static boolean detectFolia() {
        try {
            if (ServerBuildInfo.buildInfo().isBrandCompatible(Key.key("papermc", "folia"))) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    public static boolean isFolia() {
        return FOLIA;
    }

    public static boolean isCurrentThreadAsync() {
        return Bukkit.getServer() != null && !Bukkit.isPrimaryThread();
    }

    public static void callEvent(Event event) {
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().callEvent(event);
        }
    }

    /**
     * Dispatches an asynchronous Paper event safely regardless of whether the caller is on the main
     * thread, a Folia region thread, or an async worker. No-op in unit tests without a Bukkit server.
     */
    public static void callEventAsync(@Nullable Plugin plugin, Supplier<? extends Event> eventSupplier) {
        Objects.requireNonNull(eventSupplier, "eventSupplier");
        if (Bukkit.getServer() == null) {
            return;
        }
        if (plugin != null && !plugin.isEnabled()) {
            return;
        }
        if (plugin != null) {
            Bukkit.getAsyncScheduler().runNow(plugin, task -> {
                Event event = eventSupplier.get();
                if (event != null && Bukkit.getServer() != null) {
                    Bukkit.getPluginManager().callEvent(event);
                }
            });
            return;
        }
        if (isCurrentThreadAsync()) {
            Event event = eventSupplier.get();
            if (event != null) {
                Bukkit.getPluginManager().callEvent(event);
            }
        }
    }

    public static final class AetherExecutorsImpl implements AetherExecutors {
        private final ExecutorService ioPool;
        private final ExecutorService computePool;

        public AetherExecutorsImpl(int ioThreads, int computeThreads) {
            this.ioPool = newNamedPool("AetherSky-IO", Math.max(1, ioThreads));
            this.computePool = newNamedPool("AetherSky-Compute", Math.max(1, computeThreads));
        }

        private static ExecutorService newNamedPool(String prefix, int threads) {
            AtomicInteger counter = new AtomicInteger(1);
            return Executors.newFixedThreadPool(threads, r -> {
                Thread t = new Thread(r, prefix + "-" + counter.getAndIncrement());
                t.setDaemon(true);
                return t;
            });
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
            shutdownPool(computePool);
            shutdownPool(ioPool);
        }

        private static void shutdownPool(ExecutorService pool) {
            pool.shutdown();
            try {
                if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException ex) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
