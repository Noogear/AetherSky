package com.aether.sky.core.addon;

import com.aether.extension.DagAddonClassLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class AddonClassLoaderTest {

    @Test
    void modularModeResolvesSiblingAddonClassesAcrossDagDependencies(@TempDir Path tempDir) throws Exception {
        Path jarB = buildSingleClassJar(tempDir, "addon-b.jar",
                "com.aether.sky.addon.sampleb", "SharedService",
                "package com.aether.sky.addon.sampleb; public final class SharedService { public static String ping() { return \"pong\"; } }");
        Path jarA = buildSingleClassJar(tempDir, "addon-a.jar",
                "com.aether.sky.addon.samplea", "Consumer",
                "package com.aether.sky.addon.samplea; public final class Consumer { public static String call(ClassLoader cl) throws Exception { return (String) cl.loadClass(\"com.aether.sky.addon.sampleb.SharedService\").getMethod(\"ping\").invoke(null); } }");

        ClassLoader host = AddonClassLoaderTest.class.getClassLoader();
        try (DagAddonClassLoader loaderB = new DagAddonClassLoader("sampleb", jarB, host,
                     AddonManagerImpl.BLOCKED_HOST_PREFIXES, AddonManagerImpl.PARENT_FIRST_PREFIXES, List.of());
             DagAddonClassLoader loaderA = new DagAddonClassLoader("samplea", jarA, host,
                     AddonManagerImpl.BLOCKED_HOST_PREFIXES, AddonManagerImpl.PARENT_FIRST_PREFIXES, List.of(loaderB))) {
            Class<?> consumer = loaderA.loadClass("com.aether.sky.addon.samplea.Consumer");
            Object result = consumer.getMethod("call", ClassLoader.class).invoke(null, loaderA);
            assertEquals("pong", result);
            assertSame(loaderB.loadClass("com.aether.sky.addon.sampleb.SharedService"),
                    loaderA.loadClass("com.aether.sky.addon.sampleb.SharedService"));
            assertThrows(ClassNotFoundException.class,
                    () -> loaderA.loadClass("com.aether.sky.core.AetherSkyCore"));
        }
    }

    private static Path buildSingleClassJar(Path tempDir, String jarName, String pkg, String className, String source)
            throws IOException {
        Path srcRoot = tempDir.resolve(jarName + "-src");
        Path outRoot = tempDir.resolve(jarName + "-out");
        Path pkgDir = srcRoot.resolve(pkg.replace('.', '/'));
        Files.createDirectories(pkgDir);
        Files.createDirectories(outRoot);
        Path javaFile = pkgDir.resolve(className + ".java");
        Files.writeString(javaFile, source);
        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK compiler must be available for test");
        int code = compiler.run(null, null, null, "-d", outRoot.toString(), javaFile.toString());
        assertEquals(0, code, "Failed to compile synthetic addon class " + className);
        Path jarPath = tempDir.resolve(jarName);
        String entryName = pkg.replace('.', '/') + "/" + className + ".class";
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
            jos.putNextEntry(new JarEntry(entryName));
            jos.write(Files.readAllBytes(outRoot.resolve(entryName)));
            jos.closeEntry();
        }
        return jarPath;
    }
}
