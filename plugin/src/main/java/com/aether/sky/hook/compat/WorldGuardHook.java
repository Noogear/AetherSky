package com.aether.sky.hook.compat;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.event.IslandPreCreateEvent;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * WorldGuard flag registration and region boundary safety integration.
 */
public final class WorldGuardHook implements Listener {

    private static @Nullable StateFlag aetherskyAllowFlag;

    private WorldGuardHook() {
    }

    public static void install(Plugin plugin) {
        install(plugin, "aethersky-allow");
    }

    public static void install(Plugin plugin, String flagName) {
        String effectiveName = flagName != null && !flagName.isBlank() ? flagName.trim() : "aethersky-allow";
        try {
            FlagRegistry registry = WorldGuard.getInstance().getFlagRegistry();
            Flag<?> existing = registry.get(effectiveName);
            if (existing instanceof StateFlag sf) {
                aetherskyAllowFlag = sf;
            } else if (existing == null) {
                StateFlag flag = new StateFlag(effectiveName, true);
                registry.register(flag);
                aetherskyAllowFlag = flag;
            }
        } catch (Throwable ignored) {
        }
        Bukkit.getPluginManager().registerEvents(new WorldGuardHook(), plugin);
    }

    public static boolean isAllowedAt(Location location) {
        if (aetherskyAllowFlag == null || location.getWorld() == null) {
            return true;
        }
        try {
            RegionManager rm = WorldGuard.getInstance().getPlatform().getRegionContainer()
                    .get(BukkitAdapter.adapt(location.getWorld()));
            if (rm == null) {
                return true;
            }
            ApplicableRegionSet set = rm.getApplicableRegions(BukkitAdapter.asBlockVector(location));
            return set.testState(null, aetherskyAllowFlag);
        } catch (Throwable ex) {
            return true;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPreCreate(IslandPreCreateEvent event) {
        GameModeAddon gm = event.gameMode();
        World world = Bukkit.getWorld(gm.primaryWorldSpec().worldName());
        if (world != null && aetherskyAllowFlag != null) {
            Location check = new Location(world, 0.5, Math.max(64, gm.defaultIslandY()), 0.5);
            // Only honor explicit global region deny if configured at world root
            try {
                RegionManager rm = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
                if (rm != null && rm.hasRegion("__global__")) {
                    ApplicableRegionSet global = rm.getApplicableRegions(BukkitAdapter.asBlockVector(check));
                    if (!global.testState(null, aetherskyAllowFlag)) {
                        event.setCancelled(true);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
