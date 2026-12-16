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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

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
    private volatile int placeholderRefreshTicks = 20;

    private final @Nullable Plugin plugin;
    private final @Nullable AetherScheduler scheduler;
    private final HologramManager manager;
    private final Function<UUID, @Nullable OfflinePlayer> islandOwnerResolver;

    private final Map<UUID, HologramEntry> entries = new ConcurrentHashMap<>();
    private final Map<UUID, HologramEntry> dynamicEntries = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> idsByIsland = new ConcurrentHashMap<>();
    private volatile @Nullable ScheduledTask refreshTask;

    public PacketHologramService(@Nullable Plugin plugin) {
        this(plugin, new EntityIdAllocator(), id -> null);
    }

    public PacketHologramService(@Nullable Plugin plugin, EntityIdAllocator entityIds) {
        this(plugin, entityIds, id -> null);
    }

    public PacketHologramService(
            @Nullable Plugin plugin,
            EntityIdAllocator entityIds,
            @Nullable Function<UUID, @Nullable OfflinePlayer> islandOwnerResolver
    ) {
        this.plugin = plugin;
        this.scheduler = plugin != null ? new AetherScheduler(plugin) : null;
        this.manager = new HologramManager(entityIds, PacketDispatcher.sharedOrLocal(plugin));
        this.islandOwnerResolver = islandOwnerResolver != null ? islandOwnerResolver : id -> null;
    }

    public void setViewDistance(double blocks) {
        double clamped = Math.max(8.0, blocks);
        this.viewDistance = clamped;
        for (HologramEntry entry : entries.values()) {
            entry.hologram.viewDistance(clamped);
        }
        manager.configureVisibility(clamped, 1.5, 3);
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
                if (dynamicEntries.isEmpty()) {
                    cancelRefreshTask();
                }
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
        if (dynamicEntries.isEmpty()) {
            cancelRefreshTask();
        }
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
        if (dynamicEntries.isEmpty()) {
            cancelRefreshTask();
        }
    }

    public void shutdown() {
        cancelRefreshTaskForce();
        for (UUID islandId : List.copyOf(idsByIsland.keySet())) {
            removeAllForIsland(islandId);
        }
        entries.clear();
        dynamicEntries.clear();
        manager.clear();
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

    com.aether.packet.PaperChunkVisibilityBridge.Handle attachChunkVisibility(
            Plugin owner, com.aether.packet.PaperChunkVisibilityBridge bridge) {
        return manager.attach(owner, bridge);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID pid = event.getPlayer().getUniqueId();
        for (HologramEntry entry : dynamicEntries.values()) {
            HologramTemplateBinder binder = entry.binder;
            if (binder != null) binder.invalidateViewer(pid);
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
        // Auto-select global single-evaluation broadcast unless the template actually uses
        // viewer-scoped or relational placeholders.
        boolean defaultPerViewer = false;
        return new HologramTemplateBinder(
                compiled,
                defaultPerViewer,
                plugin,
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
        cancelRefreshTaskForce();
        if (!dynamicEntries.isEmpty()) {
            ensureDynamicRefreshRunning();
        }
    }

    private synchronized void cancelRefreshTask() {
        if (!dynamicEntries.isEmpty()) {
            return;
        }
        cancelRefreshTaskForce();
    }

    private synchronized void cancelRefreshTaskForce() {
        ScheduledTask task = this.refreshTask;
        this.refreshTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    private void tickDynamicHolograms() {
        if (dynamicEntries.isEmpty() || Bukkit.getServer() == null) {
            if (dynamicEntries.isEmpty()) {
                cancelRefreshTask();
            }
            return;
        }
        ExternalPlaceholderBackend backend = com.aether.text.AetherText.externalPlaceholderBackend(plugin);
        if (backend == null || !backend.isAvailable()) {
            return;
        }
        manager.dispatcher().runInFrame(() -> {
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
                    byViewer = new HashMap<>();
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
                    manager.dispatcher().runInFrame(() -> PlaceholderEvalScope.run(() -> {
                        for (HologramEntry entry : visible) {
                            if (entry.hologram.isDestroyed()) {
                                continue;
                            }
                            if (!entry.hologram.viewers().contains(viewer.getUniqueId())) {
                                continue;
                            }
                            entry.hologram.refreshDynamicForViewer(viewer, manager.dispatcher());
                        }
                    }));
                }, null);
            }
        });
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
