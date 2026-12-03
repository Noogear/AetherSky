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

/**
 * Protects block breaking (spawners, hoppers, crops via configurable rules), placing, fertilizing, and liquid buckets.
 */
public final class BlockProtectionListener implements Listener {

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

    private IslandPermission classifyBreakPermission(Material mat) {
        IslandPermission rule = helper.protectionRules().resolveBreak(mat);
        return rule != null ? rule : BuiltInPermissions.BLOCK_BREAK;
    }

    private IslandPermission classifyBucketPermission(Material bucket, Material blockType) {
        IslandPermission rule = helper.protectionRules().resolveBucket(bucket, blockType);
        return rule != null ? rule : BuiltInPermissions.BUCKET_USE;
    }
}
