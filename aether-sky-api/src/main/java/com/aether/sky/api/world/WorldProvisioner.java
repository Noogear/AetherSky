package com.aether.sky.api.world;

import org.bukkit.World;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Abstracts world lookup and creation across Paper (dynamic) and Folia (pre-configured worlds).
 */
public interface WorldProvisioner {

    boolean supportsDynamicWorlds();

    CompletableFuture<World> ensureWorld(WorldSpec spec);

    Optional<World> getWorld(String worldName);
}
