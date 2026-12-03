package com.aether.sky.hook.packetevents;

import com.aether.config.paper.MessageTemplate;
import com.aether.hologram.HologramDisplayOptions;
import com.aether.hologram.HologramManager;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.PacketDispatcher;
import com.aether.hologram.TextHologram;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Packet-based zero-tick TextDisplay hologram service powered by AetherLib's {@link HologramManager}:
 * chunk-indexed O(1) viewer sync, atomic bundle spawning, diff-skipped updates, and zero-copy broadcasts.
 */
public final class PacketHologramService implements HologramService, Listener {

    private volatile HologramDisplayOptions defaultOptions = HologramDisplayOptions.DEFAULT
            .withInterpolation(2, 2);

    private volatile double viewDistance = 48.0;
    private volatile int chunkRadius = 3;

    private final @Nullable Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final HologramManager manager;

    public PacketHologramService(@Nullable Plugin plugin) {
        this(plugin, new EntityIdAllocator());
    }

    public PacketHologramService(@Nullable Plugin plugin, EntityIdAllocator entityIds) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.manager = new HologramManager(entityIds, new PacketDispatcher());
    }
    private final Map<UUID, HologramEntry> entries = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        this.viewDistance = clamped;
        this.chunkRadius = Math.max(1, (int) Math.ceil(clamped / 16.0));
        for (HologramEntry entry : entries.values()) {
            entry.hologram.viewDistance(clamped);
        }
    }

    public void setDisplayOptions(@Nullable HologramDisplayOptions options) {
        HologramDisplayOptions resolved = options != null ? options : HologramDisplayOptions.DEFAULT.withInterpolation(2, 2);
        this.defaultOptions = resolved;
        for (HologramEntry entry : entries.values()) {
            entry.hologram.setOptions(resolved, manager.dispatcher());
        }
    }

    private final class HologramEntry implements HologramHandle {
        final UUID id;
        final UUID islandId;
        final IslandPoint point;
        final TextHologram hologram;
        volatile List<MessageTemplate> lines;

        HologramEntry(UUID id, UUID islandId, IslandPoint point, TextHologram hologram, List<MessageTemplate> lines) {
            this.id = id;
            this.islandId = islandId;
            this.point = point;
            this.hologram = hologram;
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
        public void updateLines(List<MessageTemplate> newLines) {
            this.lines = List.copyOf(newLines);
            hologram.setText(renderMerged(this.lines), manager.dispatcher());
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
        List<MessageTemplate> snapshot = List.copyOf(lines);
        TextHologram hologram = new TextHologram(
                id.toString(),
                manager.allocateEntityId(),
                point.worldName(),
                point.x(),
                point.y(),
                point.z(),
                defaultOptions,
                renderMerged(snapshot)
        );
        hologram.viewDistance(viewDistance);

        HologramEntry entry = new HologramEntry(id, islandId, point, hologram, snapshot);
        entries.put(id, entry);
        idsByIsland.computeIfAbsent(islandId, ignored -> ConcurrentHashMap.newKeySet()).add(id);
        manager.register(hologram);
        manager.syncOnlinePlayersFor(hologram);
        return entry;
    }

    @Override
    public Optional<HologramHandle> get(UUID hologramId) {
        return Optional.ofNullable(entries.get(hologramId));
    }

    @Override
    public void remove(UUID hologramId) {
        HologramEntry removed = entries.remove(hologramId);
        if (removed == null) {
            return;
        }
        Set<UUID> islandSet = idsByIsland.get(removed.islandId);
        if (islandSet != null) {
            islandSet.remove(hologramId);
            if (islandSet.isEmpty()) {
                idsByIsland.remove(removed.islandId, islandSet);
            }
        }
        manager.unregister(hologramId.toString());
    }

    @Override
    public void removeAllForIsland(UUID islandId) {
        Set<UUID> islandSet = idsByIsland.remove(islandId);
        if (islandSet == null || islandSet.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(islandSet)) {
            entries.remove(id);
            manager.unregister(id.toString());
        }
    }

    @Override
    public Collection<HologramHandle> listForIsland(UUID islandId) {
        Set<UUID> islandSet = idsByIsland.get(islandId);
        if (islandSet == null || islandSet.isEmpty()) {
            return List.of();
        }
        List<HologramHandle> out = new ArrayList<>(islandSet.size());
        for (UUID id : islandSet) {
            HologramEntry entry = entries.get(id);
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
        Player player = event.getPlayer();
        manager.removePlayer(player.getUniqueId());
        if (scheduler != null && plugin != null && plugin.isEnabled()) {
            scheduler.runForEntityLater(player, () -> syncPlayer(player), null, 1L);
        } else {
            syncPlayer(player);
        }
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
        manager.removePlayer(event.getPlayer().getUniqueId());
    }

    public void syncPlayer(Player player) {
        manager.syncPlayer(player, player.getLocation(), chunkRadius);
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
}
