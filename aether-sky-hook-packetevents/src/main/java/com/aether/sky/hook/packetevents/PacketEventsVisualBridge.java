package com.aether.sky.hook.packetevents;

import com.aether.sky.api.visual.BorderService;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Installs PacketEvents-backed holograms, NPCs, and colored borders cleanly without coupling to core.
 */
public final class PacketEventsVisualBridge {

    public record PacketVisualServices(
            HologramService holograms,
            NpcService npcs,
            BorderService borders
    ) {
    }

    private PacketEventsVisualBridge() {
    }

    public static @Nullable PacketVisualServices install(Plugin plugin) {
        try {
            PacketHologramService holograms = new PacketHologramService();
            PacketNpcService npcs = new PacketNpcService(plugin);
            PacketBorderService borders = new PacketBorderService(plugin);

            Bukkit.getPluginManager().registerEvents(holograms, plugin);
            Bukkit.getPluginManager().registerEvents(npcs, plugin);
            PacketEvents.getAPI().getEventManager().registerListener(npcs);

            return new PacketVisualServices(holograms, npcs, borders);
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to initialize PacketEvents bridge: {}", ex.getMessage());
            return null;
        }
    }
}
