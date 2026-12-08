package com.aether.sky.addon.visuals;

import com.aether.hook.skin.SkinService;
import com.aether.hook.skin.SkinSource;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.packet.VirtualEntity;
import com.aether.packet.PacketInteractionRouter;
import com.aether.packet.PacketItemFactory;
import com.aether.packet.ChunkSpatialVisibilityIndex;
import com.aether.packet.VisibilityMode;
import com.aether.packet.PaperChunkVisibilityBridge;
import com.aether.runtime.scheduler.AetherScheduler;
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
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Chunk-indexed packet-based zero-tick island NPC service powered by AetherLib's
 * {@link PacketDispatcher}, {@link PacketInteractionRouter}, and {@link ChunkSpatialVisibilityIndex}.
 */
public final class PacketNpcService implements NpcService, Listener {

    private volatile EntityType defaultEntityType = EntityTypes.VILLAGER;

    private static final byte ALL_SKIN_LAYERS = 0x7F;

    private final EntityIdAllocator entityIds;
    private final PacketDispatcher dispatcher;
    private final MetadataSchemaRegistry metadataSchema = new MetadataSchemaRegistry();
    private final @Nullable AetherScheduler scheduler;
    private final SkinService skinService;
    private final PacketInteractionRouter<NpcEntry> interactionRouter;
    private final Map<UUID, NpcEntry> npcs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();
    private final ChunkSpatialVisibilityIndex<UUID, NpcEntry> visibility = new ChunkSpatialVisibilityIndex<>(
            new ChunkSpatialVisibilityIndex.Adapter<>() {
                @Override public UUID idOf(NpcEntry node) { return node.id; }
                @Override public String worldOf(NpcEntry node) { return node.point.worldName(); }
                @Override public double xOf(NpcEntry node) { return node.point.x(); }
                @Override public double yOf(NpcEntry node) { return node.point.y(); }
                @Override public double zOf(NpcEntry node) { return node.point.z(); }

                @Override
                public void onEnterPrimary(NpcEntry node, UUID id, @Nullable User user) {
                    if (user != null) spawnFor(id, user, node);
                }

                @Override
                public void onLeavePrimary(NpcEntry node, UUID id, @Nullable User user) {
                    if (user != null) dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(node.entityId));
                }
            });

    public PacketNpcService(Plugin plugin) {
        this(plugin, new EntityIdAllocator(), PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, PacketDispatcher.sharedOrLocal(plugin));
    }

    public PacketNpcService(Plugin plugin, EntityIdAllocator entityIds, PacketDispatcher dispatcher) {
        this.entityIds = Objects.requireNonNull(entityIds, "entityIds");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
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

    private PaperChunkVisibilityBridge.Handle visibilityHandle;
    private PaperChunkVisibilityBridge chunkBridge;
    private Plugin visibilityOwner;
    private VisibilityMode mode = VisibilityMode.CHUNK_ONLY;

    public void setViewDistance(double blocks) {
        VisibilityMode next = blocks < 32 ? VisibilityMode.NEAR_RADIUS : VisibilityMode.CHUNK_ONLY;
        visibility.configure(next, Math.max(8, blocks), 0, 1.5, 0, 3, 0);
        if (visibilityHandle != null && next != mode) {
            visibilityHandle.close();
            visibilityHandle = visibility.attach(visibilityOwner, chunkBridge, next == VisibilityMode.NEAR_RADIUS);
        }
        mode = next;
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
        interactionRouter.registerEntity(entityId, entry);
        visibility.register(entry);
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
        visibility.unregister(npcId);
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
        visibility.clear();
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
        interactionRouter.clearPlayerDebounce(event.getPlayer().getUniqueId());
    }

    PaperChunkVisibilityBridge.Handle attachChunkVisibility(Plugin owner, PaperChunkVisibilityBridge bridge) {
        visibilityOwner = owner;
        chunkBridge = bridge;
        visibilityHandle = visibility.attach(owner, bridge, mode == VisibilityMode.NEAR_RADIUS);
        return () -> {
            if (visibilityHandle != null) visibilityHandle.close();
            visibilityHandle = null;
        };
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
        if (!npcs.containsKey(entry.id)) {
            return;
        }
        for (User user : visibility.primaryViewers(entry.id)) {
            visibility.executeForViewer(user.getUUID(), () -> {
                if (npcs.get(entry.id) != entry || !visibility.isPrimaryViewer(entry.id, user.getUUID(), user)) return;
                dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
                sendPlayerNpcPackets(user, entry, resolved);
            });
        }
    }

    private static boolean isPacketEventsReady() {
        var api = PacketEvents.getAPI();
        return api != null && api.isLoaded();
    }


}
