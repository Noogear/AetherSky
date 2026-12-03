package com.aether.sky.dist;

import com.aether.database.DatabaseMavenArtifacts;
import com.aether.runtime.loader.AbstractAetherPluginLoader;
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver;

/**
 * Paper PluginLoader used by the {@code -slim} distribution of AetherSky.
 */
@SuppressWarnings("UnstableApiUsage")
public final class AetherSkyLoader extends AbstractAetherPluginLoader {

    @Override
    protected void configureLibraries(MavenLibraryResolver resolver) {
        addArtifactExcludingSlf4j(resolver, DatabaseMavenArtifacts.HIKARI);
        addArtifacts(resolver, DatabaseMavenArtifacts.ALL_SQL_DRIVERS);
    }
}
