package com.aether.sky.core.world;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;

/**
 * Runtime-detected bridge for Folia forks (Canvas, Luminol) that expose async or dynamic
 * multi-world creation APIs unavailable in upstream Folia.
 */
final class FoliaWorldForkBridge {

    private FoliaWorldForkBridge() {
    }

    static boolean isSupportedFork() {
        return hasClass("io.canvasmc.canvas.CanvasConfig")
                || hasClass("io.canvasmc.canvas.region.WorldRegionizer")
                || hasClass("me.earthme.luminol.config.LuminolConfig")
                || findServerCreateWorldAsync() != null;
    }

    @SuppressWarnings("unchecked")
    static @Nullable CompletableFuture<World> tryCreateWorldAsync(WorldCreator creator) {
        // 1. Canvas / Paper-fork Server#createWorldAsync(WorldCreator)
        Method asyncMethod = findServerCreateWorldAsync();
        if (asyncMethod != null) {
            try {
                Object res = asyncMethod.invoke(Bukkit.getServer(), creator);
                if (res instanceof CompletableFuture<?> cf) {
                    return (CompletableFuture<World>) cf;
                }
            } catch (Throwable ignored) {
            }
        }
        // 2. Luminol dynamic world creation when Luminol runtime is present
        if (hasClass("me.earthme.luminol.config.LuminolConfig")) {
            try {
                World created = Bukkit.createWorld(creator);
                if (created != null) {
                    return CompletableFuture.completedFuture(created);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static @Nullable Method findServerCreateWorldAsync() {
        try {
            return Bukkit.getServer().getClass().getMethod("createWorldAsync", WorldCreator.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hasClass(String fqcn) {
        try {
            Class.forName(fqcn, false, FoliaWorldForkBridge.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
