package com.aether.sky.hook.compat;

import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.core.config.CoreConfig;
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
import org.bukkit.plugin.Plugin;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Syncs active island protection borders as 2D rectangle markers onto BlueMap worlds.
 */
public final class BlueMapHook implements Listener {

    private static final String MARKER_SET_ID = "aethersky-islands";
    private static volatile String markerSetLabel = "AetherSky Islands";
    private static volatile Supplier<CoreConfig.HooksSection> hooksConfigSupplier = () -> CoreConfig.HooksSection.DEFAULTS;
    private static final Color LINE_COLOR = new Color(0x33, 0xAA, 0xFF, 0.9f);
    private static final Color FILL_COLOR = new Color(0x33, 0xAA, 0xFF, 0.15f);

    private static final Consumer<BlueMapAPI> ENABLE_LISTENER = api -> refreshAll(api);

    private BlueMapHook() {
    }

    public static void install(Plugin plugin) {
        install(plugin, "AetherSky Islands");
    }

    public static void install(Plugin plugin, String label) {
        install(plugin, label, () -> CoreConfig.HooksSection.DEFAULTS);
    }

    public static void install(Plugin plugin, String label, Supplier<CoreConfig.HooksSection> hooksConfig) {
        markerSetLabel = label != null && !label.isBlank() ? label.trim() : "AetherSky Islands";
        hooksConfigSupplier = hooksConfig != null ? hooksConfig : () -> CoreConfig.HooksSection.DEFAULTS;
        BlueMapAPI.onEnable(ENABLE_LISTENER);
        BlueMapAPI.getInstance().ifPresent(BlueMapHook::refreshAll);
        Bukkit.getPluginManager().registerEvents(new BlueMapHook(), plugin);
    }

    public static void refreshConfig(Supplier<CoreConfig.HooksSection> hooksConfig) {
        if (hooksConfig != null) {
            hooksConfigSupplier = hooksConfig;
            markerSetLabel = hooksConfig.get().effectiveBlueMapMarkerSetLabel();
        }
        BlueMapAPI.getInstance().ifPresent(BlueMapHook::refreshAll);
    }

    public static void uninstall() {
        BlueMapAPI.unregisterListener(ENABLE_LISTENER);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onReady(AetherSkyReadyEvent event) {
        BlueMapAPI.getInstance().ifPresent(BlueMapHook::refreshAll);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreate(IslandPostCreateEvent event) {
        BlueMapAPI.getInstance().ifPresent(api -> upsertMarker(api, event.island()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDelete(IslandPostDeleteEvent event) {
        BlueMapAPI.getInstance().ifPresent(api -> removeMarker(api, event.island()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRadiusChange(IslandRadiusChangeEvent event) {
        BlueMapAPI.getInstance().ifPresent(api -> upsertMarker(api, event.island()));
    }

    private static void refreshAll(BlueMapAPI api) {
        if (!AetherSkyAPI.isAvailable()) {
            return;
        }
        for (Island island : AetherSkyAPI.spatial().allActiveIslands()) {
            upsertMarker(api, island);
        }
    }

    private static void upsertMarker(BlueMapAPI api, Island island) {
        if (!AetherSkyAPI.isAvailable()) {
            return;
        }
        World world = Bukkit.getWorld(island.geometry().primaryWorld());
        if (world == null) {
            return;
        }
        api.getWorld(world).ifPresent(bmWorld -> {
            String ownerName = AetherSkyAPI.players().resolveName(island.owner());
            String label = hooksConfigSupplier.get().effectiveMapMarkerLabel(island.identity().name(), ownerName);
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
                        k -> MarkerSet.builder().label(markerSetLabel).build());
                set.put(island.id().toString(), marker);
            }
        });
    }

    private static void removeMarker(BlueMapAPI api, Island island) {
        World world = Bukkit.getWorld(island.geometry().primaryWorld());
        if (world == null) {
            return;
        }
        api.getWorld(world).ifPresent(bmWorld -> {
            for (BlueMapMap map : bmWorld.getMaps()) {
                MarkerSet set = map.getMarkerSets().get(MARKER_SET_ID);
                if (set != null) {
                    set.remove(island.id().toString());
                }
            }
        });
    }
}
