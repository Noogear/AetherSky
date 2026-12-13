package com.aether.sky.addon.visuals;

import com.aether.hook.skin.SkinService;
import com.aether.hook.skin.SkinSource;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.packet.PacketInteractionRouter;
import com.aether.packet.PacketItemFactory;
import com.aether.packet.PaperChunkVisibilityBridge;
import com.aether.packet.SpatialVisibilityTracker;
import com.aether.packet.VirtualEntity;
import com.aether.packet.VisibilityMode;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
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
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunk-indexed packet-based zero-tick island NPC service powered by AetherLib's
 * {@link PacketDispatcher}, {@link PacketInteractionRouter}, and {@link SpatialVisibilityTracker}.
 */
public final class PacketNpcService implements NpcService, Listener {

    private volatile EntityType defaultEntityType = EntityTypes.VILLAGER;

    private static final byte ALL_SKIN_LAYERS = 0x7F;
    private static final double HYSTERESIS = 3.0;

    private final EntityIdAllocator entityIds;
    private final PacketDispatcher dispatcher;
    private final MetadataSchemaRegistry metadataSchema = new MetadataSchemaRegistry();
    private final SkinService skinService;
    private final PacketInteractionRouter<NpcEntry> interactionRouter;
    private final SpatialVisibilityTracker<UUID, NpcEntry> tracker;

    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();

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
        this.tracker = new SpatialVisibilityTracker<>(
                new SpatialVisibilityTracker.Adapter<>() {
                    @Override public String worldName(NpcEntry e) { return e.point.worldName(); }
                    @Override public double x(NpcEntry e) { return e.point.x(); }
                    @Override public double y(NpcEntry e) { return e.point.y(); }
                    @Override public double z(NpcEntry e) { return e.point.z(); }
                },
                new SpatialVisibilityTracker.Listener<>() {
                    @Override
                    public void onEnter(UUID id, NpcEntry entry, UUID playerId, User user) {
                        spawnFor(playerId, user, entry);
                    }

                    @Override
                    public void onLeave(UUID id, NpcEntry entry, UUID playerId, User user, boolean playerQuit) {
                        dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
                    }
                }
        );
        this.tracker.configure(VisibilityMode.CHUNK_ONLY, 32.0, 1.5, HYSTERESIS);
    }

    public PacketInteractionRouter<?> interactionRouter() {
        return interactionRouter;
    }

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        VisibilityMode mode = blocks < 32 ? VisibilityMode.NEAR_RADIUS : VisibilityMode.CHUNK_ONLY;
        tracker.configure(mode, clamped, 1.5, HYSTERESIS);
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
        idsByIsland.computeIfAbsent(islandId, _ -> ConcurrentHashMap.newKeySet()).add(id);
        interactionRouter.registerEntity(entityId, entry);
        tracker.register(id, entry);
        return entry;
    }

    @Override
    public Optional<NpcHandle> get(UUID npcId) {
        return Optional.ofNullable(tracker.get(npcId));
    }

    @Override
    public void remove(UUID npcId) {
        NpcEntry removed = tracker.unregister(npcId);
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
        idsByIsland.clear();
        tracker.clear();
    }

    @Override
    public Collection<NpcHandle> listForIsland(UUID islandId) {
        Set<UUID> islandSet = idsByIsland.get(islandId);
        if (islandSet == null || islandSet.isEmpty()) {
            return List.of();
        }
        List<NpcHandle> out = new ArrayList<>(islandSet.size());
        for (UUID npcId : islandSet) {
            NpcEntry entry = tracker.get(npcId);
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
        tracker.removePlayer(pid);
    }

    PaperChunkVisibilityBridge.Handle attachChunkVisibility(Plugin owner, PaperChunkVisibilityBridge bridge) {
        return tracker.attach(owner, bridge);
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
        if (tracker.get(entry.id) != entry) {
            return;
        }
        Collection<User> viewers = tracker.viewerUsers(entry.id);
        if (viewers.isEmpty()) return;
        for (User user : viewers) {
            dispatcher.writeOrSend(user, new WrapperPlayServerDestroyEntities(entry.entityId));
            sendPlayerNpcPackets(user, entry, resolved);
        }
    }
}
