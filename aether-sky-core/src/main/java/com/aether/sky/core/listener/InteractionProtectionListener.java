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
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Handles player block interactions (containers, doors, workstations, redstone controls,
 * pressure plates, sculk sensors, signs, flower pots, lecterns, and obsidian-to-lava scooping).
 */
public final class InteractionProtectionListener implements Listener {

    private final ProtectionHelper helper;
    private final BooleanSupplier obsidianToLavaEnabled;

    public InteractionProtectionListener(ProtectionHelper helper, BooleanSupplier obsidianToLavaEnabled) {
        this.helper = helper;
        this.obsidianToLavaEnabled = obsidianToLavaEnabled;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            Material type = clicked.getType();
            if (type == Material.FARMLAND) {
                Optional<Island> isl = helper.spatial().getIslandAt(clicked.getLocation());
                if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.CROP_TRAMPLE)) {
                    event.setCancelled(true);
                }
                return;
            }
            if (type == Material.TURTLE_EGG || type == Material.SNIFFER_EGG) {
                helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.BLOCK_BREAK);
                return;
            }
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.PRESSURE_PLATE);
            return;
        }

        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        ItemStack item = event.getItem();
        if (obsidianToLavaEnabled.getAsBoolean()
                && clicked.getType() == Material.OBSIDIAN
                && item != null
                && item.getType() == Material.BUCKET) {
            Player player = event.getPlayer();
            helper.checkPlayerAction(event, player, clicked.getLocation(), BuiltInPermissions.BUCKET_LAVA);
            if (event.useInteractedBlock() != Event.Result.DENY && event.useItemInHand() != Event.Result.DENY) {
                clicked.setType(Material.AIR);
                EquipmentSlot slot = event.getHand() != null ? event.getHand() : EquipmentSlot.HAND;
                if (item.getAmount() == 1) {
                    player.getInventory().setItem(slot, new ItemStack(Material.LAVA_BUCKET));
                } else {
                    item.setAmount(item.getAmount() - 1);
                    var leftover = player.getInventory().addItem(new ItemStack(Material.LAVA_BUCKET));
                    leftover.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                }
                event.setCancelled(true);
            }
            return;
        }

        Material type = clicked.getType();
        if (type == Material.SWEET_BERRY_BUSH || type == Material.CAVE_VINES || type == Material.CAVE_VINES_PLANT) {
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.HARVEST_CROP);
            return;
        }

        IslandPermission rule = helper.protectionRules().resolveInteract(type);
        if (rule != null) {
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), rule);
            return;
        }

        BlockState state = clicked.getState(false);
        if (state instanceof InventoryHolder) {
            helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.CONTAINER_OPEN);
            return;
        }

        if (item != null) {
            String itemName = item.getType().name();
            if (itemName.endsWith("_SPAWN_EGG")) {
                helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.SPAWN_EGG);
            } else if (item.getType() == Material.FLINT_AND_STEEL || item.getType() == Material.FIRE_CHARGE) {
                helper.checkPlayerAction(event, event.getPlayer(), clicked.getLocation(), BuiltInPermissions.IGNITE);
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
