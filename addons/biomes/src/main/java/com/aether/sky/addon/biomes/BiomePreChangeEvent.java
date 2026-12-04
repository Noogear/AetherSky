package com.aether.sky.addon.biomes;

import com.aether.sky.api.island.Island;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Cancellable pre-mutation event fired by {@code AS-Biomes} before applying a biome change.
 * Explicitly carries {@link BiomeChangeCause}, {@link BiomeScope}, {@link BiomeBounds}, and cost
 * so listeners can cleanly distinguish player, admin, and system operations.
 */
public final class BiomePreChangeEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Island island;
    private final World.Environment environment;
    private final BiomeScope scope;
    private final BiomeBounds bounds;
    private final BiomeChangeCause cause;
    private final @Nullable UUID actorId;
    private @Nullable Biome biome;
    private NamespacedKey biomeKey;
    private double cost;
    private boolean cancelled;
    private @Nullable String cancelReason;

    public BiomePreChangeEvent(
            Island island,
            World.Environment environment,
            BiomeScope scope,
            BiomeBounds bounds,
            BiomeChangeCause cause,
            @Nullable UUID actorId,
            @Nullable Biome biome,
            NamespacedKey biomeKey,
            double cost,
            boolean async
    ) {
        super(async);
        this.island = Objects.requireNonNull(island, "island");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        this.cause = Objects.requireNonNull(cause, "cause");
        this.actorId = actorId;
        this.biome = biome;
        this.biomeKey = Objects.requireNonNull(biomeKey, "biomeKey");
        this.cost = Math.max(0.0, cost);
    }

    public Island island() { return island; }
    public World.Environment environment() { return environment; }
    public BiomeScope scope() { return scope; }
    public BiomeBounds bounds() { return bounds; }
    public BiomeChangeCause cause() { return cause; }
    public @Nullable UUID actorId() { return actorId; }
    public @Nullable Biome biome() { return biome; }
    public NamespacedKey biomeKey() { return biomeKey; }
    public double cost() { return cost; }

    public void setBiome(@Nullable Biome biome, NamespacedKey biomeKey) {
        this.biome = biome;
        this.biomeKey = Objects.requireNonNull(biomeKey, "biomeKey");
    }

    public void setCost(double cost) {
        this.cost = Math.max(0.0, cost);
    }

    public @Nullable String cancelReason() { return cancelReason; }

    public void setCancelReason(@Nullable String cancelReason) {
        this.cancelReason = cancelReason;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
