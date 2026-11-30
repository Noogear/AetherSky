package com.aether.sky.api.event;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.world.PasteResult;
import org.bukkit.World;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/**
 * Fired asynchronously or on region completion after a schematic has been pasted for an island.
 */
public final class IslandSchematicPasteEvent extends IslandEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Path schematicFile;
    private final @Nullable String bundleId;
    private final World.Environment environment;
    private final IslandPoint origin;
    private final PasteResult result;

    public IslandSchematicPasteEvent(
            Island island,
            Path schematicFile,
            @Nullable String bundleId,
            World.Environment environment,
            IslandPoint origin,
            PasteResult result,
            boolean async
    ) {
        super(island, async);
        this.schematicFile = schematicFile;
        this.bundleId = bundleId;
        this.environment = environment;
        this.origin = origin;
        this.result = result;
    }

    public Path schematicFile() {
        return schematicFile;
    }

    public @Nullable String bundleId() {
        return bundleId;
    }

    public World.Environment environment() {
        return environment;
    }

    public IslandPoint origin() {
        return origin;
    }

    public PasteResult result() {
        return result;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
