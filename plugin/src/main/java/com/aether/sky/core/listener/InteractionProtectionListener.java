package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import io.papermc.paper.event.player.PlayerFlowerPotManipulateEvent;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.Optional;

/**
 * Handles core player block interactions (containers, doors, workstations, redstone controls,
 * pressure plates, sculk sensors, signs, flower pots, and lecterns).
 */
public final class InteractionProtectionListener implements Listener {

    private final ProtectionHelper helper;

    public InteractionProtectionListener(ProtectionHelper helper) {
        this.helper = helper;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            Material type = clicked.getType();
            if (helper.protectionRules().isPhysicalSettingTrample(type)) {
                Optional<Island> isl = helper.spatial().getIslandAt(clicked.getLocation());
                if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.CROP_TRAMPLE)) {
                    event.setCancelled(true);
                }
                return;
            }
            IslandPermission physPerm = helper.protectionRules().resolvePhysical(type);
            helper.checkPlayerAction(
                    event,
                    event.getPlayer(),
                    clicked.getLocation(),
                    physPerm != null ? physPerm : BuiltInPermissions.PRESSURE_PLATE
            );
            return;
        }

        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        ItemStack item = event.getItem();
        Material type = clicked.getType();
        IslandPermission rule = helper.protectionRules().resolveInteract(type);
        if (rule != null) {
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), rule);
            return;
        }

        if (type == Material.SWEET_BERRY_BUSH || type == Material.CAVE_VINES || type == Material.CAVE_VINES_PLANT) {
            IslandPermission harvestPerm = helper.protectionRules().resolveBreak(type);
            if (harvestPerm != null) {
                helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), harvestPerm);
            }
            return;
        }

        BlockState state = clicked.getState(false);
        if (state instanceof InventoryHolder) {
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.CONTAINER_OPEN);
            return;
        }

        if (item != null) {
            IslandPermission itemPerm = helper.protectionRules().resolveItemUse(item.getType());
            if (itemPerm != null) {
                helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), itemPerm);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getBlock().getLocation(), BuiltInPermissions.SIGN_EDIT);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpenSign(PlayerOpenSignEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getSign().getLocation(), BuiltInPermissions.SIGN_EDIT);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTakeLecternBook(PlayerTakeLecternBookEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getLectern().getLocation(), BuiltInPermissions.LECTERN);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlowerPotManipulate(PlayerFlowerPotManipulateEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getFlowerpot().getLocation(), BuiltInPermissions.FLOWER_POT);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockReceiveGameEvent(BlockReceiveGameEvent event) {
        if (event.getEntity() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getBlock().getLocation(), BuiltInPermissions.SCULK_TRIGGER);
        }
    }
}
