package org.maxgamer.quickshop.test;

public final class Trade {
    public static void execute(Runnable listener, Runnable transaction) {
        listener.run();
        transaction.run();
    }
}
