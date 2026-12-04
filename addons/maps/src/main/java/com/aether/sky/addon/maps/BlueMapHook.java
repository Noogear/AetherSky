package com.aether.sky.addon.maps;

import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.island.Island;
import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.ShapeMarker;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Shape;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Syncs active island protection borders as 2D rectangle markers onto BlueMap worlds.
 */
public final class BlueMapHook implements Listener, AutoCloseable {

    private static final String MARKER_SET_ID = "aethersky-islands";
    private static final Color LINE_COLOR = new Color(0x33, 0xAA, 0xFF, 0.9f);
    private static final Color FILL_COLOR = new Color(0x33, 0xAA, 0xFF, 0.15f);

    private final AetherSkyProvider api;
    private final Supplier<MapsConfig> config;
    private volatile @Nullable Consumer<BlueMapAPI> enableListener;

    public BlueMapHook(AetherSkyProvider api, Supplier<MapsConfig> config) {
        this.api = api;
        this.config = config != null ? config : () -> MapsConfig.DEFAULTS;
    }

    public void install() {
        uninstallApiListener();
        Consumer<BlueMapAPI> listener = this::refreshAll;
        this.enableListener = listener;
        BlueMapAPI.onEnable(listener);
        BlueMapAPI.getInstance().ifPresent(this::refreshAll);
    }

    public void refreshAll() {
        BlueMapAPI.getInstance().ifPresent(this::refreshAll);
    }

    private void uninstallApiListener() {
        Consumer<BlueMapAPI> prev = this.enableListener;
        this.enableListener = null;
        if (prev != null) {
            try {
                BlueMapAPI.unregisterListener(prev);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void close() {
        try {
            BlueMapAPI.getInstance().ifPresent(bmApi -> {
                for (Island island : api.spatial().allActiveIslands()) {
                    removeMarker(bmApi, island);
                }
            });
        } catch (Throwable ignored) {
        }
        uninstallApiListener();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onReady(AetherSkyReadyEvent event) {
        refreshAll();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreate(IslandPostCreateEvent event) {
        BlueMapAPI.getInstance().ifPresent(bmApi -> upsertMarker(bmApi, event.island()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDelete(IslandPostDeleteEvent event) {
        BlueMapAPI.getInstance().ifPresent(bmApi -> removeMarker(bmApi, event.island()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRadiusChange(IslandRadiusChangeEvent event) {
        BlueMapAPI.getInstance().ifPresent(bmApi -> upsertMarker(bmApi, event.island()));
    }

    private void refreshAll(BlueMapAPI bmApi) {
        if (!config.get().blueMapEnabled()) {
            return;
        }
        for (Island island : api.spatial().allActiveIslands()) {
            upsertMarker(bmApi, island);
        }
    }

    private void upsertMarker(BlueMapAPI bmApi, Island island) {
        MapsConfig cfg = config.get();
        if (!cfg.blueMapEnabled() || Bukkit.getServer() == null) {
            return;
        }
        World world = Bukkit.getWorld(island.geometry().primaryWorld());
        if (world == null) {
            return;
        }
        bmApi.getWorld(world).ifPresent(bmWorld -> {
            String ownerName = api.players().resolveName(island.owner());
            String label = cfg.effectiveMapMarkerLabel(island.identity().name(), ownerName);
            String setLabel = cfg.effectiveBlueMapMarkerSetLabel();
            Shape shape = Shape.createRect(
                    island.geometry().minBlockX(),
                    island.geometry().minBlockZ(),
                    island.geometry().maxBlockX() + 1.0,
                    island.geometry().maxBlockZ() + 1.0
            );
            ShapeMarker marker = ShapeMarker.builder()
                    .label(label)
                    .shape(shape, island.geometry().centerY())
                    .centerPosition()
                    .lineColor(LINE_COLOR)
                    .fillColor(FILL_COLOR)
                    .lineWidth(2)
                    .depthTestEnabled(false)
                    .build();

            for (BlueMapMap map : bmWorld.getMaps()) {
                MarkerSet set = map.getMarkerSets().computeIfAbsent(MARKER_SET_ID,
                        k -> MarkerSet.builder().label(setLabel).build());
                set.setLabel(setLabel);
                set.put(island.id().toString(), marker);
            }
        });
    }

    private void removeMarker(BlueMapAPI bmApi, Island island) {
        if (Bukkit.getServer() == null) {
            return;
        }
        World world = Bukkit.getWorld(island.geometry().primaryWorld());
        if (world == null) {
            return;
        }
        bmApi.getWorld(world).ifPresent(bmWorld -> {
            for (BlueMapMap map : bmWorld.getMaps()) {
                MarkerSet set = map.getMarkerSets().get(MARKER_SET_ID);
                if (set != null) {
                    set.remove(island.id().toString());
                }
            }
        });
    }
}
