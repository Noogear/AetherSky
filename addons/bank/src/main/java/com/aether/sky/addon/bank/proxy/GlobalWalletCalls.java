package com.aether.sky.addon.bank.proxy;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class GlobalWalletCalls implements AutoCloseable {
    private final Plugin plugin;
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, task -> {
        var thread = new Thread(task, "AS-Bank-wallet-queue");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Queued<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public GlobalWalletCalls(Plugin plugin) {
        this.plugin = plugin;
        deadlines.setRemoveOnCancelPolicy(true);
    }

    <T> T await(Supplier<T> call, T failure, long timeout) {
        var queued = enqueue(call, failure);
        try {
            return queued.result.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            queued.abort();
            return completedWrite(queued);
        } catch (InterruptedException ex) {
            queued.abort();
            Thread.currentThread().interrupt();
            return completedWrite(queued);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof Error error) throw error;
            return failure;
        }
    }

    private static <T> T completedWrite(Queued<T> queued) {
        try {
            return queued.result.join();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof Error error) throw error;
            return queued.failure;
        }
    }

    public <T> CompletableFuture<T> submit(Supplier<T> call, T failure, long timeout) {
        var queued = enqueue(call, failure);
        if (!queued.result.isDone()) {
            try {
                var timeoutTask = deadlines.schedule(queued::abort, timeout, TimeUnit.MILLISECONDS);
                queued.result.whenComplete((value, error) -> timeoutTask.cancel(false));
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                queued.abort();
            }
        }
        return queued.result;
    }

    private <T> Queued<T> enqueue(Supplier<T> call, T failure) {
        var queued = new Queued<>(failure);
        if (closed || !plugin.isEnabled()) {
            queued.abort();
            return queued;
        }
        pending.add(queued);
        queued.result.whenComplete((value, error) -> pending.remove(queued));
        if (closed || !plugin.isEnabled()) {
            queued.abort();
            return queued;
        }
        try {
            Bukkit.getGlobalRegionScheduler().run(plugin, ignored -> queued.run(call));
        } catch (RuntimeException ex) {
            queued.abort();
            plugin.getLogger().fine("Global wallet scheduler rejected a queued write: " + ex);
        }
        return queued;
    }

    private static final class Queued<T> {
        final AtomicBoolean claimed = new AtomicBoolean();
        final CompletableFuture<T> result = new CompletableFuture<>() {
            @Override public boolean cancel(boolean mayInterruptIfRunning) {
                return claimed.compareAndSet(false, true) && super.cancel(false);
            }
        };
        final T failure;

        Queued(T failure) { this.failure = failure; }

        void run(Supplier<T> call) {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                result.complete(call.get());
            } catch (Throwable ex) {
                result.completeExceptionally(ex);
            }
        }

        void abort() {
            // Reporting failure is safe only while no provider call has started.
            if (claimed.compareAndSet(false, true)) result.complete(failure);
        }
    }

    @Override public void close() {
        closed = true;
        pending.forEach(Queued::abort);
        deadlines.shutdownNow();
    }
}
