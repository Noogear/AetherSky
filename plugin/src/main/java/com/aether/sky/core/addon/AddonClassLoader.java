package com.aether.sky.core.addon;

import com.aether.extension.DagAddonClassLoader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * Factory creating isolated {@link DagAddonClassLoader} instances for AetherSky JAR addons.
 * Blocks host internals ({@code com.aether.sky.core.*}, {@code com.aether.sky.dist.*}) and
 * delegates parent-first only for standard platform &amp; un-relocated API packages (no {@code com.aether.sky.libs.*}
 * relocation leakage), while enabling explicit DAG class delegation across {@code depend}/{@code softDepend} addons.
 */
public final class AddonClassLoader {

    public static final List<String> BLOCKED_HOST_PREFIXES = List.of(
            "com.aether.sky.core.",
            "com.aether.sky.dist."
    );

    public static final List<String> EXTRA_PARENT_FIRST_PREFIXES = List.of(
            "com.aether.sky.api."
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
                EXTRA_PARENT_FIRST_PREFIXES,
                dependencyLoaders
        );
    }
}
