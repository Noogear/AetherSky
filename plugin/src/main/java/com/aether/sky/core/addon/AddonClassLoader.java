package com.aether.sky.core.addon;

import com.aether.extension.DagAddonClassLoader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * Factory creating isolated {@link DagAddonClassLoader} instances for AetherSky JAR addons.
 * Blocks host internals ({@code com.aether.sky.core.*}, {@code com.aether.sky.dist.*}) and
 * delegates shared libraries to the host from AetherLib.
 */
public final class AddonClassLoader {

    public static final List<String> BLOCKED_HOST_PREFIXES = List.of(
            "com.aether.sky.core.",
            "com.aether.sky.dist."
    );

    public static final List<String> PARENT_FIRST_PREFIXES = List.of(
            "com.aether.sky.api.",
            "com.aether.action.",
            "com.aether.command.",
            "com.aether.common.",
            "com.aether.config.",
            "com.aether.database.",
            "com.aether.economy.",
            "com.aether.extension.",
            "com.aether.gui.",
            "com.aether.hologram.",
            "com.aether.hook.",
            "com.aether.item.",
            "com.aether.loop.",
            "com.aether.math.",
            "com.aether.packet.",
            "com.aether.dialog.",
            "com.aether.protection.",
            "com.aether.runtime.",
            "com.aether.text.",
            "com.aether.world.",
            "net.momirealms.sparrow.ui.",
            "com.github.benmanes.caffeine.",
            "com.zaxxer.hikari.",
            "redis.clients.jedis."
    );

    private AddonClassLoader() {
    }

    public static DagAddonClassLoader create(
            String addonId,
            Path jarPath,
            ClassLoader parent,
            Collection<? extends ClassLoader> dependencyLoaders
    ) throws IOException {
        return new DagAddonClassLoader(
                addonId,
                jarPath,
                parent,
                BLOCKED_HOST_PREFIXES,
                PARENT_FIRST_PREFIXES,
                dependencyLoaders
        );
    }
}
