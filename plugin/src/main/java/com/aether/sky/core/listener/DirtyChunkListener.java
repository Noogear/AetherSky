package com.aether.sky.core.listener;

import com.aether.sky.api.island.SpatialIndex;
import com.aether.sky.core.island.IslandImpl;
import io.papermc.paper.event.entity.EntityConstructEvent;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.world.StructureGrowEvent;

/**
 * Tracks modified chunks on islands so island resets/deletions skip empty void chunks.
 */
public final class DirtyChunkListener implements Listener {

    private final SpatialIndex spatial;

    public DirtyChunkListener(SpatialIndex spatial) {
        this.spatial = spatial;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        mark(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        mark(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent event) {
        Location origin = event.getLocation();
        mark(origin.getWorld(), origin.getBlockX() >> 4, origin.getBlockZ() >> 4);
        for (var state : event.getBlocks()) {
            int chunkX = state.getX() >> 4, chunkZ = state.getZ() >> 4;
            if (chunkX != origin.getBlockX() >> 4 || chunkZ != origin.getBlockZ() >> 4) {
                mark(state.getWorld(), chunkX, chunkZ);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        markCrossing(event.getBlock(), event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent event) {
        mark(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        mark(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        event.getBlocks().forEach(block -> markCrossing(block, block.getRelative(event.getDirection())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        event.getBlocks().forEach(block -> markCrossing(block, block.getRelative(event.getDirection().getOppositeFace())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        mark(event.getEntity().getLocation().getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityConstruct(EntityConstructEvent event) {
        mark(event.getEntity().getLocation().getBlock());
        event.getBlocks().forEach(this::mark);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        mark(event.getEntity().getLocation().getBlock());
    }

    private void markCrossing(Block source, Block target) {
        if (source.getX() >> 4 != target.getX() >> 4 || source.getZ() >> 4 != target.getZ() >> 4) {
            mark(target);
        }
    }

    private void mark(Block block) {
        mark(block.getWorld(), block.getX() >> 4, block.getZ() >> 4);
    }

    private void mark(World world, int chunkX, int chunkZ) {
        if (world != null && spatial.findIslandAtChunk(world, chunkX, chunkZ) instanceof IslandImpl impl) {
            impl.dirtyChunks().markDirty(world.getName(), chunkX, chunkZ);
        }
    }
}
