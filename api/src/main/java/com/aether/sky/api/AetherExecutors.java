package com.aether.sky.api;

import java.util.concurrent.Executor;

/**
 * Dedicated off-thread executors for blocking database I/O and CPU-bound spatial/schematic work,
 * preventing starvation of {@code ForkJoinPool.commonPool()}.
 */
public interface AetherExecutors {

    Executor io();

    Executor compute();
}
