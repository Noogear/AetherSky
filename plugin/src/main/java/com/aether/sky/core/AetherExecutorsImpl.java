package com.aether.sky.core;

import com.aether.loop.BackgroundIoExecutor;
import com.aether.sky.api.AetherExecutors;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * IO and compute executor pools backed by AetherLib's {@link BackgroundIoExecutor}.
 */
public final class AetherExecutorsImpl implements AetherExecutors {

    private final BackgroundIoExecutor ioPool;
    private final ExecutorService computePool;

    public AetherExecutorsImpl(int ioThreads, int computeThreads) {
        this.ioPool = new BackgroundIoExecutor("AetherSky-IO", Math.max(1, ioThreads));
        this.computePool = Executors.newFixedThreadPool(Math.max(1, computeThreads),
                Thread.ofPlatform().daemon().name("AetherSky-Compute-", 1).factory());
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
        computePool.shutdown();
        try {
            if (!computePool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)) computePool.shutdownNow();
        } catch (InterruptedException _) {
            computePool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        ioPool.shutdownAndAwait(10_000L);
    }
}
