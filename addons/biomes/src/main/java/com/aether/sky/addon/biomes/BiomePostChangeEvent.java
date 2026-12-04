package com.aether.sky.addon.biomes;

import com.aether.sky.api.island.Island;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Post-mutation event fired by {@code AS-Biomes} after a biome change completes successfully.
 */
public final class BiomePostChangeEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Island island;
    private final World.Environment environment;
    private final BiomeScope scope;
    private final BiomeBounds bounds;
    private final BiomeChangeCause cause;
    private final @Nullable UUID actorId;
    private final NamespacedKey biomeKey;
    private final String backendId;
    private final int chunksUpdated;
    private final long elapsedMillis;

    public BiomePostChangeEvent(
            Island island,
            World.Environment environment,
            BiomeScope scope,
            BiomeBounds bounds,
            BiomeChangeCause cause,
            @Nullable UUID actorId,
            NamespacedKey biomeKey,
            String backendId,
            int chunksUpdated,
            long elapsedMillis,
            boolean async
    ) {
        super(async);
        this.island = island;
        this.environment = environment;
        this.scope = scope;
        this.bounds = bounds;
        this.cause = cause;
        this.actorId = actorId;
        this.biomeKey = biomeKey;
        this.backendId = backendId;
        this.chunksUpdated = chunksUpdated;
        this.elapsedMillis = elapsedMillis;
    }

    public Island island() { return island; }
    public World.Environment environment() { return environment; }
    public BiomeScope scope() { return scope; }
    public BiomeBounds bounds() { return bounds; }
    public BiomeChangeCause cause() { return cause; }
    public @Nullable UUID actorId() { return actorId; }
    public NamespacedKey biomeKey() { return biomeKey; }
    public String backendId() { return backendId; }
    public int chunksUpdated() { return chunksUpdated; }
    public long elapsedMillis() { return elapsedMillis; }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
