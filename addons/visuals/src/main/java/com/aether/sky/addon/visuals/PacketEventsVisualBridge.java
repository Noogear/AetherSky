package com.aether.sky.addon.visuals;

import com.aether.text.placeholder.ExternalPlaceholderBackend;
import com.aether.hologram.HologramDisplayOptions;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.PacketDispatcher;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Installs PacketEvents-backed holograms, NPCs, colored borders, and Display overlays
 * with deterministic listener and packet-entity cleanup on unload.
 */
public final class PacketEventsVisualBridge {

    public record PacketVisualServices(
            PacketHologramService holograms,
            PacketNpcService npcs,
            PacketBorderService borders,
            PacketDisplayOverlayService overlays,
            @Nullable PacketListenerCommon interactionListener
    ) implements AutoCloseable {

        @Override
        public void close() {
            if (Bukkit.getServer() != null) {
                HandlerList.unregisterAll(holograms);
                HandlerList.unregisterAll(npcs);
                HandlerList.unregisterAll(overlays);
            }
            if (interactionListener != null) {
                try {
                    var api = PacketEvents.getAPI();
                    if (api != null && api.getEventManager() != null) {
                        api.getEventManager().unregisterListener(interactionListener);
                    }
                } catch (Throwable ignored) {
                }
            }
            try {
                npcs.interactionRouter().close();
            } catch (Throwable ignored) {
            }
            overlays.shutdown();
            holograms.shutdown();
            npcs.shutdown();
        }
    }

    private PacketEventsVisualBridge() {
    }

    public static @Nullable PacketVisualServices install(
            Plugin plugin,
            Supplier<VisualsConfig> visualsConfig,
            @Nullable Supplier<@Nullable ExternalPlaceholderBackend> externalBackendSupplier,
            @Nullable Function<UUID, @Nullable OfflinePlayer> islandOwnerResolver
    ) {
        try {
            VisualsConfig cfg = visualsConfig.get();
            EntityIdAllocator entityIds = new EntityIdAllocator();
            PacketDispatcher dispatcher = new PacketDispatcher();

            PacketHologramService holograms = new PacketHologramService(
                    plugin, entityIds, externalBackendSupplier, islandOwnerResolver
            );
            holograms.setViewDistance(cfg.hologramViewDistance());
            holograms.setPlaceholderRefreshTicks(cfg.hologramPlaceholderRefreshTicks());
            HologramDisplayOptions holoOpts = cfg.toHologramDisplayOptions();
            if (holoOpts != null) {
                holograms.setDisplayOptions(holoOpts);
            }

            PacketNpcService npcs = new PacketNpcService(plugin, entityIds, dispatcher);
            npcs.setViewDistance(cfg.npcViewDistance());
            npcs.setDefaultEntityType(cfg.npcDefaultEntityType());

            PacketBorderService borders = new PacketBorderService(plugin, visualsConfig);
            PacketDisplayOverlayService overlays = new PacketDisplayOverlayService(plugin, entityIds, dispatcher);

            Bukkit.getPluginManager().registerEvents(holograms, plugin);
            Bukkit.getPluginManager().registerEvents(npcs, plugin);
            Bukkit.getPluginManager().registerEvents(overlays, plugin);
            PacketListenerCommon peListener = PacketEvents.getAPI().getEventManager()
                    .registerListener(npcs.interactionRouter());

            return new PacketVisualServices(holograms, npcs, borders, overlays, peListener);
        } catch (Throwable ex) {
            plugin.getComponentLogger().warn("Failed to initialize PacketEvents bridge: {}", ex.getMessage());
            return null;
        }
    }
}
