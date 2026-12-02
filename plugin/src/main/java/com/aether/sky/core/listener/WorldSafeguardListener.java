package com.aether.sky.core.listener;

import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import io.papermc.paper.event.world.StructuresLocateEvent;
import org.bukkit.World;
import org.bukkit.entity.EnderDragon;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.world.AsyncStructureSpawnEvent;

import java.util.function.Supplier;

/**
 * Safeguards island worlds against void-world server freezes and unwanted vanilla boss spawns:
 * <ul>
 *   <li>Suppresses vanilla structure generation and {@code /locate} / Eye of Ender searches in island worlds.</li>
 *   <li>Prevents vanilla Ender Dragon spawning in island End worlds when disabled.</li>
 * </ul>
 */
public final class WorldSafeguardListener implements Listener {

    private final WorldManager worlds;
    private final Supplier<CoreConfig.ProtectionSection> protectionConfig;

    public WorldSafeguardListener(WorldManager worlds, Supplier<CoreConfig.ProtectionSection> protectionConfig) {
        this.worlds = worlds;
        this.protectionConfig = protectionConfig;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDragonSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof EnderDragon)) {
            return;
        }
        World world = event.getLocation().getWorld();
        if (world == null || world.getEnvironment() != World.Environment.THE_END) {
            return;
        }
        if (worlds.isIslandWorld(world.getName()) && protectionConfig.get().disableEndDragonInIslandEnd()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAsyncStructureSpawn(AsyncStructureSpawnEvent event) {
        if (!protectionConfig.get().disableVanillaStructuresInIslandWorlds()) {
            return;
        }
        if (worlds.isIslandWorld(event.getWorld().getName())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructuresLocate(StructuresLocateEvent event) {
        if (!protectionConfig.get().disableVanillaStructuresInIslandWorlds()) {
            return;
        }
        World world = event.getOrigin().getWorld();
        if (world != null && worlds.isIslandWorld(world.getName())) {
            event.setCancelled(true);
        }
    }
}
