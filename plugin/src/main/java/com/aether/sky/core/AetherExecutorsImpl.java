package com.aether.sky.core;

import com.aether.runtime.executor.BackgroundIoExecutor;
import com.aether.sky.api.AetherExecutors;

import java.util.concurrent.Executor;

/**
 * IO and compute executor pools backed by AetherLib's {@link BackgroundIoExecutor}.
 */
public final class AetherExecutorsImpl implements AetherExecutors {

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
