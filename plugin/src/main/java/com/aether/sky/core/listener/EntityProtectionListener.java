package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import io.papermc.paper.event.entity.EntityBreakByEntityEvent;
import io.papermc.paper.event.entity.EntityBreakEvent;
import io.papermc.paper.event.entity.EntityConstructEvent;
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Goat;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.LingeringPotionSplashEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Optional;

/**
 * Protects entities, villagers, armor stands, item frames, hanging decorations, vehicles, riding,
 * breeding, taming, shearing, leashing, milking, fishing, potions, and projectiles.
 */
public final class EntityProtectionListener implements Listener {

    private final ProtectionHelper helper;

    public EntityProtectionListener(ProtectionHelper helper) {
        this.helper = helper;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreak(EntityBreakEvent event) {
        var location = event.getEntity().getLocation();
        if (event instanceof EntityBreakByEntityEvent byEntity) {
            Player remover = ProtectionHelper.resolvePlayerAttacker(byEntity.getRemover());
            if (remover != null) {
                helper.checkPlayerAction(event, remover, location, BuiltInPermissions.BLOCK_BREAK);
                return;
            }
        }
        if (event.getCause() == EntityBreakEvent.RemoveCause.EXPLOSION
                && !helper.isSettingAllowedAt(location, BuiltInSettings.EXPLOSION_ENTITY_DAMAGE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityConstruct(EntityConstructEvent event) {
        var location = event.getEntity().getLocation();
        if (!helper.worlds().isIslandWorld(location.getWorld().getName())) return;
        var island = helper.spatial().getIslandAt(location);
        if (island.isEmpty() || event.getBlocks().stream()
                .anyMatch(block -> !helper.spatial().getIslandAt(block.getLocation()).equals(island))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        Player attacker = ProtectionHelper.resolvePlayerAttacker(damager);
        Entity victim = event.getEntity();
        if (attacker == null) {
            if (victim instanceof Player && isHostileSource(damager)
                    && !helper.isSettingAllowedAt(victim.getLocation(), BuiltInSettings.MONSTER_DAMAGE_PLAYER)) {
                event.setCancelled(true);
                return;
            }
            if ((victim instanceof Hanging || victim instanceof ArmorStand || victim instanceof Vehicle)
                    && !helper.isSettingAllowedAt(victim.getLocation(), BuiltInSettings.EXPLOSION_ENTITY_DAMAGE)) {
                event.setCancelled(true);
            }
            return;
        }
        handlePlayerDamageEntity(event, attacker, victim);
    }

    void handlePlayerDamageEntity(Cancellable event, Player attacker, Entity victim) {
        if (victim.getWorld() == null || !helper.worlds().isIslandWorld(victim.getWorld().getName())) {
            return;
        }
        Optional<Island> islOpt = helper.spatial().getIslandAt(victim.getLocation());
        if (islOpt.isEmpty()) {
            if (!attacker.hasPermission(ProtectionHelper.BYPASS_PERMISSION)) {
                event.setCancelled(true);
            }
            return;
        }
        Island island = islOpt.get();
        if (victim instanceof Player) {
            if (!island.permissions().getSetting(BuiltInSettings.PVP)) {
                event.setCancelled(true);
                helper.notifyDenied(attacker, BuiltInPermissions.DAMAGE_PLAYER);
                return;
            }
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.DAMAGE_PLAYER);
        } else if (victim instanceof Enemy) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.DAMAGE_HOSTILE);
        } else if (victim instanceof ArmorStand) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.ARMOR_STAND);
        } else if (victim instanceof ItemFrame) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.ITEM_FRAME);
        } else if (victim instanceof Hanging) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.HANGING_MODIFY);
        } else if (victim instanceof Vehicle) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.VEHICLE_DESTROY);
        } else if (victim instanceof LivingEntity) {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.DAMAGE_PASSIVE);
        } else {
            helper.checkOnIsland(event, attacker, island, BuiltInPermissions.INTERACT_ENTITY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        IslandPermission perm = classifyEntityInteract(event.getPlayer(), event.getRightClicked(), event.getHand());
        helper.checkPlayerAction(event, event.getPlayer(), event.getRightClicked().getLocation(), perm);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        IslandPermission perm = classifyEntityInteract(event.getPlayer(), event.getRightClicked(), event.getHand());
        helper.checkPlayerAction(event, event.getPlayer(), event.getRightClicked().getLocation(), perm);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getRightClicked().getLocation(), BuiltInPermissions.ARMOR_STAND);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemFrameChange(PlayerItemFrameChangeEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getItemFrame().getLocation(), BuiltInPermissions.ITEM_FRAME);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (event.getPlayer() != null) {
            IslandPermission perm = event.getEntity() instanceof ItemFrame
                    ? BuiltInPermissions.ITEM_FRAME
                    : BuiltInPermissions.HANGING_MODIFY;
            helper.checkPlayerAction(event, event.getPlayer(), event.getEntity().getLocation(), perm);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        Player remover = ProtectionHelper.resolvePlayerAttacker(event.getRemover());
        if (remover != null) {
            IslandPermission perm = event.getEntity() instanceof ItemFrame
                    ? BuiltInPermissions.ITEM_FRAME
                    : BuiltInPermissions.HANGING_MODIFY;
            helper.checkPlayerAction(event, remover, event.getEntity().getLocation(), perm);
        } else {
            if (!helper.isSettingAllowedAt(event.getEntity().getLocation(), BuiltInSettings.EXPLOSION_ENTITY_DAMAGE)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        // Covers Boats, Minecarts, ArmorStands, End Crystals, and MC 26.3 Cushions
        if (event.getPlayer() == null) {
            return;
        }
        Entity entity = event.getEntity();
        IslandPermission perm;
        if (entity instanceof Vehicle) {
            perm = BuiltInPermissions.VEHICLE_PLACE;
        } else if (entity instanceof ArmorStand) {
            perm = BuiltInPermissions.ARMOR_STAND;
        } else {
            perm = BuiltInPermissions.BLOCK_PLACE;
        }
        helper.checkPlayerAction(event, event.getPlayer(), entity.getLocation(), perm);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent event) {
        Player attacker = ProtectionHelper.resolvePlayerAttacker(event.getAttacker());
        if (attacker != null) {
            helper.checkPlayerAction(event, attacker, event.getVehicle().getLocation(), BuiltInPermissions.VEHICLE_DESTROY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Player attacker = ProtectionHelper.resolvePlayerAttacker(event.getAttacker());
        if (attacker != null) {
            helper.checkPlayerAction(event, attacker, event.getVehicle().getLocation(), BuiltInPermissions.VEHICLE_DESTROY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getVehicle().getLocation(), BuiltInPermissions.RIDE_ENTITY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getMount().getLocation(), BuiltInPermissions.RIDE_ENTITY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEntity(PlayerBucketEntityEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getEntity().getLocation(), BuiltInPermissions.BUCKET_ENTITY);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShearEntity(PlayerShearEntityEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getEntity().getLocation(), BuiltInPermissions.ANIMAL_SHEAR);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLeashEntity(PlayerLeashEntityEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getEntity().getLocation(), BuiltInPermissions.LEASH);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUnleashEntity(PlayerUnleashEntityEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getEntity().getLocation(), BuiltInPermissions.LEASH);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreed(EntityBreedEvent event) {
        if (event.getBreeder() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getEntity().getLocation(), BuiltInPermissions.ANIMAL_BREED);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player) {
            helper.checkPlayerAction(event, player, event.getEntity().getLocation(), BuiltInPermissions.ANIMAL_TAME);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerFish(PlayerFishEvent event) {
        if (event.getCaught() != null) {
            helper.checkPlayerAction(event, event.getPlayer(), event.getCaught().getLocation(), BuiltInPermissions.FISHING);
        } else if (event.getState() == PlayerFishEvent.State.FISHING) {
            helper.checkPlayerAction(event, event.getPlayer(), event.getHook().getLocation(), BuiltInPermissions.FISHING);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        Block hitBlock = event.getHitBlock();
        if (hitBlock == null || !(event.getEntity().getShooter() instanceof Player shooter)) {
            return;
        }
        if (!helper.worlds().isIslandWorld(hitBlock.getWorld().getName())) {
            return;
        }
        IslandPermission rule = helper.protectionRules().resolveProjectileHit(hitBlock.getType());
        if (rule != null) {
            helper.checkPlayerAction(event, shooter, hitBlock.getLocation(), rule);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player shooter)) {
            return;
        }
        if (!helper.isAllowed(shooter, event.getEntity().getLocation(), BuiltInPermissions.POTION_THROW)) {
            event.setCancelled(true);
            helper.notifyDenied(shooter, BuiltInPermissions.POTION_THROW);
            return;
        }
        for (LivingEntity target : event.getAffectedEntities()) {
            IslandPermission perm = target instanceof Player
                    ? BuiltInPermissions.DAMAGE_PLAYER
                    : (target instanceof Enemy ? BuiltInPermissions.DAMAGE_HOSTILE : BuiltInPermissions.DAMAGE_PASSIVE);
            if (target instanceof Player) {
                if (!helper.isSettingAllowedAt(target.getLocation(), BuiltInSettings.PVP)) {
                    event.setIntensity(target, 0.0);
                    continue;
                }
            }
            if (!helper.isAllowed(shooter, target.getLocation(), perm)) {
                event.setIntensity(target, 0.0);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLingeringPotionSplash(LingeringPotionSplashEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player shooter)) {
            return;
        }
        if (!helper.isAllowed(shooter, event.getAreaEffectCloud().getLocation(), BuiltInPermissions.POTION_THROW)) {
            event.setCancelled(true);
            helper.notifyDenied(shooter, BuiltInPermissions.POTION_THROW);
        }
    }

    private static IslandPermission classifyEntityInteract(Player player, Entity target, EquipmentSlot hand) {
        if (target instanceof AbstractVillager) {
            return BuiltInPermissions.VILLAGER_TRADE;
        }
        if (target instanceof ItemFrame) {
            return BuiltInPermissions.ITEM_FRAME;
        }
        if (target instanceof ArmorStand) {
            return BuiltInPermissions.ARMOR_STAND;
        }
        if (target instanceof Vehicle) {
            return BuiltInPermissions.RIDE_ENTITY;
        }
        ItemStack held = player.getInventory().getItem(hand);
        if (held != null) {
            Material mat = held.getType();
            if (mat == Material.NAME_TAG) {
                return BuiltInPermissions.NAME_TAG;
            }
            if (mat.name().endsWith("_DYE")) {
                return BuiltInPermissions.DYE_ENTITY;
            }
            if (mat == Material.BUCKET && (target instanceof Cow || target instanceof MushroomCow || target instanceof Goat)) {
                return BuiltInPermissions.MILKING;
            }
        }
        return BuiltInPermissions.INTERACT_ENTITY;
    }

    private static boolean isHostileSource(Entity damager) {
        if (damager instanceof Enemy) {
            return true;
        }
        return damager instanceof Projectile proj && proj.getShooter() instanceof Enemy;
    }
}
