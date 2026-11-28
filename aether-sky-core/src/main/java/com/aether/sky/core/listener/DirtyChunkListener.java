package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.core.island.IslandImpl;
import com.aether.sky.core.storage.HikariStorageEngine;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.Optional;

/**
 * Tracks modified chunks on islands so island resets/deletions skip empty void chunks.
 */
public final class DirtyChunkListener implements Listener {

    private final SpatialIndex spatial;
    private final HikariStorageEngine storage;

    public DirtyChunkListener(SpatialIndex spatial, HikariStorageEngine storage) {
        this.spatial = spatial;
        this.storage = storage;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        mark(event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        mark(event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent event) {
        mark(event.getLocation());
    }

    private void mark(Location loc) {
        if (loc.getWorld() == null) {
            return;
        }
        Optional<Island> isl = spatial.getIslandAt(loc);
        if (isl.isPresent() && isl.get() instanceof IslandImpl impl) {
            Chunk chunk = loc.getChunk();
            if (!impl.dirtyChunks().isDirty(loc.getWorld().getName(), chunk.getX(), chunk.getZ())) {
                impl.dirtyChunks().markDirty(loc.getWorld().getName(), chunk.getX(), chunk.getZ());
                storage.queueDirtyChunksWrite(impl);
            }
        }
    }
}
