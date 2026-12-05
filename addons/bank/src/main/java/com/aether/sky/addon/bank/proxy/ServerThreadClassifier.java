package com.aether.sky.addon.bank.proxy;

import org.bukkit.Bukkit;

import java.util.List;

final class ServerThreadClassifier {
    enum ThreadKind { GLOBAL_OR_PRIMARY, FOLIA_REGION_TICK, ASYNC_WORKER }

    private static final Class<?> TICK_THREAD = tickThreadType();

    private ServerThreadClassifier() {}

    static ThreadKind classify(boolean folia) {
        if (Bukkit.getServer() == null || Bukkit.isGlobalTickThread()) return ThreadKind.GLOBAL_OR_PRIMARY;
        if (folia) {
            // Folia's isPrimaryThread can be true on any ticking region.
            if (TICK_THREAD != null && TICK_THREAD.isInstance(Thread.currentThread()) || Bukkit.isPrimaryThread()) {
                return ThreadKind.FOLIA_REGION_TICK;
            }
        } else if (Bukkit.isPrimaryThread()) {
            return ThreadKind.GLOBAL_OR_PRIMARY;
        }
        return ThreadKind.ASYNC_WORKER;
    }

    private static Class<?> tickThreadType() {
        ClassLoader serverLoader = Bukkit.getServer() == null ? ServerThreadClassifier.class.getClassLoader()
                : Bukkit.getServer().getClass().getClassLoader();
        for (String name : List.of("ca.spottedleaf.moonrise.common.util.TickThread", "io.papermc.paper.util.TickThread",
                "io.papermc.paper.threadedregions.TickThread")) {
            try {
                return Class.forName(name, false, serverLoader);
            } catch (ClassNotFoundException ignored) {
                // Try the other Paper/Folia package.
            }
        }
        return null;
    }
}
