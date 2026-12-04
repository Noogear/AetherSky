package com.aether.sky.addon.classic;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Classic Skyblock gameplay mechanics listener (obsidian-to-lava bucket anti-softlock recovery).
 */
final class ClassicMechanicsListener implements Listener {

    static final String LAVA_FILL_SOUND = "minecraft:item.bucket.fill_lava";

    private final AetherSkyProvider api;
    private final String gameModeId;
    private final Supplier<ClassicConfig> configSupplier;
    private final Supplier<ItemStack> lavaBucketFactory;

    ClassicMechanicsListener(
            AetherSkyProvider api,
            String gameModeId,
            Supplier<ClassicConfig> configSupplier
    ) {
        this(api, gameModeId, configSupplier, () -> new ItemStack(Material.LAVA_BUCKET));
    }

    ClassicMechanicsListener(
            AetherSkyProvider api,
            String gameModeId,
            Supplier<ClassicConfig> configSupplier,
            Supplier<ItemStack> lavaBucketFactory
    ) {
        this.api = api;
        this.gameModeId = gameModeId;
        this.configSupplier = configSupplier;
        this.lavaBucketFactory = lavaBucketFactory;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onObsidianScoop(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ClassicConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enableObsidianToLava()) {
            return;
        }
        Block block = event.getClickedBlock();
        ItemStack handItem = event.getItem();
        if (block == null || block.getType() != Material.OBSIDIAN
                || handItem == null || handItem.getType() != Material.BUCKET) {
            return;
        }

        Player player = event.getPlayer();
        Optional<Island> islandOpt = api.spatial().getIslandAt(block.getLocation());
        if (islandOpt.isEmpty()) {
            return;
        }
        Island island = islandOpt.get();
        if (!gameModeId.equals(island.gameModeId())) {
            return;
        }

        boolean allowed = island.owner().equals(player.getUniqueId())
                || api.isBypassing(player)
                || island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.BUCKET_LAVA)
                || island.permissions().hasPermission(player.getUniqueId(), BuiltInPermissions.BLOCK_BREAK);
        if (!allowed) {
            return;
        }

        event.setCancelled(true);
        block.setType(Material.AIR);

        EquipmentSlot hand = event.getHand() != null ? event.getHand() : EquipmentSlot.HAND;
        ItemStack lavaBucket = lavaBucketFactory.get();
        if (handItem.getAmount() <= 1) {
            if (hand == EquipmentSlot.OFF_HAND) {
                player.getInventory().setItemInOffHand(lavaBucket);
            } else {
                player.getInventory().setItemInMainHand(lavaBucket);
            }
        } else {
            handItem.setAmount(handItem.getAmount() - 1);
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(lavaBucket);
            if (!overflow.isEmpty() && player.getWorld() != null) {
                for (ItemStack drop : overflow.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
            }
        }
        player.playSound(block.getLocation(), LAVA_FILL_SOUND, 1.0f, 1.0f);
    }
}
