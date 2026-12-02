package com.aether.sky.core.addon;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

/**
 * Isolated classloader per JAR addon blocking access to internal {@code com.aether.sky.core.*} classes
 * while delegating {@code com.aether.sky.api.*}, {@code com.aether.config.*}, and Paper APIs to the parent.
 */
public final class AddonClassLoader extends URLClassLoader {

    public AddonClassLoader(Path jarPath, ClassLoader parent) throws IOException {
        super(new URL[]{jarPath.toUri().toURL()}, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (name.startsWith("com.aether.sky.core.")) {
            throw new ClassNotFoundException("Addons may not access AetherSky internal class: " + name);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
            // Prefer parent for API, config, relocated GUI/Sparrow, Bukkit/Paper, Adventure, and JDK classes
            if (name.startsWith("java.")
                    || name.startsWith("javax.")
                    || name.startsWith("com.aether.sky.api.")
                    || name.startsWith("com.aether.config.")
                    || name.startsWith("com.aether.sky.libs.aether.command.")
                    || name.startsWith("com.aether.sky.libs.aether.item.")
                    || name.startsWith("com.aether.sky.libs.aether.gui.")
                    || name.startsWith("com.aether.sky.libs.sparrow.ui.")
                    || name.startsWith("org.bukkit.")
                    || name.startsWith("io.papermc.")
                    || name.startsWith("net.kyori.")
                    || name.startsWith("com.mojang.brigadier.")
                    || name.startsWith("org.slf4j.")) {
                return super.loadClass(name, resolve);
            }
            try {
                Class<?> local = findClass(name);
                if (resolve) {
                    resolveClass(local);
                }
                return local;
            } catch (ClassNotFoundException ignored) {
                return super.loadClass(name, resolve);
            }
        }
    }
}
