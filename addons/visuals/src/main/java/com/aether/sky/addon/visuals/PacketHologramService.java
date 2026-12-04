package com.aether.sky.addon.visuals;

import com.aether.text.CompiledMessage;
import com.aether.text.placeholder.CompiledPlaceholderTemplate;
import com.aether.text.placeholder.ExternalPlaceholderBackend;
import com.aether.text.placeholder.PlaceholderEvalScope;
import com.aether.hologram.HologramDisplayOptions;
import com.aether.hologram.HologramManager;
import com.aether.hologram.HologramTemplateBinder;
import com.aether.hologram.TextHologram;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.PacketDispatcher;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.event.IslandEnterEvent;
import com.aether.sky.api.event.IslandLeaveEvent;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Packet-based TextDisplay hologram service powered by AetherLib's {@link HologramManager} and
 * {@link HologramTemplateBinder}:
 * <ul>
 *   <li>Static holograms: zero-tick, zero-copy broadcast via {@link TextHologram#setText}.</li>
 *   <li>Dynamic PAPI holograms: lock-free compiled templates supporting viewer, {@code %owner:...%},
 *       and relational {@code %rel_*%} tokens, refreshed on viewer entity schedulers (Folia-safe)
 *       with {@link PlaceholderEvalScope} deduplication and pre-deserialization value diff skipping.</li>
 * </ul>
 */
public final class PacketHologramService implements HologramService, Listener {

    private volatile HologramDisplayOptions defaultOptions = HologramDisplayOptions.DEFAULT
            .withInterpolation(2, 2);

    private volatile double viewDistance = 48.0;
    private volatile int chunkRadius = 3;
    private volatile int placeholderRefreshTicks = 20;

    private final @Nullable Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final HologramManager manager;
    private final Supplier<@Nullable ExternalPlaceholderBackend> externalBackendSupplier;
    private final Function<UUID, @Nullable OfflinePlayer> islandOwnerResolver;

    private final Map<UUID, HologramEntry> entries = new ConcurrentHashMap<>();
    private final Map<UUID, HologramEntry> dynamicEntries = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();
    private volatile @Nullable ScheduledTask refreshTask;

    public PacketHologramService(@Nullable Plugin plugin) {
        this(plugin, new EntityIdAllocator(), () -> null, id -> null);
    }

    public PacketHologramService(@Nullable Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, () -> null, id -> null);
    }

    public PacketHologramService(
            @Nullable Plugin plugin,
            EntityIdAllocator entityIds,
            @Nullable Supplier<@Nullable ExternalPlaceholderBackend> externalBackendSupplier,
            @Nullable Function<UUID, @Nullable OfflinePlayer> islandOwnerResolver
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.manager = new HologramManager(entityIds, new PacketDispatcher());
        this.externalBackendSupplier = externalBackendSupplier != null ? externalBackendSupplier : () -> null;
        this.islandOwnerResolver = islandOwnerResolver != null ? islandOwnerResolver : id -> null;
    }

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

    public void setPlaceholderRefreshTicks(int ticks) {
        int clamped = Math.max(0, Math.min(1200, ticks));
        if (this.placeholderRefreshTicks == clamped) {
            return;
        }
        this.placeholderRefreshTicks = clamped;
        rescheduleDynamicRefresh();
    }

    private final class HologramEntry implements HologramHandle {
        final UUID id;
        final UUID islandId;
        final IslandPoint point;
        final TextHologram hologram;
        volatile List<CompiledMessage> lines;
        volatile @Nullable HologramTemplateBinder binder;

        HologramEntry(
                UUID id,
                UUID islandId,
                IslandPoint point,
                TextHologram hologram,
                List<CompiledMessage> lines,
                @Nullable HologramTemplateBinder binder
        ) {
            this.id = id;
            this.islandId = islandId;
            this.point = point;
            this.hologram = hologram;
            this.lines = List.copyOf(lines);
            this.binder = binder;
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
        public List<CompiledMessage> lines() {
            return lines;
        }

        @Override
        public void updateLines(List<CompiledMessage> newLines) {
            List<CompiledMessage> snapshot = List.copyOf(newLines);
            this.lines = snapshot;
            HologramTemplateBinder nextBinder = createBinder(islandId, snapshot);
            this.binder = nextBinder;
            if (nextBinder != null) {
                dynamicEntries.put(id, this);
                nextBinder.bind(hologram, manager.dispatcher());
                ensureDynamicRefreshRunning();
            } else {
                dynamicEntries.remove(id);
                hologram.setText(renderStaticMerged(snapshot), manager.dispatcher());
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
    public HologramHandle create(UUID islandId, IslandPoint point, List<CompiledMessage> lines) {
        UUID id = UUID.randomUUID();
        List<CompiledMessage> snapshot = List.copyOf(lines);
        HologramTemplateBinder binder = createBinder(islandId, snapshot);
        Component initialText = binder == null ? renderStaticMerged(snapshot) : Component.empty();

        TextHologram hologram = new TextHologram(
                id.toString(),
                manager.allocateEntityId(),
                point.worldName(),
                point.x(),
                point.y(),
                point.z(),
                defaultOptions,
                initialText
        );
        hologram.viewDistance(viewDistance);
        if (binder != null) {
            binder.bind(hologram, null);
        }

        HologramEntry entry = new HologramEntry(id, islandId, point, hologram, snapshot, binder);
        entries.put(id, entry);
        if (binder != null) {
            dynamicEntries.put(id, entry);
            ensureDynamicRefreshRunning();
        }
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
        dynamicEntries.remove(hologramId);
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
            dynamicEntries.remove(id);
            manager.unregister(id.toString());
        }
    }

    public void shutdown() {
        cancelRefreshTask();
        for (UUID islandId : List.copyOf(idsByIsland.keySet())) {
            removeAllForIsland(islandId);
        }
        entries.clear();
        dynamicEntries.clear();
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
        UUID pid = event.getPlayer().getUniqueId();
        manager.removePlayer(pid);
        for (HologramEntry entry : dynamicEntries.values()) {
            HologramTemplateBinder b = entry.binder;
            if (b != null) {
                b.invalidateViewer(pid);
            }
        }
    }

    public void syncPlayer(Player player) {
        try (PlaceholderEvalScope ignored = PlaceholderEvalScope.open()) {
            manager.syncPlayer(player, player.getLocation(), chunkRadius);
        }
    }

    private @Nullable HologramTemplateBinder createBinder(UUID islandId, List<CompiledMessage> lines) {
        if (lines.isEmpty()) {
            return null;
        }
        boolean anyExternal = false;
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                joined.append("<newline>");
            }
            CompiledMessage tpl = lines.get(i);
            if (tpl.hasExternalPlaceholders()) {
                anyExternal = true;
            }
            joined.append(tpl.raw());
        }
        if (!anyExternal) {
            return null;
        }
        CompiledPlaceholderTemplate compiled = CompiledPlaceholderTemplate.compile(joined.toString());
        if (compiled.isStatic()) {
            return null;
        }
        // Island holograms default to viewer-scoped evaluation so "Welcome %player_name%" works
        // per-viewer, while %owner:...% and %rel_*% resolve against the island owner.
        boolean defaultPerViewer = true;
        return new HologramTemplateBinder(
                compiled,
                defaultPerViewer,
                externalBackendSupplier,
                () -> islandOwnerResolver.apply(islandId),
                null
        );
    }

    private synchronized void ensureDynamicRefreshRunning() {
        if (refreshTask != null || placeholderRefreshTicks <= 0 || scheduler == null || plugin == null || !plugin.isEnabled()) {
            return;
        }
        long period = Math.max(1L, placeholderRefreshTicks);
        this.refreshTask = scheduler.runGlobalTimer(t -> tickDynamicHolograms(), period, period);
    }

    private synchronized void rescheduleDynamicRefresh() {
        cancelRefreshTask();
        if (!dynamicEntries.isEmpty()) {
            ensureDynamicRefreshRunning();
        }
    }

    private synchronized void cancelRefreshTask() {
        ScheduledTask task = this.refreshTask;
        this.refreshTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    private void tickDynamicHolograms() {
        if (dynamicEntries.isEmpty() || Bukkit.getServer() == null) {
            return;
        }
        ExternalPlaceholderBackend backend = externalBackendSupplier.get();
        if (backend == null || !backend.isAvailable()) {
            return;
        }
        // Group active viewers so each viewer refreshes on their own Folia-safe entity scheduler
        // inside a single PlaceholderEvalScope!
        Map<UUID, List<HologramEntry>> byViewer = null;
        for (HologramEntry entry : dynamicEntries.values()) {
            HologramTemplateBinder binder = entry.binder;
            if (binder == null || entry.hologram.isDestroyed()) {
                continue;
            }
            Set<UUID> viewers = entry.hologram.viewers();
            if (viewers.isEmpty()) {
                continue;
            }
            if (!binder.isPerViewerMode()) {
                binder.refreshIfViewed(entry.hologram, manager.dispatcher());
                continue;
            }
            if (byViewer == null) {
                byViewer = new ConcurrentHashMap<>();
            }
            for (UUID viewerId : viewers) {
                byViewer.computeIfAbsent(viewerId, ignored -> new ArrayList<>(4)).add(entry);
            }
        }
        if (byViewer == null || byViewer.isEmpty() || scheduler == null) {
            return;
        }
        for (Map.Entry<UUID, List<HologramEntry>> viewerBatch : byViewer.entrySet()) {
            Player viewer = Bukkit.getPlayer(viewerBatch.getKey());
            if (viewer == null || !viewer.isOnline()) {
                continue;
            }
            List<HologramEntry> visible = viewerBatch.getValue();
            scheduler.runForEntity(viewer, () -> {
                if (!viewer.isOnline()) {
                    return;
                }
                try (PlaceholderEvalScope ignored = PlaceholderEvalScope.open()) {
                    Set<UUID> seen = new HashSet<>(visible.size());
                    for (HologramEntry entry : visible) {
                        if (!seen.add(entry.id) || entry.hologram.isDestroyed()) {
                            continue;
                        }
                        if (!entry.hologram.viewers().contains(viewer.getUniqueId())) {
                            continue;
                        }
                        entry.hologram.refreshDynamicForViewer(viewer, manager.dispatcher());
                    }
                }
            }, null);
        }
    }

    private static Component renderStaticMerged(List<CompiledMessage> lines) {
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
