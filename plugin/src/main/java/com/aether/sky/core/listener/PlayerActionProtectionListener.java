package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent;
import org.bukkit.Location;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.ThrownExpBottle;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Optional;

/**
 * Protects player item/XP drop & pickup, Ender Pearl / Chorus Fruit teleportation,
 * Elytra gliding, and thrown projectiles (eggs, snowballs, wind charges, XP bottles, potions).
 */
public final class PlayerActionProtectionListener implements Listener {

    private final ProtectionHelper helper;

    public PlayerActionProtectionListener(ProtectionHelper helper) {
        this.helper = helper;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemDrop(PlayerDropItemEvent event) {
        helper.checkPlayerAction(event, event.getPlayer(), event.getPlayer().getLocation(), BuiltInPermissions.ITEM_DROP);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemPickup(PlayerAttemptPickupItemEvent event) {
        Player player = event.getPlayer();
        Location loc = event.getItem().getLocation();
        Optional<Island> isl = helper.spatial().getIslandAt(loc);
        if (isl.isEmpty()) {
            return;
        }
        Island island = isl.get();
        if (!island.membership().isTrusted(player.getUniqueId())
                && !island.permissions().getSetting(BuiltInSettings.VISITOR_PICKUP)
                && !helper.hasEffectiveBypass(player)) {
            event.setCancelled(true);
            return;
        }
        helper.checkOnIsland(event, player, island, BuiltInPermissions.ITEM_PICKUP);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExperiencePickup(PlayerPickupExperienceEvent event) {
        Player player = event.getPlayer();
        Location loc = event.getExperienceOrb().getLocation();
        Optional<Island> isl = helper.spatial().getIslandAt(loc);
        if (isl.isEmpty()) {
            return;
        }
        Island island = isl.get();
        if (!island.membership().isTrusted(player.getUniqueId())
                && !island.permissions().getSetting(BuiltInSettings.VISITOR_PICKUP)
                && !helper.hasEffectiveBypass(player)) {
            event.setCancelled(true);
            return;
        }
        helper.checkOnIsland(event, player, island, BuiltInPermissions.EXPERIENCE_PICKUP);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerItemTeleport(PlayerTeleportEvent event) {
        IslandPermission perm = switch (event.getCause().name()) {
            case "ENDER_PEARL" -> BuiltInPermissions.ENDER_PEARL;
            case "CHORUS_FRUIT", "CONSUMABLE_EFFECT" -> BuiltInPermissions.CHORUS_FRUIT;
            default -> null;
        };
        if (perm == null) {
            return;
        }
        Location to = event.getTo();
        Optional<Island> isl = helper.spatial().getIslandAt(to);
        if (isl.isPresent()) {
            helper.checkOnIsland(event, event.getPlayer(), isl.get(), perm);
        } else if (!helper.isAllowed(event.getPlayer(), to, perm)) {
            event.setCancelled(true);
            helper.notifyDenied(event.getPlayer(), perm);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToggleGlide(EntityToggleGlideEvent event) {
        if (!event.isGliding() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(player.getLocation());
        if (isl.isPresent()) {
            helper.checkOnIsland(event, player, isl.get(), BuiltInPermissions.ELYTRA_GLIDE);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        Projectile proj = event.getEntity();
        if (!(proj.getShooter() instanceof Player shooter)) {
            return;
        }
        IslandPermission perm = switch (proj) {
            case ThrownExpBottle ignored -> BuiltInPermissions.EXP_BOTTLE;
            case ThrownPotion ignored -> BuiltInPermissions.POTION_THROW;
            case Egg ignored -> BuiltInPermissions.PROJECTILE_THROW;
            case Snowball ignored -> BuiltInPermissions.PROJECTILE_THROW;
            case WindCharge ignored -> BuiltInPermissions.PROJECTILE_THROW;
            default -> null;
        };
        if (perm == null) {
            return;
        }
        helper.checkPlayerAction(event, shooter, proj.getLocation(), perm);
    }
}
