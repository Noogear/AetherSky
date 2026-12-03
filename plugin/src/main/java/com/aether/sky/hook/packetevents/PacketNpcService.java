package com.aether.sky.hook.packetevents;

import com.aether.hook.skin.SkinService;
import com.aether.hook.skin.SkinSource;
import com.aether.hook.skin.SkinsRestorerBridge;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.packet.PacketInteractionRouter;
import com.aether.packet.PacketSkinBridge;
import com.aether.packet.SpatialViewerTracker;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.runtime.spatial.ChunkKey;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Chunk-indexed packet-based zero-tick island NPC service powered by AetherLib's
 * {@link PacketDispatcher}, {@link PacketInteractionRouter}, and {@link SpatialViewerTracker}.
 */
public final class PacketNpcService implements NpcService, Listener {

    private volatile double viewDistance = 48.0;
    private volatile double viewDistanceSq = 48.0 * 48.0;
    private volatile int chunkRadius = 3;
    private volatile EntityType defaultEntityType = EntityTypes.VILLAGER;

    private static final byte ALL_SKIN_LAYERS = 0x7F;

    private final EntityIdAllocator entityIds;
    private final PacketDispatcher dispatcher;
    private final MetadataSchemaRegistry metadataSchema = new MetadataSchemaRegistry();
    private final @Nullable AetherScheduler scheduler;
    private final SkinService skinService;
    private final PacketInteractionRouter<NpcEntry> interactionRouter;
    private final SpatialViewerTracker viewerTracker = new SpatialViewerTracker();
    private final Map<UUID, NpcEntry> npcs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();
    private final Map<ChunkKey, CopyOnWriteArrayList<NpcEntry>> byChunk = new ConcurrentHashMap<>();
    private final Map<UUID, Set<NpcEntry>> visibleToPlayer = new ConcurrentHashMap<>();

    public PacketNpcService(Plugin plugin) {
        this(plugin, new EntityIdAllocator(), new PacketDispatcher());
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, new PacketDispatcher());
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds, PacketDispatcher dispatcher) {
        this.entityIds = Objects.requireNonNull(entityIds, "entityIds");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        SkinsRestorerBridge srBridge = new SkinsRestorerBridge();
        if (plugin != null) {
            srBridge.init(plugin, plugin.getSLF4JLogger(), null);
        }
        this.skinService = new SkinService(srBridge, CompletableFuture.delayedExecutor(0L, TimeUnit.MILLISECONDS));
        this.interactionRouter = new PacketInteractionRouter<>(plugin, 50L, (player, npc, sneaking, action) -> {
            IslandNpcInteractEvent.InteractionType type = switch (action) {
                case ATTACK -> IslandNpcInteractEvent.InteractionType.ATTACK;
                case INTERACT_AT -> IslandNpcInteractEvent.InteractionType.INTERACT_AT;
                default -> IslandNpcInteractEvent.InteractionType.INTERACT;
            };
            Bukkit.getPluginManager().callEvent(new IslandNpcInteractEvent(player, npc, type));
        });
        if (isPacketEventsReady()) {
            this.viewerTracker.seedOnlinePlayers();
        }
    }

    public PacketInteractionRouter<?> interactionRouter() {
        return interactionRouter;
    }

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        this.viewDistance = clamped;
        this.viewDistanceSq = clamped * clamped;
        this.chunkRadius = Math.max(1, (int) Math.ceil(clamped / 16.0));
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
        final ChunkKey chunkKey;
        final Component displayName;
        final @Nullable String skinName;
        final @Nullable SkinSource skinSource;
        final @Nullable EntityType explicitEntityType;
        volatile @Nullable SkinService.ResolvedSkin resolvedSkin;
        volatile boolean skinLookupStarted;
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();

        NpcEntry(UUID id, UUID islandId, int entityId, IslandPoint point, Component displayName, @Nullable String skinName) {
            this.id = id;
            this.islandId = islandId;
            this.entityId = entityId;
            this.entityUuid = UUID.randomUUID();
            this.point = point;
            this.chunkKey = new ChunkKey(
                    point.worldName(),
                    ((int) Math.floor(point.x())) >> 4,
                    ((int) Math.floor(point.z())) >> 4
            );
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

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public UUID islandId() {
            return islandId;
        }

        @Override
        public IslandPoint point() {
            return point;
        }

        @Override
        public Component displayName() {
            return displayName;
        }

        @Override
        public @Nullable String skinName() {
            return skinName;
        }

        @Override
        public void remove() {
            PacketNpcService.this.remove(id);
        }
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
        idsByIsland.computeIfAbsent(islandId, ignored -> ConcurrentHashMap.newKeySet()).add(id);
        byChunk.computeIfAbsent(entry.chunkKey, ignored -> new CopyOnWriteArrayList<>()).add(entry);
        interactionRouter.registerEntity(entityId, entry);
        if (Bukkit.getServer() != null) {
            World world = Bukkit.getWorld(point.worldName());
            if (world != null) {
                for (Player p : world.getPlayers()) {
                    Location loc = p.getLocation();
                    if (isInRange(loc, point)) {
                        User user = resolveUser(p);
                        if (user != null) {
                            viewerTracker.trackPlayer(p, loc);
                            if (visibleToPlayer.computeIfAbsent(p.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet()).add(entry)) {
                                spawnFor(p, user, entry);
                            }
                        }
                    }
                }
            }
        }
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
        CopyOnWriteArrayList<NpcEntry> bucket = byChunk.get(removed.chunkKey);
        if (bucket != null) {
            bucket.remove(removed);
            if (bucket.isEmpty()) {
                byChunk.remove(removed.chunkKey, bucket);
            }
        }
        interactionRouter.unregisterEntity(removed.entityId);
        for (UUID viewerId : removed.viewers) {
            Set<NpcEntry> playerSet = visibleToPlayer.get(viewerId);
            if (playerSet != null) {
                playerSet.remove(removed);
            }
        }
        List<User> users = resolveViewerUsers(removed.viewers);
        removed.viewers.clear();
        if (!users.isEmpty()) {
            dispatcher.broadcastSharedPacket(users, new WrapperPlayServerDestroyEntities(removed.entityId));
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
        syncPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        syncPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onIslandEnter(IslandEnterEvent event) {
        syncPlayer(event.player());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onIslandLeave(IslandLeaveEvent event) {
        syncPlayer(event.player());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        viewerTracker.untrackPlayer(pid);
        interactionRouter.clearPlayerDebounce(pid);
        Set<NpcEntry> visible = visibleToPlayer.remove(pid);
        if (visible != null) {
            for (NpcEntry entry : visible) {
                entry.viewers.remove(pid);
            }
        }
    }

    private void syncPlayer(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Location loc = player.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        User user = resolveUser(player);
        if (user != null) {
            viewerTracker.trackPlayer(player, loc);
        }

        UUID playerId = player.getUniqueId();
        String worldName = loc.getWorld().getName();
        int centerChunkX = loc.getBlockX() >> 4;
        int centerChunkZ = loc.getBlockZ() >> 4;
        int radius = chunkRadius;

        Set<NpcEntry> desired = new HashSet<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                CopyOnWriteArrayList<NpcEntry> bucket = byChunk.get(new ChunkKey(worldName, centerChunkX + dx, centerChunkZ + dz));
                if (bucket == null || bucket.isEmpty()) {
                    continue;
                }
                for (NpcEntry entry : bucket) {
                    if (isInRange(loc, entry.point)) {
                        desired.add(entry);
                    }
                }
            }
        }

        Set<NpcEntry> current = visibleToPlayer.computeIfAbsent(playerId, ignored -> ConcurrentHashMap.newKeySet());
        List<Integer> toDestroy = null;
        for (NpcEntry old : current) {
            if (!desired.contains(old)) {
                old.viewers.remove(playerId);
                current.remove(old);
                if (user != null) {
                    if (toDestroy == null) {
                        toDestroy = new ArrayList<>();
                    }
                    toDestroy.add(old.entityId);
                }
            }
        }
        if (toDestroy != null && !toDestroy.isEmpty() && user != null) {
            int[] entityIdArray = new int[toDestroy.size()];
            for (int i = 0; i < toDestroy.size(); i++) {
                entityIdArray[i] = toDestroy.get(i);
            }
            dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entityIdArray));
        }

        if (user != null) {
            for (NpcEntry entry : desired) {
                if (current.add(entry)) {
                    spawnFor(player, user, entry);
                }
            }
        }
    }

    private void spawnFor(Player player, User user, NpcEntry entry) {
        entry.viewers.add(player.getUniqueId());
        if (entry.isPlayerModel()) {
            SkinService.ResolvedSkin skin = entry.resolvedSkin;
            if (skin == null && entry.skinSource != null) {
                skin = skinService.resolveInstant(entry.skinSource, player.getUniqueId(), player.getName());
                if (skin != null && !(entry.skinSource instanceof SkinSource.Mirror)) {
                    entry.resolvedSkin = skin;
                } else if (skin == null && !entry.skinLookupStarted) {
                    entry.skinLookupStarted = true;
                    skinService.resolveAsync(entry.skinSource, player.getUniqueId(), player.getName())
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
        UserProfile profile = PacketSkinBridge.buildUserProfile(entry.entityUuid, skin);
        WrapperPlayServerPlayerInfoUpdate.PlayerInfo info = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                profile,
                false,
                0,
                GameMode.CREATIVE,
                entry.displayName,
                null
        );
        WrapperPlayServerPlayerInfoUpdate infoAdd = new WrapperPlayServerPlayerInfoUpdate(
                EnumSet.of(
                        WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                        WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
                        WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_DISPLAY_NAME
                ),
                info
        );
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
                entry.entityId,
                Optional.of(entry.entityUuid),
                EntityTypes.PLAYER,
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
                        new EntityData<>(metadataSchema.playerSkinPartsIndex(), EntityDataTypes.BYTE, ALL_SKIN_LAYERS),
                        new EntityData<>(MetadataSchemaRegistry.ENTITY_CUSTOM_NAME, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.of(entry.displayName)),
                        new EntityData<>(MetadataSchemaRegistry.ENTITY_CUSTOM_NAME_VISIBLE, EntityDataTypes.BOOLEAN, true)
                )
        );
        WrapperPlayServerEntityHeadLook headLook = new WrapperPlayServerEntityHeadLook(entry.entityId, entry.point.yaw());
        List<PacketWrapper<?>> packets = List.of(infoAdd, spawn, meta, headLook);
        dispatcher.writeAtomicBundle(user, packets);
        if (scheduler != null) {
            scheduler.runAsyncLater(() -> {
                if (npcs.containsKey(entry.id) && user.getChannel() != null) {
                    dispatcher.writeOrSend(user, new WrapperPlayServerPlayerInfoRemove(entry.entityUuid));
                }
            }, 1000L, TimeUnit.MILLISECONDS);
        }
    }

    private void refreshPlayerNpcSkin(NpcEntry entry, SkinService.ResolvedSkin resolved) {
        if (!npcs.containsKey(entry.id)) {
            return;
        }
        List<User> users = resolveViewerUsers(entry.viewers);
        for (User user : users) {
            dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
            sendPlayerNpcPackets(user, entry, resolved);
        }
    }

    private static boolean isPacketEventsReady() {
        var api = PacketEvents.getAPI();
        return api != null && api.isLoaded();
    }

    private static @Nullable User resolveUser(Player player) {
        var api = PacketEvents.getAPI();
        return api != null && api.isLoaded() ? api.getPlayerManager().getUser(player) : null;
    }

    private static List<User> resolveViewerUsers(Set<UUID> viewerIds) {
        if (viewerIds.isEmpty()) {
            return List.of();
        }
        List<User> users = new ArrayList<>(viewerIds.size());
        for (UUID viewerId : viewerIds) {
            Player p = Bukkit.getPlayer(viewerId);
            if (p != null && p.isOnline()) {
                User u = resolveUser(p);
                if (u != null) {
                    users.add(u);
                }
            }
        }
        return users;
    }

    private boolean isInRange(Location loc, IslandPoint point) {
        if (loc.getWorld() == null || !loc.getWorld().getName().equalsIgnoreCase(point.worldName())) {
            return false;
        }
        double dx = loc.getX() - point.x();
        double dy = loc.getY() - point.y();
        double dz = loc.getZ() - point.z();
        return (dx * dx + dy * dy + dz * dz) <= viewDistanceSq;
    }
}
