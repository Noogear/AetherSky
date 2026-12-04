package com.aether.sky.addon.visuals;

import com.aether.text.CompiledMessage;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.api.visual.DisplayOverlayService;
import com.aether.sky.api.visual.HologramHandle;
import com.aether.sky.api.visual.HologramService;
import com.aether.sky.api.visual.NpcHandle;
import com.aether.sky.api.visual.NpcService;
import com.aether.sky.api.visual.VisualService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link VisualService} implementation provided by {@code AS-Visuals}.
 * Delegates packet holograms, NPCs, borders, and overlays to PacketEvents when available,
 * while falling back to Core's border provider otherwise.
 */
public final class AddonVisualService implements VisualService {

    private static final BorderService NOOP_BORDERS = new BorderService() {
        @Override public void applyBorder(Player player, Island island, BorderColor color) {}
        @Override public void clearBorder(Player player) {}
    };

    private static final HologramService NOOP_HOLOGRAMS = new HologramService() {
        @Override public boolean isAvailable() { return false; }
        @Override public HologramHandle create(UUID islandId, IslandPoint point, List<CompiledMessage> lines) {
            throw new UnsupportedOperationException("HologramService requires PacketEvents.");
        }
        @Override public Optional<HologramHandle> get(UUID hologramId) { return Optional.empty(); }
        @Override public void remove(UUID hologramId) {}
        @Override public void removeAllForIsland(UUID islandId) {}
        @Override public Collection<HologramHandle> listForIsland(UUID islandId) { return List.of(); }
    };

    private static final NpcService NOOP_NPCS = new NpcService() {
        @Override public boolean isAvailable() { return false; }
        @Override public NpcHandle spawn(UUID islandId, IslandPoint point, Component displayName, @Nullable String skinPlayerName) {
            throw new UnsupportedOperationException("NpcService requires PacketEvents.");
        }
        @Override public Optional<NpcHandle> get(UUID npcId) { return Optional.empty(); }
        @Override public void remove(UUID npcId) {}
        @Override public void removeAllForIsland(UUID islandId) {}
        @Override public Collection<NpcHandle> listForIsland(UUID islandId) { return List.of(); }
    };

    private final Supplier<VisualsConfig> config;
    private final BorderService fallbackBorders;
    private volatile HologramService holograms = NOOP_HOLOGRAMS;
    private volatile NpcService npcs = NOOP_NPCS;
    private volatile BorderService borders;
    private volatile DisplayOverlayService overlays = DisplayOverlayService.NOOP;
    private volatile @Nullable IslandVisualManager persistedManager;

    public AddonVisualService(Supplier<VisualsConfig> config, @Nullable BorderService fallbackBorders) {
        this.config = config;
        this.fallbackBorders = fallbackBorders != null ? fallbackBorders : NOOP_BORDERS;
        this.borders = this.fallbackBorders;
    }

    void bindManager(@Nullable IslandVisualManager manager) {
        this.persistedManager = manager;
    }

    void installPacketServices(@Nullable PacketEventsVisualBridge.PacketVisualServices services) {
        if (services == null) {
            this.holograms = NOOP_HOLOGRAMS;
            this.npcs = NOOP_NPCS;
            this.borders = fallbackBorders;
            this.overlays = DisplayOverlayService.NOOP;
            return;
        }
        this.holograms = services.holograms();
        this.npcs = services.npcs();
        this.borders = services.borders();
        this.overlays = services.overlays();
    }

    @Override
    public HologramService holograms() {
        return holograms;
    }

    @Override
    public NpcService npcs() {
        return npcs;
    }

    @Override
    public BorderService borders() {
        return borders;
    }

    @Override
    public DisplayOverlayService overlays() {
        return overlays;
    }

    @Override
    public int maxHologramsPerIsland() {
        return config.get().maxHologramsPerIsland();
    }

    @Override
    public int maxNpcsPerIsland() {
        return config.get().maxNpcsPerIsland();
    }

    @Override
    public String hologramLineDelimiter() {
        return config.get().effectiveHologramLineDelimiter();
    }

    @Override
    public String defaultNpcSkinMode() {
        return config.get().npcDefaultSkinMode();
    }

    @Override
    public String addPersistedHologram(Island island, IslandPoint point, List<String> lines, int maxAllowed) {
        IslandVisualManager mgr = persistedManager;
        if (mgr == null) {
            throw new UnsupportedOperationException("Persisted holograms are not available.");
        }
        return mgr.addHologram(island, point, lines, maxAllowed).id();
    }

    @Override
    public boolean removePersistedHologram(Island island, String idPrefix) {
        IslandVisualManager mgr = persistedManager;
        return mgr != null && mgr.removeHologram(island, idPrefix);
    }

    @Override
    public void clearPersistedHolograms(Island island) {
        IslandVisualManager mgr = persistedManager;
        if (mgr != null) {
            mgr.clearHolograms(island);
        }
    }

    @Override
    public String spawnPersistedNpc(
            Island island,
            IslandPoint point,
            String displayName,
            @Nullable String skin,
            @Nullable String command,
            int maxAllowed
    ) {
        IslandVisualManager mgr = persistedManager;
        if (mgr == null) {
            throw new UnsupportedOperationException("Persisted NPCs are not available.");
        }
        return mgr.spawnNpc(island, point, displayName, skin, command, maxAllowed).id();
    }

    @Override
    public boolean removePersistedNpc(Island island, String idPrefix) {
        IslandVisualManager mgr = persistedManager;
        return mgr != null && mgr.removeNpc(island, idPrefix);
    }

    @Override
    public void clearPersistedNpcs(Island island) {
        IslandVisualManager mgr = persistedManager;
        if (mgr != null) {
            mgr.clearNpcs(island);
        }
    }
}
