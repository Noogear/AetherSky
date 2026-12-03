package com.aether.sky.hook.compat;

import com.aether.sky.api.AetherSkyAPI;
import com.aether.sky.api.event.AetherSkyReadyEvent;
import com.aether.sky.api.event.IslandPostCreateEvent;
import com.aether.sky.api.event.IslandPostDeleteEvent;
import com.aether.sky.api.event.IslandRadiusChangeEvent;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.core.config.CoreConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Zero-compile-dependency reflective bridges for Essentials/CMI AFK detection, Dynmap area markers,
 * and ItemsAdder/Oraxen/Nexo/CraftEngine custom block &amp; furniture protection.
 */
public final class ReflectiveCompatBridge {

    private ReflectiveCompatBridge() {
    }

    /**
     * Builds an AFK checker backed by Essentials or CMI if present and enabled.
     */
    public static Predicate<UUID> createAfkChecker() {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        Plugin cmi = Bukkit.getPluginManager().getPlugin("CMI");
        return playerId -> isEssentialsAfk(ess, playerId) || isCmiAfk(cmi, playerId);
    }

    private static boolean isEssentialsAfk(@Nullable Plugin ess, UUID playerId) {
        if (ess == null || !ess.isEnabled()) {
            return false;
        }
        try {
            Object user = ess.getClass().getMethod("getUser", UUID.class).invoke(ess, playerId);
            if (user != null) {
                Object res = user.getClass().getMethod("isAfk").invoke(user);
                return Boolean.TRUE.equals(res);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isCmiAfk(@Nullable Plugin cmi, UUID playerId) {
        if (cmi == null || !cmi.isEnabled()) {
            return false;
        }
        try {
            Class<?> cmiCls = Class.forName("com.Zrips.CMI.CMI");
            Object inst = cmiCls.getMethod("getInstance").invoke(null);
            Object pm = cmiCls.getMethod("getPlayerManager").invoke(inst);
            Object user = pm.getClass().getMethod("getUser", UUID.class).invoke(pm, playerId);
            if (user != null) {
                Object res = user.getClass().getMethod("isAfk").invoke(user);
                return Boolean.TRUE.equals(res);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void installDynmapIfPresent(Plugin plugin) {
        installDynmapIfPresent(plugin, "AetherSky Islands");
    }

    public static void installDynmapIfPresent(Plugin plugin, String markerSetLabel) {
        installDynmapIfPresent(plugin, markerSetLabel, () -> CoreConfig.HooksSection.DEFAULTS);
    }

    public static void installDynmapIfPresent(Plugin plugin, String markerSetLabel, Supplier<CoreConfig.HooksSection> hooksConfig) {
        Plugin dynmap = Bukkit.getPluginManager().getPlugin("dynmap");
        if (dynmap == null || !dynmap.isEnabled()) {
            return;
        }
        String label = markerSetLabel != null && !markerSetLabel.isBlank() ? markerSetLabel.trim() : "AetherSky Islands";
        DynmapBridge bridge = new DynmapBridge(dynmap, label, hooksConfig != null ? hooksConfig : () -> CoreConfig.HooksSection.DEFAULTS);
        Bukkit.getPluginManager().registerEvents(bridge, plugin);
        bridge.refreshAll();
    }

    public static void installCustomItemProtectionBridges(Plugin plugin) {
        Listener dummy = new Listener() {};
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.CustomBlockBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.CustomBlockInteractEvent", BuiltInPermissions.INTERACT_BLOCK);
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.FurnitureBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.FurniturePlaceSuccessEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "dev.lone.itemsadder.api.Events.FurnitureInteractEvent", BuiltInPermissions.INTERACT_ENTITY);

        registerCustomEvent(plugin, dummy, "io.th0rgal.oraxen.api.events.noteblock.OraxenNoteBlockBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "io.th0rgal.oraxen.api.events.noteblock.OraxenNoteBlockPlaceEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "io.th0rgal.oraxen.api.events.furniture.OraxenFurnitureBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "io.th0rgal.oraxen.api.events.furniture.OraxenFurniturePlaceEvent", BuiltInPermissions.BLOCK_PLACE);

        registerCustomEvent(plugin, dummy, "com.nexomc.nexo.api.events.custom_block.NexoBlockBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "com.nexomc.nexo.api.events.custom_block.NexoBlockPlaceEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "com.nexomc.nexo.api.events.furniture.NexoFurnitureBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "com.nexomc.nexo.api.events.furniture.NexoFurniturePlaceEvent", BuiltInPermissions.BLOCK_PLACE);

        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.CustomBlockBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.CustomBlockPlaceEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.CustomBlockInteractEvent", BuiltInPermissions.INTERACT_BLOCK);
        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.FurnitureBreakEvent", BuiltInPermissions.BLOCK_BREAK);
        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.FurniturePlaceEvent", BuiltInPermissions.BLOCK_PLACE);
        registerCustomEvent(plugin, dummy, "net.momirealms.craftengine.bukkit.api.event.FurnitureInteractEvent", BuiltInPermissions.INTERACT_ENTITY);
    }

    @SuppressWarnings("unchecked")
    private static void registerCustomEvent(Plugin plugin, Listener listener, String eventClassName, IslandPermission perm) {
        try {
            Class<?> raw = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(raw) || !Cancellable.class.isAssignableFrom(raw)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) raw;
            Bukkit.getPluginManager().registerEvent(eventClass, listener, EventPriority.HIGH, (l, ev) -> {
                if (!(ev instanceof Cancellable c) || c.isCancelled() || !AetherSkyAPI.isAvailable()) {
                    return;
                }
                Player player = extractPlayer(ev);
                Location loc = extractLocation(ev);
                if (player == null || loc == null || loc.getWorld() == null) {
                    return;
                }
                if (!AetherSkyAPI.worlds().isIslandWorld(loc.getWorld().getName())
                        || AetherSkyAPI.get().isBypassing(player)) {
                    return;
                }
                Optional<Island> island = AetherSkyAPI.spatial().getIslandAt(loc);
                if (island.isEmpty() || !island.get().permissions().hasPermission(player.getUniqueId(), perm)) {
                    c.setCancelled(true);
                }
            }, plugin, true);
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable ignored) {
        }
    }

    private static @Nullable Player extractPlayer(Object event) {
        for (String method : new String[]{"getPlayer", "player"}) {
            try {
                Method m = event.getClass().getMethod(method);
                if (m.invoke(event) instanceof Player p) {
                    return p;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static @Nullable Location extractLocation(Object event) {
        for (String method : new String[]{"getLocation", "location"}) {
            try {
                Object res = event.getClass().getMethod(method).invoke(event);
                if (res instanceof Location l) {
                    return l;
                }
            } catch (Throwable ignored) {
            }
        }
        for (String method : new String[]{"getBlock", "bukkitBlock", "block"}) {
            try {
                Object res = event.getClass().getMethod(method).invoke(event);
                if (res instanceof Block b) {
                    return b.getLocation();
                }
            } catch (Throwable ignored) {
            }
        }
        for (String method : new String[]{"getBukkitEntity", "getBaseEntity", "entity"}) {
            try {
                Object res = event.getClass().getMethod(method).invoke(event);
                if (res instanceof Entity e) {
                    return e.getLocation();
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static final class DynmapBridge implements Listener {

        private final Object dynmapPlugin;
        private final String markerSetLabel;
        private final Supplier<CoreConfig.HooksSection> hooksConfig;

        DynmapBridge(Object dynmapPlugin, String markerSetLabel, Supplier<CoreConfig.HooksSection> hooksConfig) {
            this.dynmapPlugin = dynmapPlugin;
            this.markerSetLabel = markerSetLabel;
            this.hooksConfig = hooksConfig;
        }

        @org.bukkit.event.EventHandler
        public void onReady(AetherSkyReadyEvent e) {
            refreshAll();
        }

        @org.bukkit.event.EventHandler
        public void onCreate(IslandPostCreateEvent e) {
            upsert(e.island());
        }

        @org.bukkit.event.EventHandler
        public void onDelete(IslandPostDeleteEvent e) {
            remove(e.island());
        }

        @org.bukkit.event.EventHandler
        public void onRadius(IslandRadiusChangeEvent e) {
            upsert(e.island());
        }

        void refreshAll() {
            if (!AetherSkyAPI.isAvailable()) {
                return;
            }
            for (Island isl : AetherSkyAPI.spatial().allActiveIslands()) {
                upsert(isl);
            }
        }

        private void upsert(Island island) {
            try {
                Object markerApi = dynmapPlugin.getClass().getMethod("getMarkerAPI").invoke(dynmapPlugin);
                if (markerApi == null) {
                    return;
                }
                Object set = markerApi.getClass().getMethod("getMarkerSet", String.class).invoke(markerApi, "aethersky.islands");
                if (set == null) {
                    set = markerApi.getClass().getMethod("createMarkerSet", String.class, String.class, java.util.Set.class, boolean.class)
                            .invoke(markerApi, "aethersky.islands", markerSetLabel, null, false);
                }
                if (set == null) {
                    return;
                }
                String id = island.id().toString();
                double[] xs = new double[]{island.geometry().minBlockX(), island.geometry().maxBlockX() + 1.0};
                double[] zs = new double[]{island.geometry().minBlockZ(), island.geometry().maxBlockZ() + 1.0};
                String owner = AetherSkyAPI.players().resolveName(island.owner());
                String markerLabel = hooksConfig.get().effectiveMapMarkerLabel(island.identity().name(), owner);
                Object existing = set.getClass().getMethod("findAreaMarker", String.class).invoke(set, id);
                if (existing != null) {
                    existing.getClass().getMethod("setCornerLocations", double[].class, double[].class).invoke(existing, xs, zs);
                    existing.getClass().getMethod("setLabel", String.class).invoke(existing, markerLabel);
                } else {
                    set.getClass().getMethod("createAreaMarker",
                                    String.class, String.class, boolean.class, String.class,
                                    double[].class, double[].class, boolean.class)
                            .invoke(set, id, markerLabel, false, island.geometry().primaryWorld(), xs, zs, false);
                }
            } catch (Throwable ignored) {
            }
        }

        private void remove(Island island) {
            try {
                Object markerApi = dynmapPlugin.getClass().getMethod("getMarkerAPI").invoke(dynmapPlugin);
                if (markerApi == null) {
                    return;
                }
                Object set = markerApi.getClass().getMethod("getMarkerSet", String.class).invoke(markerApi, "aethersky.islands");
                if (set == null) {
                    return;
                }
                Object existing = set.getClass().getMethod("findAreaMarker", String.class).invoke(set, island.id().toString());
                if (existing != null) {
                    existing.getClass().getMethod("deleteMarker").invoke(existing);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
