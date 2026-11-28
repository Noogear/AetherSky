package com.aether.sky.core.listener;

import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;

import java.util.EnumSet;
import java.util.Set;

/**
 * Protects block breaking (including spawners, hoppers, and crops), placing, fertilizing, and liquid buckets.
 */
public final class BlockProtectionListener implements Listener {

    private static final Set<Material> CROP_MATERIALS = EnumSet.of(
            Material.WHEAT,
            Material.CARROTS,
            Material.POTATOES,
            Material.BEETROOTS,
            Material.NETHER_WART,
            Material.COCOA,
            Material.SWEET_BERRY_BUSH,
            Material.MELON,
            Material.PUMPKIN,
            Material.SUGAR_CANE,
            Material.BAMBOO,
            Material.TORCHFLOWER_CROP,
            Material.PITCHER_CROP,
            Material.CAVE_VINES,
            Material.CAVE_VINES_PLANT
    );

    private final ProtectionHelper helper;

    public BlockProtectionListener(ProtectionHelper helper) {
        this.helper = helper;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        IslandPermission perm = classifyBreakPermission(block.getType());
        helper.checkPlayerAction(event, event.getPlayer(), block.getLocation(), perm);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getBlock().getLocation(), BuiltInPermissions.BLOCK_PLACE);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockMultiPlace(BlockMultiPlaceEvent event) {
        Player player = event.getPlayer();
        for (BlockState state : event.getReplacedBlockStates()) {
            if (!helper.isAllowed(player, state.getLocation(), BuiltInPermissions.BLOCK_PLACE)) {
                event.setCancelled(true);
                helper.notifyDenied(player, BuiltInPermissions.BLOCK_PLACE);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFertilize(BlockFertilizeEvent event) {
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }
        if (!helper.isAllowed(player, event.getBlock().getLocation(), BuiltInPermissions.FERTILIZE)) {
            event.setCancelled(true);
            helper.notifyDenied(player, BuiltInPermissions.FERTILIZE);
            return;
        }
        event.getBlocks().removeIf(state -> !helper.isAllowed(player, state.getLocation(), BuiltInPermissions.FERTILIZE));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        IslandPermission perm = classifyBucketPermission(event.getBucket(), event.getBlockClicked().getType());
        helper.checkPlayerAction(event, event.getPlayer(), event.getBlock().getLocation(), perm);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        IslandPermission perm = classifyBucketPermission(event.getBucket(), event.getBlockClicked().getType());
        helper.checkPlayerAction(event, event.getPlayer(), event.getBlock().getLocation(), perm);
    }

    private static IslandPermission classifyBreakPermission(Material mat) {
        if (mat == Material.SPAWNER || mat == Material.TRIAL_SPAWNER) {
            return BuiltInPermissions.BREAK_SPAWNER;
        }
        if (mat == Material.HOPPER) {
            return BuiltInPermissions.BREAK_HOPPER;
        }
        if (CROP_MATERIALS.contains(mat)) {
            return BuiltInPermissions.HARVEST_CROP;
        }
        return BuiltInPermissions.BLOCK_BREAK;
    }

    private static IslandPermission classifyBucketPermission(Material bucket, Material blockType) {
        if (bucket == Material.WATER_BUCKET
                || blockType == Material.WATER
                || blockType == Material.BUBBLE_COLUMN
                || blockType == Material.KELP
                || blockType == Material.KELP_PLANT
                || blockType == Material.SEAGRASS
                || blockType == Material.TALL_SEAGRASS) {
            return BuiltInPermissions.BUCKET_WATER;
        }
        if (bucket == Material.LAVA_BUCKET || blockType == Material.LAVA) {
            return BuiltInPermissions.BUCKET_LAVA;
        }
        return BuiltInPermissions.BUCKET_USE;
    }
}
