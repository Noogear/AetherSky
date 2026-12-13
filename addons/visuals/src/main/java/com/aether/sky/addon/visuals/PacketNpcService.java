package com.aether.sky.addon.visuals;

import com.aether.hook.skin.SkinService;
import com.aether.hook.skin.SkinSource;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.packet.PacketInteractionRouter;
import com.aether.packet.PacketItemFactory;
import com.aether.packet.PaperChunkVisibilityBridge;
import com.aether.packet.VirtualEntity;
import com.aether.packet.VisibilityMode;
import com.aether.packet.WorldSpatialGrid;
import com.aether.runtime.spatial.AsyncSpatialEngine;
import com.aether.runtime.spatial.PlayerPose;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunk-indexed packet-based zero-tick island NPC service powered by AetherLib's
 * {@link PacketDispatcher}, {@link PacketInteractionRouter}, {@link WorldSpatialGrid},
 * {@link PaperChunkVisibilityBridge}, and {@link AsyncSpatialEngine}.
 */
public final class PacketNpcService implements NpcService, Listener {

    private record ChunkBucketKey(String worldLower, long chunkKey) {}

    private volatile EntityType defaultEntityType = EntityTypes.VILLAGER;

    private static final byte ALL_SKIN_LAYERS = 0x7F;
    private static final double HYSTERESIS = 3.0;

    private final EntityIdAllocator entityIds;
    private final PacketDispatcher dispatcher;
    private final MetadataSchemaRegistry metadataSchema = new MetadataSchemaRegistry();
    private final SkinService skinService;
    private final PacketInteractionRouter<NpcEntry> interactionRouter;
    private final WorldSpatialGrid spatialGrid = new WorldSpatialGrid();

    private final Map<UUID, NpcEntry> npcs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();
    private final Map<UUID, ChunkBucketKey> idToBucket = new ConcurrentHashMap<>();
    private final Map<ChunkBucketKey, Set<UUID>> byChunk = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> byWorld = new ConcurrentHashMap<>();
    private final Map<UUID, ConcurrentHashMap<UUID, User>> npcViewers = new ConcurrentHashMap<>();

    private volatile @Nullable PaperChunkVisibilityBridge chunkBridge;
    private volatile VisibilityMode mode = VisibilityMode.CHUNK_ONLY;
    private volatile double viewDistance = 32.0;

    public PacketNpcService(Plugin plugin) {
        this(plugin, new EntityIdAllocator(), PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds, PacketDispatcher dispatcher) {
        this.entityIds = Objects.requireNonNull(entityIds, "entityIds");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.skinService = SkinService.sharedOrLocal(plugin);
        this.interactionRouter = PacketInteractionRouter.sharedOrLocal(plugin, 50L, (player, npc, sneaking, action) -> {
            IslandNpcInteractEvent.InteractionType type = switch (action) {
                case ATTACK -> IslandNpcInteractEvent.InteractionType.ATTACK;
                case INTERACT_AT -> IslandNpcInteractEvent.InteractionType.INTERACT_AT;
                default -> IslandNpcInteractEvent.InteractionType.INTERACT;
            };
            Bukkit.getPluginManager().callEvent(new IslandNpcInteractEvent(player, npc, type));
        });
    }

    public PacketInteractionRouter<?> interactionRouter() {
        return interactionRouter;
    }

    public void setViewDistance(double blocks) {
        this.viewDistance = Math.max(8.0, blocks);
        this.mode = blocks < 32 ? VisibilityMode.NEAR_RADIUS : VisibilityMode.CHUNK_ONLY;
    }

    public void setDefaultEntityType(@Nullable String rawEntityType) {
        this.defaultEntityType = parseEntityType(rawEntityType, EntityTypes.VILLAGER);
    }

    public static EntityType parseEntityType(@Nullable String raw, EntityType fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.equals("default") || norm.equals("none")) {
            return fallback;
        }
        if (!norm.contains(":")) {
            norm = "minecraft:" + norm;
        }
        EntityType resolved = EntityTypes.getByName(norm);
        return resolved != null ? resolved : fallback;
    }

    private final class NpcEntry implements NpcHandle {
        final UUID id;
        final UUID islandId;
        final int entityId;
        final UUID entityUuid;
        final IslandPoint point;
        final Component displayName;
        final @Nullable String skinName;
        final @Nullable SkinSource skinSource;
        final @Nullable EntityType explicitEntityType;
        volatile @Nullable SkinService.ResolvedSkin resolvedSkin;
        volatile boolean skinLookupStarted;

        NpcEntry(UUID id, UUID islandId, int entityId, IslandPoint point, Component displayName, @Nullable String skinName) {
            this.id = id;
            this.islandId = islandId;
            this.entityId = entityId;
            this.entityUuid = UUID.randomUUID();
            this.point = point;
            this.displayName = displayName;
            this.skinName = (skinName != null && !skinName.isBlank()) ? skinName.trim() : null;
            if (this.skinName != null && this.skinName.toLowerCase(Locale.ROOT).startsWith("entity:")) {
                String typeToken = this.skinName.substring("entity:".length()).trim();
                this.explicitEntityType = parseEntityType(typeToken, EntityTypes.VILLAGER);
                this.skinSource = null;
            } else if (this.skinName != null
                    && !"villager".equalsIgnoreCase(this.skinName)
                    && !"default".equalsIgnoreCase(this.skinName)
                    && !"none".equalsIgnoreCase(this.skinName)) {
                this.explicitEntityType = null;
                this.skinSource = SkinSource.parse(this.skinName);
            } else {
                this.explicitEntityType = "villager".equalsIgnoreCase(this.skinName) ? EntityTypes.VILLAGER : null;
                this.skinSource = null;
            }
        }

        boolean isPlayerModel() {
            return skinSource != null || EntityTypes.PLAYER.equals(resolvedEntityType());
        }

        EntityType resolvedEntityType() {
            return explicitEntityType != null ? explicitEntityType : defaultEntityType;
        }

        @Override public UUID id() { return id; }
        @Override public UUID islandId() { return islandId; }
        @Override public IslandPoint point() { return point; }
        @Override public Component displayName() { return displayName; }
        @Override public @Nullable String skinName() { return skinName; }
        @Override public void remove() { PacketNpcService.this.remove(id); }
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public NpcHandle spawn(UUID islandId, IslandPoint point, Component displayName, @Nullable String skinPlayerName) {
        UUID id = UUID.randomUUID();
        int entityId = entityIds.nextEntityId();
        NpcEntry entry = new NpcEntry(id, islandId, entityId, point, displayName, skinPlayerName);
        npcs.put(id, entry);
        idsByIsland.computeIfAbsent(islandId, _ -> ConcurrentHashMap.newKeySet()).add(id);
        interactionRouter.registerEntity(entityId, entry);
        indexNpc(entry);
        refreshNpcVisibility(entry);
        return entry;
    }

    @Override
    public Optional<NpcHandle> get(UUID npcId) {
        return Optional.ofNullable(npcs.get(npcId));
    }

    @Override
    public void remove(UUID npcId) {
        NpcEntry removed = npcs.remove(npcId);
        if (removed == null) {
            return;
        }
        Set<UUID> islandSet = idsByIsland.get(removed.islandId);
        if (islandSet != null) {
            islandSet.remove(npcId);
            if (islandSet.isEmpty()) {
                idsByIsland.remove(removed.islandId, islandSet);
            }
        }
        interactionRouter.unregisterEntity(removed.entityId);
        unindexNpc(npcId);
        ConcurrentHashMap<UUID, User> viewers = npcViewers.remove(npcId);
        if (viewers != null) {
            for (User user : viewers.values()) {
                dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(removed.entityId));
            }
        }
    }

    @Override
    public void removeAllForIsland(UUID islandId) {
        Set<UUID> islandSet = idsByIsland.get(islandId);
        if (islandSet == null || islandSet.isEmpty()) {
            return;
        }
        for (UUID npcId : List.copyOf(islandSet)) {
            remove(npcId);
        }
    }

    public void shutdown() {
        for (UUID islandId : List.copyOf(idsByIsland.keySet())) {
            removeAllForIsland(islandId);
        }
        npcs.clear();
        byChunk.clear();
        byWorld.clear();
        idToBucket.clear();
        npcViewers.clear();
    }

    @Override
    public Collection<NpcHandle> listForIsland(UUID islandId) {
        Set<UUID> islandSet = idsByIsland.get(islandId);
        if (islandSet == null || islandSet.isEmpty()) {
            return List.of();
        }
        List<NpcHandle> out = new ArrayList<>(islandSet.size());
        for (UUID npcId : islandSet) {
            NpcEntry entry = npcs.get(npcId);
            if (entry != null) {
                out.add(entry);
            }
        }
        return Collections.unmodifiableList(out);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        skinService.refreshIfChanged(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        interactionRouter.clearPlayerDebounce(pid);
        removeViewer(pid);
    }

    PaperChunkVisibilityBridge.Handle attachChunkVisibility(Plugin owner, PaperChunkVisibilityBridge bridge) {
        this.chunkBridge = bridge;
        AsyncSpatialEngine spatial = AsyncSpatialEngine.sharedOrLocal(owner);
        var chunkHandle = bridge.subscribe(owner, this::onChunkChange, this::removeViewer);
        var moveHandle = spatial.subscribeAsync(owner, 1.5, 100L, null, this::onPlayerPose);
        return () -> {
            chunkHandle.close();
            moveHandle.close();
        };
    }

    private void indexNpc(NpcEntry entry) {
        String worldLower = entry.point.worldName().toLowerCase(Locale.ROOT);
        ChunkBucketKey bucket = new ChunkBucketKey(worldLower, packChunkKey(entry.point.x(), entry.point.z()));
        idToBucket.put(entry.id, bucket);
        byChunk.computeIfAbsent(bucket, _ -> ConcurrentHashMap.newKeySet()).add(entry.id);
        byWorld.computeIfAbsent(worldLower, _ -> ConcurrentHashMap.newKeySet()).add(entry.id);
        npcViewers.computeIfAbsent(entry.id, _ -> new ConcurrentHashMap<>());
    }

    private void unindexNpc(UUID npcId) {
        ChunkBucketKey bucket = idToBucket.remove(npcId);
        if (bucket == null) return;
        Set<UUID> chunkSet = byChunk.get(bucket);
        if (chunkSet != null) {
            chunkSet.remove(npcId);
            if (chunkSet.isEmpty()) byChunk.remove(bucket, chunkSet);
        }
        Set<UUID> worldSet = byWorld.get(bucket.worldLower());
        if (worldSet != null) {
            worldSet.remove(npcId);
            if (worldSet.isEmpty()) byWorld.remove(bucket.worldLower(), worldSet);
        }
    }

    private void onChunkChange(UUID playerId, String worldLower, long chunkKey, boolean loaded) {
        Set<UUID> ids = byChunk.get(new ChunkBucketKey(worldLower, chunkKey));
        if (ids == null || ids.isEmpty()) return;
        User user = loaded ? resolveUser(playerId) : null;
        for (UUID npcId : ids) {
            NpcEntry entry = npcs.get(npcId);
            if (entry == null) continue;
            if (mode == VisibilityMode.CHUNK_ONLY) {
                if (loaded && user != null) {
                    enterViewer(entry, playerId, user);
                } else {
                    leaveViewer(entry, playerId);
                }
            } else if (!loaded) {
                leaveViewer(entry, playerId);
            }
        }
    }

    private void onPlayerPose(PlayerPose pose) {
        UUID playerId = pose.playerId();
        String worldLower = pose.worldKey().toLowerCase(Locale.ROOT);
        User user = resolveUser(playerId);
        spatialGrid.updatePlayer(playerId, user, worldId(worldLower), pose.x(), pose.y(), pose.z());
        if (mode != VisibilityMode.NEAR_RADIUS) return;

        double enterSq = viewDistance * viewDistance;
        double leaveSq = (viewDistance + HYSTERESIS) * (viewDistance + HYSTERESIS);
        Set<UUID> worldIds = byWorld.getOrDefault(worldLower, Set.of());

        for (Map.Entry<UUID, ConcurrentHashMap<UUID, User>> e : npcViewers.entrySet()) {
            if (!e.getValue().containsKey(playerId)) continue;
            NpcEntry entry = npcs.get(e.getKey());
            if (entry == null || !worldIds.contains(entry.id)
                    || distSq(entry.point, pose.x(), pose.y(), pose.z()) > leaveSq) {
                if (entry != null) leaveViewer(entry, playerId);
                else e.getValue().remove(playerId);
            }
        }
        if (user == null) return;
        for (UUID npcId : worldIds) {
            NpcEntry entry = npcs.get(npcId);
            if (entry == null) continue;
            if (distSq(entry.point, pose.x(), pose.y(), pose.z()) <= enterSq) {
                enterViewer(entry, playerId, user);
            }
        }
    }

    private void refreshNpcVisibility(NpcEntry entry) {
        String worldLower = entry.point.worldName().toLowerCase(Locale.ROOT);
        if (mode == VisibilityMode.CHUNK_ONLY) {
            PaperChunkVisibilityBridge bridge = this.chunkBridge;
            if (bridge == null) return;
            long chunkKey = packChunkKey(entry.point.x(), entry.point.z());
            for (UUID viewerId : bridge.viewers(worldLower, chunkKey)) {
                User user = resolveUser(viewerId);
                if (user != null) enterViewer(entry, viewerId, user);
            }
            return;
        }
        for (WorldSpatialGrid.ViewerEntry v : spatialGrid.queryNearbyUsers(
                worldId(worldLower), entry.point.x(), entry.point.y(), entry.point.z(), viewDistance)) {
            User user = v.user() != null ? v.user() : resolveUser(v.uuid());
            if (user != null) enterViewer(entry, v.uuid(), user);
        }
    }

    private void removeViewer(UUID playerId) {
        spatialGrid.removePlayer(playerId);
        for (Map.Entry<UUID, ConcurrentHashMap<UUID, User>> e : npcViewers.entrySet()) {
            User user = e.getValue().remove(playerId);
            if (user != null) {
                NpcEntry entry = npcs.get(e.getKey());
                if (entry != null) {
                    dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
                }
            }
        }
    }

    private void enterViewer(NpcEntry entry, UUID playerId, User user) {
        ConcurrentHashMap<UUID, User> viewers = npcViewers.computeIfAbsent(entry.id, _ -> new ConcurrentHashMap<>());
        if (viewers.putIfAbsent(playerId, user) == null) {
            spawnFor(playerId, user, entry);
        }
    }

    private void leaveViewer(NpcEntry entry, UUID playerId) {
        ConcurrentHashMap<UUID, User> viewers = npcViewers.get(entry.id);
        if (viewers == null) return;
        User user = viewers.remove(playerId);
        if (user != null) {
            dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
        }
    }

    private void spawnFor(UUID playerId, User user, NpcEntry entry) {
        if (entry.isPlayerModel()) {
            SkinService.ResolvedSkin skin = entry.resolvedSkin;
            if (skin == null && entry.skinSource != null) {
                skin = skinService.resolveInstant(entry.skinSource, playerId, user.getName());
                if (skin != null && !(entry.skinSource instanceof SkinSource.Mirror)) {
                    entry.resolvedSkin = skin;
                } else if (skin == null && !entry.skinLookupStarted) {
                    entry.skinLookupStarted = true;
                    skinService.resolveAsync(entry.skinSource, playerId, user.getName())
                            .thenAccept(opt -> opt.ifPresent(resolved -> {
                                if (!(entry.skinSource instanceof SkinSource.Mirror)) {
                                    entry.resolvedSkin = resolved;
                                }
                                refreshPlayerNpcSkin(entry, resolved);
                            }));
                }
            }
            sendPlayerNpcPackets(user, entry, skin);
            return;
        }
        EntityType entityType = entry.resolvedEntityType();
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
                entry.entityId,
                Optional.of(entry.entityUuid),
                entityType,
                new Vector3d(entry.point.x(), entry.point.y(), entry.point.z()),
                entry.point.pitch(),
                entry.point.yaw(),
                entry.point.yaw(),
                0,
                Optional.empty()
        );
        WrapperPlayServerEntityMetadata meta = new WrapperPlayServerEntityMetadata(
                entry.entityId,
                List.of(
                        new EntityData<>(MetadataSchemaRegistry.ENTITY_CUSTOM_NAME, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.of(entry.displayName)),
                        new EntityData<>(MetadataSchemaRegistry.ENTITY_CUSTOM_NAME_VISIBLE, EntityDataTypes.BOOLEAN, true)
                )
        );
        dispatcher.writeAtomicBundle(user, List.of(spawn, meta));
    }

    private void sendPlayerNpcPackets(User user, NpcEntry entry, @Nullable SkinService.ResolvedSkin skin) {
        UserProfile profile = PacketItemFactory.buildUserProfile(entry.entityUuid, skin);
        var mannequin = VirtualEntity.humanoid(entry.entityId, entry.entityUuid, metadataSchema);
        mannequin.setPlayerProfile(profile);
        mannequin.metadata().setPlayerSkinParts(ALL_SKIN_LAYERS);
        mannequin.metadata().setCustomName(entry.displayName);
        mannequin.metadata().setCustomNameVisible(true);
        var packets = new ArrayList<PacketWrapper<?>>(3);
        mannequin.appendSpawnPackets(entry.point.x(), entry.point.y(), entry.point.z(),
                entry.point.yaw(), entry.point.pitch(), packets);
        dispatcher.writeAtomicBundle(user, packets);
    }

    private void refreshPlayerNpcSkin(NpcEntry entry, SkinService.ResolvedSkin resolved) {
        if (npcs.get(entry.id) != entry) {
            return;
        }
        ConcurrentHashMap<UUID, User> viewers = npcViewers.get(entry.id);
        if (viewers == null || viewers.isEmpty()) return;
        for (User user : List.copyOf(viewers.values())) {
            dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
            sendPlayerNpcPackets(user, entry, resolved);
        }
    }

    private static @Nullable User resolveUser(UUID playerId) {
        if (Bukkit.getServer() == null) return null;
        var api = PacketEvents.getAPI();
        if (api == null || !api.isLoaded()) return null;
        Player player = Bukkit.getPlayer(playerId);
        return player != null ? api.getPlayerManager().getUser(player) : null;
    }

    private static long packChunkKey(double x, double z) {
        int cx = (int) Math.floor(x) >> 4;
        int cz = (int) Math.floor(z) >> 4;
        return (((long) cx) << 32) ^ (cz & 0xffffffffL);
    }

    private static UUID worldId(String worldLower) {
        return UUID.nameUUIDFromBytes(worldLower.getBytes(StandardCharsets.UTF_8));
    }

    private static double distSq(IslandPoint p, double x, double y, double z) {
        double dx = p.x() - x;
        double dy = p.y() - y;
        double dz = p.z() - z;
        return dx * dx + dy * dy + dz * dz;
    }
}
