package com.aether.sky.hook.packetevents;

import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.event.IslandNpcInteractEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Packet-based zero-tick island NPC service backed by PacketEvents.
 */
public final class PacketNpcService extends PacketListenerAbstract implements NpcService, Listener {

    private volatile double viewDistanceSq = 48.0 * 48.0;

    private final Plugin plugin;
    private final AtomicInteger nextEntityId = new AtomicInteger(2_050_000_000);
    private final Map<UUID, NpcEntry> npcs = new ConcurrentHashMap<>();
    private final Map<Integer, NpcEntry> byEntityId = new ConcurrentHashMap<>();

    public PacketNpcService(Plugin plugin) {
        super(PacketListenerPriority.NORMAL);
        this.plugin = plugin;
    }

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        this.viewDistanceSq = clamped * clamped;
    }

    private final class NpcEntry implements NpcHandle {
        final UUID id;
        final UUID islandId;
        final int entityId;
        final UUID entityUuid;
        final IslandPoint point;
        final Component displayName;
        final @Nullable String skinName;
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();

        NpcEntry(UUID id, UUID islandId, int entityId, IslandPoint point, Component displayName, @Nullable String skinName) {
            this.id = id;
            this.islandId = islandId;
            this.entityId = entityId;
            this.entityUuid = UUID.randomUUID();
            this.point = point;
            this.displayName = displayName;
            this.skinName = skinName;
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
        int entityId = nextEntityId.getAndIncrement();
        NpcEntry entry = new NpcEntry(id, islandId, entityId, point, displayName, skinPlayerName);
        npcs.put(id, entry);
        byEntityId.put(entityId, entry);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isInRange(p, point)) {
                spawnFor(p, entry);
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
        byEntityId.remove(removed.entityId);
        WrapperPlayServerDestroyEntities destroy = new WrapperPlayServerDestroyEntities(removed.entityId);
        for (UUID viewerId : removed.viewers) {
            Player p = Bukkit.getPlayer(viewerId);
            if (p != null) {
                PacketEvents.getAPI().getPlayerManager().sendPacket(p, destroy);
            }
        }
        removed.viewers.clear();
    }

    @Override
    public void removeAllForIsland(UUID islandId) {
        for (NpcEntry entry : List.copyOf(npcs.values())) {
            if (entry.islandId.equals(islandId)) {
                remove(entry.id);
            }
        }
    }

    @Override
    public Collection<NpcHandle> listForIsland(UUID islandId) {
        List<NpcHandle> out = new java.util.ArrayList<>();
        for (NpcEntry entry : npcs.values()) {
            if (entry.islandId.equals(islandId)) {
                out.add(entry);
            }
        }
        return Collections.unmodifiableList(out);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.INTERACT_ENTITY) {
            return;
        }
        WrapperPlayClientInteractEntity packet = new WrapperPlayClientInteractEntity(event);
        NpcEntry npc = byEntityId.get(packet.getEntityId());
        if (npc == null) {
            return;
        }
        Object playerObj = event.getPlayer();
        if (!(playerObj instanceof Player player)) {
            return;
        }
        IslandNpcInteractEvent.InteractionType type = switch (packet.getAction()) {
            case ATTACK -> IslandNpcInteractEvent.InteractionType.ATTACK;
            case INTERACT_AT -> IslandNpcInteractEvent.InteractionType.INTERACT_AT;
            default -> IslandNpcInteractEvent.InteractionType.INTERACT;
        };
        player.getScheduler().run(plugin, task ->
                Bukkit.getPluginManager().callEvent(new IslandNpcInteractEvent(player, npc, type)), null);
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
        for (NpcEntry entry : npcs.values()) {
            entry.viewers.remove(pid);
        }
    }

    private void syncPlayer(Player player) {
        for (NpcEntry entry : npcs.values()) {
            boolean shouldSee = isInRange(player, entry.point);
            boolean seeing = entry.viewers.contains(player.getUniqueId());
            if (shouldSee && !seeing) {
                spawnFor(player, entry);
            } else if (!shouldSee && seeing) {
                entry.viewers.remove(player.getUniqueId());
                PacketEvents.getAPI().getPlayerManager().sendPacket(
                        player, new WrapperPlayServerDestroyEntities(entry.entityId));
            }
        }
    }

    private void spawnFor(Player player, NpcEntry entry) {
        entry.viewers.add(player.getUniqueId());
        var pm = PacketEvents.getAPI().getPlayerManager();
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
                entry.entityId,
                Optional.of(entry.entityUuid),
                EntityTypes.VILLAGER,
                new Vector3d(entry.point.x(), entry.point.y(), entry.point.z()),
                entry.point.pitch(),
                entry.point.yaw(),
                entry.point.yaw(),
                0,
                Optional.empty()
        );
        pm.sendPacket(player, spawn);
        pm.sendPacket(player, new WrapperPlayServerEntityMetadata(
                entry.entityId, EntityMetadataLayout.npcDisplayName(entry.displayName)));
    }

    private boolean isInRange(Player player, IslandPoint point) {
        if (!player.getWorld().getName().equals(point.worldName())) {
            return false;
        }
        var loc = player.getLocation();
        double dx = loc.getX() - point.x();
        double dy = loc.getY() - point.y();
        double dz = loc.getZ() - point.z();
        return (dx * dx + dy * dy + dz * dz) <= viewDistanceSq;
    }
}
