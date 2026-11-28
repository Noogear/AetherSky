package com.aether.sky.hook.packetevents;

import com.aether.sky.api.visual.DisplayOverlayService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zero-entity-overhead {@link DisplayOverlayService} sending pure client-side {@code BlockDisplay}
 * and {@code TextDisplay} packets via PacketEvents (Folia entity-scheduler safe).
 */
public final class PacketDisplayOverlayService implements DisplayOverlayService, Listener {

    private static final float WALL_THICKNESS = 0.05f;
    private static final Quaternion4f IDENTITY_ROT = new Quaternion4f(0.0f, 0.0f, 0.0f, 1.0f);

    private record ModelNode(int entityId, float dx, float dy, float dz) {
    }

    private static final class OverlayGroup {
        final int[] entityIds;
        @Nullable ScheduledTask expiryTask;
        @Nullable ScheduledTask rotateTask;

        OverlayGroup(int[] entityIds) {
            this.entityIds = entityIds;
        }

        void cancelTasks() {
            if (expiryTask != null) {
                try {
                    expiryTask.cancel();
                } catch (Throwable ignored) {
                }
            }
            if (rotateTask != null) {
                try {
                    rotateTask.cancel();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private final Plugin plugin;
    private final AtomicInteger nextEntityId = new AtomicInteger(2_050_000_000);
    private final Map<UUID, Map<String, OverlayGroup>> activeOverlays = new ConcurrentHashMap<>();

    public PacketDisplayOverlayService(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public void showCuboid(
            Player player,
            String key,
            Location minCorner,
            Location maxCornerExclusive,
            Material wallMaterial,
            @Nullable Location originMarker,
            @Nullable Component label,
            long durationTicks
    ) {
        if (!player.isOnline() || minCorner.getWorld() == null) {
            return;
        }
        hide(player, key);

        float sizeX = (float) Math.max(0.1, maxCornerExclusive.getX() - minCorner.getX());
        float sizeY = (float) Math.max(0.1, maxCornerExclusive.getY() - minCorner.getY());
        float sizeZ = (float) Math.max(0.1, maxCornerExclusive.getZ() - minCorner.getZ());

        int wallStateId = SpigotConversionUtil.fromBukkitBlockData(wallMaterial.createBlockData()).getGlobalId();
        double ax = minCorner.getX();
        double ay = minCorner.getY();
        double az = minCorner.getZ();

        List<Integer> ids = new ArrayList<>(8);
        var pm = PacketEvents.getAPI().getPlayerManager();

        // 6 faces forming a semi-transparent illuminated cuboid (Dominion-style)
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(sizeX, WALL_THICKNESS, sizeZ), wallStateId);
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(0.0f, sizeY - WALL_THICKNESS, 0.0f), new Vector3f(sizeX, WALL_THICKNESS, sizeZ), wallStateId);
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(sizeX, sizeY, WALL_THICKNESS), wallStateId);
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, sizeZ - WALL_THICKNESS), new Vector3f(sizeX, sizeY, WALL_THICKNESS), wallStateId);
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(WALL_THICKNESS, sizeY, sizeZ), wallStateId);
        spawnBlockDisplay(pm, player, ids, ax, ay, az,
                new Vector3f(sizeX - WALL_THICKNESS, 0.0f, 0.0f), new Vector3f(WALL_THICKNESS, sizeY, sizeZ), wallStateId);

        if (originMarker != null && originMarker.getWorld() != null && originMarker.getWorld().equals(minCorner.getWorld())) {
            int originStateId = SpigotConversionUtil.fromBukkitBlockData(Material.LIME_STAINED_GLASS.createBlockData()).getGlobalId();
            spawnBlockDisplay(pm, player, ids,
                    originMarker.getBlockX(), originMarker.getBlockY(), originMarker.getBlockZ(),
                    new Vector3f(-0.02f, -0.02f, -0.02f), new Vector3f(1.04f, 1.04f, 1.04f), originStateId);
        }

        if (label != null) {
            spawnTextDisplay(pm, player, ids, ax + sizeX / 2.0, ay + sizeY + 0.65, az + sizeZ / 2.0, label);
        }

        registerGroup(player, key, ids, null, durationTicks);
    }

    @Override
    public void showMiniModel(
            Player player,
            String key,
            Location centerAnchor,
            List<DisplayBlock> blocks,
            float scale,
            boolean rotate,
            long durationTicks
    ) {
        if (!player.isOnline() || blocks.isEmpty() || centerAnchor.getWorld() == null) {
            return;
        }
        hide(player, key);

        var pm = PacketEvents.getAPI().getPlayerManager();
        List<Integer> ids = new ArrayList<>(blocks.size());
        List<ModelNode> nodes = new ArrayList<>(blocks.size());
        Vector3f scaleVec = new Vector3f(scale, scale, scale);

        double ax = centerAnchor.getX();
        double ay = centerAnchor.getY();
        double az = centerAnchor.getZ();

        for (DisplayBlock b : blocks) {
            int stateId;
            try {
                stateId = SpigotConversionUtil.fromBukkitBlockData(Bukkit.createBlockData(b.blockData())).getGlobalId();
            } catch (IllegalArgumentException ex) {
                continue;
            }
            float dx = (float) (b.dx() * scale);
            float dy = (float) (b.dy() * scale);
            float dz = (float) (b.dz() * scale);
            int entityId = spawnBlockDisplay(pm, player, ids, ax, ay, az,
                    new Vector3f(dx, dy, dz), scaleVec, stateId);
            if (rotate) {
                nodes.add(new ModelNode(entityId, dx, dy, dz));
            }
        }
        if (ids.isEmpty()) {
            return;
        }

        ScheduledTask rotateTask = null;
        if (rotate && !nodes.isEmpty()) {
            final float[] angle = {0.0f};
            rotateTask = player.getScheduler().runAtFixedRate(plugin, task -> {
                if (!player.isOnline()) {
                    return;
                }
                angle[0] += 0.14f;
                float a = angle[0];
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                Quaternion4f rotQ = new Quaternion4f(0.0f, (float) Math.sin(a / 2.0), 0.0f, (float) Math.cos(a / 2.0));
                for (ModelNode node : nodes) {
                    float rx = node.dx() * cos - node.dz() * sin;
                    float rz = node.dx() * sin + node.dz() * cos;
                    List<EntityData<?>> meta = EntityMetadataLayout.blockDisplayTransformUpdate(
                            new Vector3f(rx, node.dy(), rz), rotQ, 4);
                    pm.sendPacket(player, new WrapperPlayServerEntityMetadata(node.entityId(), meta));
                }
            }, null, 4L, 4L);
        }

        registerGroup(player, key, ids, rotateTask, durationTicks);
    }

    @Override
    public void showMarkerBeam(
            Player player,
            String key,
            Location target,
            Material beamMaterial,
            Component label,
            long durationTicks
    ) {
        if (!player.isOnline() || target.getWorld() == null) {
            return;
        }
        hide(player, key);

        var pm = PacketEvents.getAPI().getPlayerManager();
        List<Integer> ids = new ArrayList<>(2);
        int stateId = SpigotConversionUtil.fromBukkitBlockData(beamMaterial.createBlockData()).getGlobalId();
        spawnBlockDisplay(pm, player, ids, target.getX(), target.getY(), target.getZ(),
                new Vector3f(-0.09f, 0.0f, -0.09f), new Vector3f(0.18f, 8.0f, 0.18f), stateId);
        spawnTextDisplay(pm, player, ids, target.getX(), target.getY() + 2.2, target.getZ(), label);
        registerGroup(player, key, ids, null, durationTicks);
    }

    @Override
    public void hide(Player player, String key) {
        Map<String, OverlayGroup> map = activeOverlays.get(player.getUniqueId());
        if (map == null) {
            return;
        }
        OverlayGroup removed = map.remove(key);
        if (removed != null) {
            destroyGroup(player, removed);
        }
    }

    @Override
    public void hideAll(Player player) {
        Map<String, OverlayGroup> map = activeOverlays.remove(player.getUniqueId());
        if (map == null) {
            return;
        }
        for (OverlayGroup group : map.values()) {
            destroyGroup(player, group);
        }
    }

    @Override
    public void shutdown() {
        for (UUID uuid : List.copyOf(activeOverlays.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                hideAll(p);
            } else {
                Map<String, OverlayGroup> map = activeOverlays.remove(uuid);
                if (map != null) {
                    map.values().forEach(OverlayGroup::cancelTasks);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Map<String, OverlayGroup> map = activeOverlays.remove(event.getPlayer().getUniqueId());
        if (map != null) {
            map.values().forEach(OverlayGroup::cancelTasks);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        hideAll(event.getPlayer());
    }

    private void registerGroup(
            Player player,
            String key,
            List<Integer> ids,
            @Nullable ScheduledTask rotateTask,
            long durationTicks
    ) {
        int[] arr = ids.stream().mapToInt(Integer::intValue).toArray();
        OverlayGroup group = new OverlayGroup(arr);
        group.rotateTask = rotateTask;
        if (durationTicks > 0) {
            group.expiryTask = player.getScheduler().runDelayed(plugin, t -> hide(player, key), null, durationTicks);
        }
        activeOverlays.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>()).put(key, group);
    }

    private int spawnBlockDisplay(
            com.github.retrooper.packetevents.manager.player.PlayerManager pm,
            Player player,
            List<Integer> ids,
            double x,
            double y,
            double z,
            Vector3f translation,
            Vector3f scale,
            int blockStateId
    ) {
        int entityId = nextEntityId.getAndIncrement();
        ids.add(entityId);
        pm.sendPacket(player, new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(UUID.randomUUID()),
                EntityTypes.BLOCK_DISPLAY,
                new Vector3d(x, y, z),
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.empty()
        ));
        pm.sendPacket(player, new WrapperPlayServerEntityMetadata(
                entityId,
                EntityMetadataLayout.blockDisplayMetadata(translation, scale, IDENTITY_ROT, blockStateId, 0)
        ));
        return entityId;
    }

    private void spawnTextDisplay(
            com.github.retrooper.packetevents.manager.player.PlayerManager pm,
            Player player,
            List<Integer> ids,
            double x,
            double y,
            double z,
            Component text
    ) {
        int entityId = nextEntityId.getAndIncrement();
        ids.add(entityId);
        pm.sendPacket(player, new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(UUID.randomUUID()),
                EntityTypes.TEXT_DISPLAY,
                new Vector3d(x, y, z),
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.empty()
        ));
        pm.sendPacket(player, new WrapperPlayServerEntityMetadata(
                entityId,
                EntityMetadataLayout.textDisplayFullBright(text)
        ));
    }

    private static void destroyGroup(Player player, OverlayGroup group) {
        group.cancelTasks();
        if (player.isOnline() && group.entityIds.length > 0) {
            PacketEvents.getAPI().getPlayerManager().sendPacket(
                    player, new WrapperPlayServerDestroyEntities(group.entityIds));
        }
    }
}
