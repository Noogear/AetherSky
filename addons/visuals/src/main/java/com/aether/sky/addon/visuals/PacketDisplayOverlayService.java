package com.aether.sky.addon.visuals;

import com.aether.common.math.FastTrig;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.github.retrooper.packetevents.PacketEvents;
import com.aether.packet.AetherNettyIngress;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zero-entity-overhead {@link DisplayOverlayService} sending flicker-free atomic bundles of
 * {@code BlockDisplay} and {@code TextDisplay} packets via AetherLib's {@link PacketDispatcher}.
 */
public final class PacketDisplayOverlayService implements DisplayOverlayService, Listener {

    private static final float WALL_THICKNESS = 0.05f;
    private static final Quaternion4f IDENTITY_ROT = new Quaternion4f(0.0f, 0.0f, 0.0f, 1.0f);
    private static final int MAX_ENTITIES_PER_BUNDLE = 2_000;
    private static final long ROTATION_PERIOD_TICKS = 8L;
    private static final float ROTATION_STEP = 0.28f;
    private static final String LIME_STAINED_GLASS = "minecraft:lime_stained_glass";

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

    private final AetherScheduler scheduler;
    private final EntityIdAllocator entityIds;
    private final PacketDispatcher dispatcher;
    private final Cache<String, Integer> blockStateIdCache = Caffeine.newBuilder().maximumSize(4_096).build();
    private final Map<UUID, Map<String, OverlayGroup>> activeOverlays = new ConcurrentHashMap<>();

    public PacketDisplayOverlayService(Plugin plugin) {
        this(plugin, new EntityIdAllocator(), PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketDisplayOverlayService(Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketDisplayOverlayService(Plugin plugin, EntityIdAllocator entityIds, PacketDispatcher dispatcher) {
        this.scheduler = new AetherScheduler(plugin);
        this.entityIds = Objects.requireNonNull(entityIds, "entityIds");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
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
        User user = resolveUser(player);
        if (user == null) {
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
        List<PacketWrapper<?>> packets = new ArrayList<>(16);

        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(sizeX, WALL_THICKNESS, sizeZ), wallStateId, 0);
        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(0.0f, sizeY - WALL_THICKNESS, 0.0f), new Vector3f(sizeX, WALL_THICKNESS, sizeZ), wallStateId, 0);
        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(sizeX, sizeY, WALL_THICKNESS), wallStateId, 0);
        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, sizeZ - WALL_THICKNESS), new Vector3f(sizeX, sizeY, WALL_THICKNESS), wallStateId, 0);
        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(0.0f, 0.0f, 0.0f), new Vector3f(WALL_THICKNESS, sizeY, sizeZ), wallStateId, 0);
        appendBlockDisplay(packets, ids, ax, ay, az,
                new Vector3f(sizeX - WALL_THICKNESS, 0.0f, 0.0f), new Vector3f(WALL_THICKNESS, sizeY, sizeZ), wallStateId, 0);

        if (originMarker != null && originMarker.getWorld() != null && originMarker.getWorld().equals(minCorner.getWorld())) {
            int originStateId = resolveBlockStateId(serverClientVersion(), LIME_STAINED_GLASS);
            if (originStateId < 0) {
                originStateId = SpigotConversionUtil.fromBukkitBlockData(Material.LIME_STAINED_GLASS.createBlockData()).getGlobalId();
            }
            appendBlockDisplay(packets, ids,
                    originMarker.getBlockX(), originMarker.getBlockY(), originMarker.getBlockZ(),
                    new Vector3f(-0.02f, -0.02f, -0.02f), new Vector3f(1.04f, 1.04f, 1.04f), originStateId, 0);
        }

        if (label != null) {
            appendTextDisplay(packets, ids, ax + sizeX / 2.0, ay + sizeY + 0.65, az + sizeZ / 2.0, label);
        }

        dispatcher.writeAtomicBundle(user, packets);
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
        User user = resolveUser(player);
        if (user == null) {
            return;
        }
        hide(player, key);

        List<Integer> ids = new ArrayList<>(blocks.size());
        List<PacketWrapper<?>> batch = new ArrayList<>(Math.min(blocks.size(), MAX_ENTITIES_PER_BUNDLE) * 2);
        List<ModelNode> nodes = new ArrayList<>(blocks.size());
        Vector3f scaleVec = new Vector3f(scale, scale, scale);
        ClientVersion serverVersion = serverClientVersion();
        int interpDuration = rotate ? (int) ROTATION_PERIOD_TICKS : 0;

        double ax = centerAnchor.getX();
        double ay = centerAnchor.getY();
        double az = centerAnchor.getZ();
        int batchEntities = 0;

        for (DisplayBlock b : blocks) {
            int stateId = resolveBlockStateId(serverVersion, b.blockData());
            if (stateId < 0) {
                continue;
            }
            float dx = (float) (b.dx() * scale);
            float dy = (float) (b.dy() * scale);
            float dz = (float) (b.dz() * scale);
            int entityId = appendBlockDisplay(batch, ids, ax, ay, az,
                    new Vector3f(dx, dy, dz), scaleVec, stateId, interpDuration);
            if (rotate) {
                nodes.add(new ModelNode(entityId, dx, dy, dz));
            }
            batchEntities++;
            if (batchEntities >= MAX_ENTITIES_PER_BUNDLE) {
                dispatcher.writeAtomicBundle(user, batch);
                batch = new ArrayList<>(MAX_ENTITIES_PER_BUNDLE * 2);
                batchEntities = 0;
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        if (!batch.isEmpty()) {
            dispatcher.writeAtomicBundle(user, batch);
        }

        ScheduledTask rotateTask = null;
        if (rotate && !nodes.isEmpty()) {
            final float[] angle = {0.0f};
            final User rotationUser = user;
            rotateTask = scheduler.runForEntityTimer(player, task -> {
                if (!player.isOnline()) {
                    return;
                }
                angle[0] += ROTATION_STEP;
                float a = angle[0];
                float cos = (float) FastTrig.cos(a);
                float sin = (float) FastTrig.sin(a);
                Quaternion4f rotQ = new Quaternion4f(0.0f, (float) FastTrig.sin(a * 0.5), 0.0f, (float) FastTrig.cos(a * 0.5));
                List<PacketWrapper<?>> frame = new ArrayList<>(nodes.size());
                for (ModelNode node : nodes) {
                    float rx = node.dx() * cos - node.dz() * sin;
                    float rz = node.dx() * sin + node.dz() * cos;
                    List<EntityData<?>> meta = List.of(
                            new EntityData<>(MetadataSchemaRegistry.DISPLAY_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                            new EntityData<>(MetadataSchemaRegistry.DISPLAY_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(rx, node.dy(), rz)),
                            new EntityData<>(MetadataSchemaRegistry.DISPLAY_LEFT_ROTATION, EntityDataTypes.QUATERNION, rotQ)
                    );
                    frame.add(new WrapperPlayServerEntityMetadata(node.entityId(), meta));
                }
                dispatcher.writeOrSendBatch(rotationUser, frame);
            }, null, ROTATION_PERIOD_TICKS, ROTATION_PERIOD_TICKS);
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
        User user = resolveUser(player);
        if (user == null) {
            return;
        }
        hide(player, key);

        List<Integer> ids = new ArrayList<>(2);
        List<PacketWrapper<?>> packets = new ArrayList<>(4);
        int stateId = SpigotConversionUtil.fromBukkitBlockData(beamMaterial.createBlockData()).getGlobalId();
        appendBlockDisplay(packets, ids, target.getX(), target.getY(), target.getZ(),
                new Vector3f(-0.09f, 0.0f, -0.09f), new Vector3f(0.18f, 8.0f, 0.18f), stateId, 0);
        appendTextDisplay(packets, ids, target.getX(), target.getY() + 2.2, target.getZ(), label);
        dispatcher.writeAtomicBundle(user, packets);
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
        if (map == null || map.isEmpty()) {
            return;
        }
        List<OverlayGroup> groups = List.copyOf(map.values());
        int total = 0;
        for (OverlayGroup group : groups) {
            group.cancelTasks();
            total += group.entityIds.length;
        }
        if (total == 0 || !player.isOnline()) {
            return;
        }
        User user = resolveUser(player);
        if (user == null) {
            return;
        }
        int[] allIds = new int[total];
        int offset = 0;
        for (OverlayGroup group : groups) {
            System.arraycopy(group.entityIds, 0, allIds, offset, group.entityIds.length);
            offset += group.entityIds.length;
        }
        dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(allIds));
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
            group.expiryTask = scheduler.runForEntityLater(player, () -> hide(player, key), null, durationTicks);
        }
        activeOverlays.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>()).put(key, group);
    }

    private int appendBlockDisplay(
            List<PacketWrapper<?>> out,
            List<Integer> ids,
            double x,
            double y,
            double z,
            Vector3f translation,
            Vector3f scale,
            int blockStateId,
            int transformInterpDuration
    ) {
        int entityId = entityIds.nextEntityId();
        ids.add(entityId);
        out.add(new WrapperPlayServerSpawnEntity(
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
        out.add(new WrapperPlayServerEntityMetadata(
                entityId,
                List.of(
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_TRANSFORM_INTERP_DURATION, EntityDataTypes.INT, transformInterpDuration),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_TRANSLATION, EntityDataTypes.VECTOR3F, translation),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_SCALE, EntityDataTypes.VECTOR3F, scale),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_LEFT_ROTATION, EntityDataTypes.QUATERNION, IDENTITY_ROT),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_BRIGHTNESS, EntityDataTypes.INT, MetadataSchemaRegistry.FULL_BRIGHT_OVERRIDE),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_VIEW_RANGE, EntityDataTypes.FLOAT, 2.0f),
                        new EntityData<>(MetadataSchemaRegistry.BLOCK_DISPLAY_STATE, EntityDataTypes.BLOCK_STATE, blockStateId)
                )
        ));
        return entityId;
    }

    private static ClientVersion serverClientVersion() {
        try {
            var api = PacketEvents.getAPI();
            if (api != null && api.getServerManager() != null) {
                return api.getServerManager().getVersion().toClientVersion();
            }
        } catch (Throwable ignored) {
        }
        return ClientVersion.getLatest();
    }

    private int resolveBlockStateId(@Nullable ClientVersion serverVersion, @Nullable String rawBlockData) {
        if (rawBlockData == null || rawBlockData.isBlank()) {
            return -1;
        }
        Integer cached = blockStateIdCache.getIfPresent(rawBlockData);
        if (cached != null) {
            return cached;
        }
        ClientVersion version = serverVersion != null ? serverVersion : serverClientVersion();
        try {
            String trimmed = rawBlockData.trim();
            boolean expectsAir = trimmed.equalsIgnoreCase("minecraft:air") || trimmed.equalsIgnoreCase("air");
            WrappedBlockState state = WrappedBlockState.getByString(version, rawBlockData, false);
            if (state != null && (expectsAir || state.getGlobalId() != 0)) {
                int id = state.getGlobalId();
                blockStateIdCache.put(rawBlockData, id);
                return id;
            }
            // WrappedBlockState.getByString returns AIR (never null) for unrecognized or
            // non-canonical property orders; fall back to Bukkit's data parser before caching.
            int fallback = SpigotConversionUtil.fromBukkitBlockData(org.bukkit.Bukkit.createBlockData(rawBlockData)).getGlobalId();
            if (expectsAir || fallback != 0) {
                blockStateIdCache.put(rawBlockData, fallback);
                return fallback;
            }
            return -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void appendTextDisplay(
            List<PacketWrapper<?>> out,
            List<Integer> ids,
            double x,
            double y,
            double z,
            Component text
    ) {
        int entityId = entityIds.nextEntityId();
        ids.add(entityId);
        out.add(new WrapperPlayServerSpawnEntity(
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
        out.add(new WrapperPlayServerEntityMetadata(
                entityId,
                List.of(
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_BILLBOARD, EntityDataTypes.BYTE, (byte) 3),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_BRIGHTNESS, EntityDataTypes.INT, MetadataSchemaRegistry.FULL_BRIGHT_OVERRIDE),
                        new EntityData<>(MetadataSchemaRegistry.DISPLAY_VIEW_RANGE, EntityDataTypes.FLOAT, 2.0f),
                        new EntityData<>(MetadataSchemaRegistry.TEXT_DISPLAY_TEXT, EntityDataTypes.ADV_COMPONENT, text)
                )
        ));
    }

    private void destroyGroup(Player player, OverlayGroup group) {
        group.cancelTasks();
        if (player.isOnline() && group.entityIds.length > 0) {
            User user = resolveUser(player);
            if (user != null) {
                dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(group.entityIds));
            }
        }
    }

    private static @Nullable User resolveUser(Player player) {
        return AetherNettyIngress.user(player.getUniqueId());
    }
}
