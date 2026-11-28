package com.aether.sky.hook.packetevents;

import com.aether.config.paper.MessageTemplate;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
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
 * Packet-based zero-tick TextDisplay hologram service backed by PacketEvents.
 */
public final class PacketHologramService implements HologramService, Listener {

    private volatile double viewDistanceSq = 48.0 * 48.0;

    private final AtomicInteger nextEntityId = new AtomicInteger(2_000_000_000);
    private final Map<UUID, HologramEntry> holograms = new ConcurrentHashMap<>();

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        this.viewDistanceSq = clamped * clamped;
    }

    private final class HologramEntry implements HologramHandle {
        final UUID id;
        final UUID islandId;
        final int entityId;
        final UUID entityUuid;
        final IslandPoint point;
        volatile List<MessageTemplate> lines;
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();

        HologramEntry(UUID id, UUID islandId, int entityId, IslandPoint point, List<MessageTemplate> lines) {
            this.id = id;
            this.islandId = islandId;
            this.entityId = entityId;
            this.entityUuid = UUID.randomUUID();
            this.point = point;
            this.lines = List.copyOf(lines);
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
        public List<MessageTemplate> lines() {
            return lines;
        }

        @Override
        public void updateLines(List<MessageTemplate> lines) {
            this.lines = List.copyOf(lines);
            Component merged = renderMerged(this.lines);
            WrapperPlayServerEntityMetadata metaPacket = buildMetadataPacket(entityId, merged);
            for (UUID viewerId : viewers) {
                Player p = Bukkit.getPlayer(viewerId);
                if (p != null) {
                    PacketEvents.getAPI().getPlayerManager().sendPacket(p, metaPacket);
                }
            }
        }

        @Override
        public void remove() {
            PacketHologramService.this.remove(id);
        }
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public HologramHandle create(UUID islandId, IslandPoint point, List<MessageTemplate> lines) {
        UUID id = UUID.randomUUID();
        int entityId = nextEntityId.getAndIncrement();
        HologramEntry entry = new HologramEntry(id, islandId, entityId, point, lines);
        holograms.put(id, entry);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isInRange(player, point)) {
                spawnFor(player, entry);
            }
        }
        return entry;
    }

    @Override
    public Optional<HologramHandle> get(UUID hologramId) {
        return Optional.ofNullable(holograms.get(hologramId));
    }

    @Override
    public void remove(UUID hologramId) {
        HologramEntry removed = holograms.remove(hologramId);
        if (removed == null) {
            return;
        }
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
        for (HologramEntry entry : List.copyOf(holograms.values())) {
            if (entry.islandId.equals(islandId)) {
                remove(entry.id);
            }
        }
    }

    @Override
    public Collection<HologramHandle> listForIsland(UUID islandId) {
        List<HologramHandle> out = new java.util.ArrayList<>();
        for (HologramEntry entry : holograms.values()) {
            if (entry.islandId.equals(islandId)) {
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
        for (HologramEntry entry : holograms.values()) {
            entry.viewers.remove(pid);
        }
    }

    public void syncPlayer(Player player) {
        for (HologramEntry entry : holograms.values()) {
            boolean shouldSee = isInRange(player, entry.point);
            boolean seeing = entry.viewers.contains(player.getUniqueId());
            if (shouldSee && !seeing) {
                spawnFor(player, entry);
            } else if (!shouldSee && seeing) {
                despawnFor(player, entry);
            }
        }
    }

    private void spawnFor(Player player, HologramEntry entry) {
        entry.viewers.add(player.getUniqueId());
        var pm = PacketEvents.getAPI().getPlayerManager();
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
                entry.entityId,
                Optional.of(entry.entityUuid),
                EntityTypes.TEXT_DISPLAY,
                new Vector3d(entry.point.x(), entry.point.y(), entry.point.z()),
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.empty()
        );
        pm.sendPacket(player, spawn);
        pm.sendPacket(player, buildMetadataPacket(entry.entityId, renderMerged(entry.lines)));
    }

    private void despawnFor(Player player, HologramEntry entry) {
        entry.viewers.remove(player.getUniqueId());
        PacketEvents.getAPI().getPlayerManager().sendPacket(
                player, new WrapperPlayServerDestroyEntities(entry.entityId));
    }

    private static WrapperPlayServerEntityMetadata buildMetadataPacket(int entityId, Component text) {
        return new WrapperPlayServerEntityMetadata(entityId, EntityMetadataLayout.textDisplayCenter(text));
    }

    private static Component renderMerged(List<MessageTemplate> lines) {
        if (lines.isEmpty()) {
            return Component.empty();
        }
        Component out = lines.getFirst().render();
        for (int i = 1; i < lines.size(); i++) {
            out = out.appendNewline().append(lines.get(i).render());
        }
        return out;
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
