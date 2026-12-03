package com.aether.sky.core.listener;

import com.aether.item.InventoryDrops;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.core.config.CoreConfig;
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

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Handles player block interactions (containers, doors, workstations, redstone controls,
 * pressure plates, sculk sensors, signs, flower pots, lecterns, and obsidian-to-lava scooping).
 */
public final class InteractionProtectionListener implements Listener {

    private final ProtectionHelper helper;
    private final BooleanSupplier obsidianToLavaEnabled;
    private final Supplier<CoreConfig.FeedbackSection> feedbackConfig;

    public InteractionProtectionListener(ProtectionHelper helper, BooleanSupplier obsidianToLavaEnabled) {
        this(helper, obsidianToLavaEnabled, () -> CoreConfig.FeedbackSection.DEFAULTS);
    }

    public InteractionProtectionListener(
            ProtectionHelper helper,
            BooleanSupplier obsidianToLavaEnabled,
            Supplier<CoreConfig.FeedbackSection> feedbackConfig
    ) {
        this.helper = helper;
        this.obsidianToLavaEnabled = obsidianToLavaEnabled;
        this.feedbackConfig = feedbackConfig != null ? feedbackConfig : () -> CoreConfig.FeedbackSection.DEFAULTS;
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
                    InventoryDrops.giveOrDropAtPlayer(player, List.of(new ItemStack(Material.LAVA_BUCKET)));
                }
                CoreConfig.FeedbackSection fb = feedbackConfig.get();
                fb.obsidianToLavaSound().playAt(player, clicked.getLocation());
                fb.obsidianToLavaParticle().spawn(clicked.getLocation().clone().add(0.5, 0.8, 0.5));
                event.setCancelled(true);
            }
            return;
        }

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
