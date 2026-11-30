package com.aether.sky.core.listener;

import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandSetting;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Silverfish;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wither;
import org.bukkit.entity.WitherSkull;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.Optional;

/**
 * Evaluates island-wide environmental settings (explosions by cause, fire by ignition cause,
 * mob griefing by species, spawning by source, growth, raids, weather-related ice/snow, fall, and hunger).
 */
public final class EnvironmentProtectionListener implements Listener {

    private final ProtectionHelper helper;

    public EnvironmentProtectionListener(ProtectionHelper helper) {
        this.helper = helper;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        IslandSetting setting = classifyExplosionSetting(event.getEntity());
        Optional<Island> origin = helper.spatial().getIslandAt(event.getLocation());
        if (origin.isPresent() && !origin.get().permissions().getSetting(setting)) {
            event.blockList().clear();
            return;
        }
        event.blockList().removeIf(b -> {
            Optional<Island> isl = helper.spatial().getIslandAt(b.getLocation());
            return isl.isPresent() && !isl.get().permissions().getSetting(setting);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(b -> {
            Optional<Island> isl = helper.spatial().getIslandAt(b.getLocation());
            return isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.BED_ANCHOR_EXPLOSION);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.FIRE_BURN)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockIgnite(BlockIgniteEvent event) {
        if (event.getPlayer() != null) {
            helper.checkPlayerAction(event, event.getPlayer(), event.getBlock().getLocation(), BuiltInPermissions.IGNITE);
            return;
        }
        IslandSetting setting = switch (event.getCause()) {
            case SPREAD -> BuiltInSettings.FIRE_SPREAD;
            case LIGHTNING -> BuiltInSettings.LIGHTNING_FIRE;
            case LAVA -> BuiltInSettings.LAVA_FIRE;
            default -> null;
        };
        if (setting == null) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(setting)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.LEAF_DECAY)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockGrow(BlockGrowEvent event) {
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.CROP_GROWTH)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        World world = event.getWorld();
        Optional<Island> isl = helper.spatial().getIslandAt(event.getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.TREE_GROWTH)) {
            event.setCancelled(true);
            return;
        }
        if (world != null && helper.worlds().isIslandWorld(world.getName())) {
            Island origin = isl.orElse(null);
            event.getBlocks().removeIf(bs -> {
                Island target = helper.spatial().getIslandAt(bs.getLocation()).orElse(null);
                return !ProtectionHelper.isSameIsland(origin, target);
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockForm(BlockFormEvent event) {
        if (event instanceof EntityBlockFormEvent) {
            return;
        }
        if (!isIceOrSnow(event.getNewState().getType())) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.ICE_SNOW_FORM)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        if (!isIceOrSnow(event.getBlock().getType())) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getBlock().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.ICE_SNOW_MELT)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Block block = event.getBlock();
        if (!helper.worlds().isIslandWorld(block.getWorld().getName())) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity instanceof FallingBlock) {
            return;
        }
        if (block.getType() == Material.FARMLAND && event.getTo() == Material.DIRT) {
            Optional<Island> isl = helper.spatial().getIslandAt(block.getLocation());
            if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.CROP_TRAMPLE)) {
                event.setCancelled(true);
            }
            return;
        }
        if (entity instanceof Player player) {
            helper.checkPlayerAction(event, player, block.getLocation(), BuiltInPermissions.BLOCK_BREAK);
            return;
        }
        if (entity instanceof Mob mob) {
            IslandSetting setting = classifyMobGriefing(mob);
            Optional<Island> isl = helper.spatial().getIslandAt(block.getLocation());
            if (isl.isPresent() && !isl.get().permissions().getSetting(setting)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        CreatureSpawnEvent.SpawnReason reason = event.getSpawnReason();
        if (reason == CreatureSpawnEvent.SpawnReason.CUSTOM) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getLocation());
        if (isl.isEmpty()) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity instanceof Enemy) {
            IslandSetting setting = switch (reason) {
                case SPAWNER, TRIAL_SPAWNER -> BuiltInSettings.HOSTILE_SPAWNER_SPAWN;
                case NATURAL, CHUNK_GEN, DEFAULT -> BuiltInSettings.HOSTILE_NATURAL_SPAWN;
                default -> BuiltInSettings.MOB_SPAWN_HOSTILE;
            };
            if (!isl.get().permissions().getSetting(setting)) {
                event.setCancelled(true);
            }
        } else if (entity instanceof LivingEntity && !(entity instanceof ArmorStand)) {
            IslandSetting setting = switch (reason) {
                case BREEDING -> BuiltInSettings.PASSIVE_BREED_SPAWN;
                case NATURAL, CHUNK_GEN, DEFAULT -> BuiltInSettings.PASSIVE_NATURAL_SPAWN;
                default -> BuiltInSettings.MOB_SPAWN_PASSIVE;
            };
            if (!isl.get().permissions().getSetting(setting)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRaidTrigger(RaidTriggerEvent event) {
        Player player = event.getPlayer();
        if (helper.hasEffectiveBypass(player)) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(event.getRaid().getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.RAID_TRIGGER)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player player)) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(player.getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.FALL_DAMAGE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getFoodLevel() >= player.getFoodLevel()) {
            return;
        }
        Optional<Island> isl = helper.spatial().getIslandAt(player.getLocation());
        if (isl.isPresent() && !isl.get().permissions().getSetting(BuiltInSettings.HUNGER_LOSS)) {
            event.setCancelled(true);
        }
    }

    static IslandSetting classifyExplosionSetting(Entity entity) {
        if (entity instanceof TNTPrimed || entity instanceof ExplosiveMinecart) {
            return BuiltInSettings.TNT_EXPLOSION;
        }
        if (entity instanceof Creeper) {
            return BuiltInSettings.CREEPER_EXPLOSION;
        }
        if (entity instanceof Wither || entity instanceof WitherSkull) {
            return BuiltInSettings.WITHER_EXPLOSION;
        }
        if (entity instanceof Fireball) {
            return BuiltInSettings.GHAST_EXPLOSION;
        }
        return BuiltInSettings.EXPLOSION_BLOCK_DAMAGE;
    }

    private static IslandSetting classifyMobGriefing(Mob mob) {
        if (mob instanceof Enderman) {
            return BuiltInSettings.ENDERMAN_GRIEF;
        }
        if (mob instanceof Wither) {
            return BuiltInSettings.WITHER_GRIEF;
        }
        if (mob instanceof Villager) {
            return BuiltInSettings.VILLAGER_FARMING;
        }
        if (mob instanceof Sheep) {
            return BuiltInSettings.SHEEP_EAT_GRASS;
        }
        if (mob instanceof Silverfish) {
            return BuiltInSettings.SILVERFISH_INFEST;
        }
        return BuiltInSettings.MOB_GRIEFING;
    }

    private static boolean isIceOrSnow(Material mat) {
        return mat == Material.ICE
                || mat == Material.FROSTED_ICE
                || mat == Material.SNOW
                || mat == Material.SNOW_BLOCK
                || mat == Material.POWDER_SNOW;
    }
}
