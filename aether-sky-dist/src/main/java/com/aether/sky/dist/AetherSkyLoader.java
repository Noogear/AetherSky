package com.aether.sky.dist;

import io.papermc.paper.plugin.loader.PluginClasspathBuilder;
import io.papermc.paper.plugin.loader.PluginLoader;
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.repository.RemoteRepository;

/**
 * Downloads JDBC drivers and HikariCP via Paper's runtime {@link MavenLibraryResolver}
 * so the distributed AetherSky JAR remains lean and conflict-free.
 */
@SuppressWarnings("UnstableApiUsage")
public final class AetherSkyLoader implements PluginLoader {

    @Override
    public void classloader(PluginClasspathBuilder classpathBuilder) {
        MavenLibraryResolver resolver = new MavenLibraryResolver();
        String centralUrl = resolveCentralMirrorUrl();
        resolver.addRepository(new RemoteRepository.Builder(
                "central",
                "default",
                centralUrl
        ).build());

        resolver.addDependency(new Dependency(new DefaultArtifact("com.zaxxer:HikariCP:6.2.1"), null));
        resolver.addDependency(new Dependency(new DefaultArtifact("org.xerial:sqlite-jdbc:3.49.1.0"), null));
        resolver.addDependency(new Dependency(new DefaultArtifact("org.mariadb.jdbc:mariadb-java-client:3.5.1"), null));
        resolver.addDependency(new Dependency(new DefaultArtifact("org.postgresql:postgresql:42.7.5"), null));

        classpathBuilder.addLibrary(resolver);
    }

    private static String resolveCentralMirrorUrl() {
        try {
            Object value = MavenLibraryResolver.class.getField("MAVEN_CENTRAL_DEFAULT_MIRROR").get(null);
            if (value instanceof String url && !url.isBlank()) {
                return url;
            }
        } catch (ReflectiveOperationException ignored) {
            // Paper 1.21.4 does not expose MAVEN_CENTRAL_DEFAULT_MIRROR
        }
        return "https://repo1.maven.org/maven2/";
    }
}
