package com.aether.sky.core.listener;

import com.aether.sky.api.world.WorldManager;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.EnderDragon;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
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

    public void registerConditionalStructureHooks(Plugin plugin) {
        registerWorldEvent(plugin, "org.bukkit.event.world.AsyncStructureSpawnEvent", "getWorld");
        registerWorldEvent(plugin, "io.papermc.paper.event.world.StructuresLocateEvent", "getWorld");
    }

    @SuppressWarnings("unchecked")
    private void registerWorldEvent(Plugin plugin, String eventClassName, String worldGetterName) {
        try {
            Class<?> cls = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(cls)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) cls;
            Method getWorld = findWorldMethod(cls, worldGetterName);
            if (getWorld == null) {
                return;
            }

            Bukkit.getPluginManager().registerEvent(
                    eventClass,
                    this,
                    EventPriority.HIGH,
                    (listener, event) -> {
                        if (!eventClass.isInstance(event) || !(event instanceof Cancellable cancellable) || cancellable.isCancelled()) {
                            return;
                        }
                        if (!protectionConfig.get().disableVanillaStructuresInIslandWorlds()) {
                            return;
                        }
                        try {
                            Object target = getWorld.invoke(event);
                            World w = target instanceof World world ? world
                                    : (target instanceof Location loc ? loc.getWorld() : null);
                            if (w != null && worlds.isIslandWorld(w.getName())) {
                                cancellable.setCancelled(true);
                            }
                        } catch (Throwable ignored) {
                        }
                    },
                    plugin,
                    true
            );
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to register structure safeguard for {}: {}", eventClassName, ex.getMessage());
        }
    }

    private static Method findWorldMethod(Class<?> cls, String preferred) {
        try {
            return cls.getMethod(preferred);
        } catch (NoSuchMethodException ignored) {
            try {
                return cls.getMethod("getOrigin");
            } catch (NoSuchMethodException ignored2) {
                return null;
            }
        }
    }
}
