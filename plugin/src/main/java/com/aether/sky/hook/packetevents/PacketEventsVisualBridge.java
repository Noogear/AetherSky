package com.aether.sky.hook.packetevents;

import com.aether.packet.EntityIdAllocator;
import com.aether.packet.PacketDispatcher;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Installs PacketEvents-backed holograms, NPCs, colored borders, and Display overlays cleanly without coupling to core.
 */
public final class PacketEventsVisualBridge {

    public record PacketVisualServices(
            HologramService holograms,
            NpcService npcs,
            BorderService borders,
            DisplayOverlayService overlays
    ) {
    }

    private PacketEventsVisualBridge() {
    }

    public static @Nullable PacketVisualServices install(Plugin plugin) {
        return install(plugin, 48.0, 48.0);
    }

    public static @Nullable PacketVisualServices install(
            Plugin plugin,
            double hologramViewDistance,
            double npcViewDistance
    ) {
        try {
            EntityIdAllocator entityIds = new EntityIdAllocator();
            PacketDispatcher dispatcher = new PacketDispatcher();
            PacketHologramService holograms = new PacketHologramService(plugin, entityIds);
            holograms.setViewDistance(hologramViewDistance);
            PacketNpcService npcs = new PacketNpcService(plugin, entityIds, dispatcher);
            npcs.setViewDistance(npcViewDistance);
            PacketBorderService borders = new PacketBorderService(plugin);
            PacketDisplayOverlayService overlays = new PacketDisplayOverlayService(plugin, entityIds, dispatcher);

            Bukkit.getPluginManager().registerEvents(holograms, plugin);
            Bukkit.getPluginManager().registerEvents(npcs, plugin);
            Bukkit.getPluginManager().registerEvents(overlays, plugin);
            PacketEvents.getAPI().getEventManager().registerListener(npcs.interactionRouter());

            return new PacketVisualServices(holograms, npcs, borders, overlays);
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to initialize PacketEvents bridge: {}", ex.getMessage());
            return null;
        }
    }
}
