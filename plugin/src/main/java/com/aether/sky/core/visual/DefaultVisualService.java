package com.aether.sky.core.visual;

import com.aether.config.paper.MessageTemplate;
import com.aether.runtime.scheduler.AetherScheduler;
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
import org.bukkit.Bukkit;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Core {@link VisualService} providing Paper-native per-player {@link WorldBorder} support
 * and swappable hooks for PacketEvents-backed holograms and NPCs.
 */
public final class DefaultVisualService implements VisualService {

    private volatile HologramService holograms = NOOP_HOLOGRAMS;
    private volatile NpcService npcs = NOOP_NPCS;
    private volatile BorderService borders;
    private volatile DisplayOverlayService overlays = DisplayOverlayService.NOOP;
    private volatile @Nullable IslandVisualManager persistedManager;
    private volatile java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.VisualSection> visualConfig =
            () -> com.aether.sky.core.config.CoreConfig.VisualSection.DEFAULTS;
    private volatile java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.ProtectionSection> protectionConfig =
            () -> com.aether.sky.core.config.CoreConfig.ProtectionSection.DEFAULTS;

    public DefaultVisualService(Plugin plugin) {
        this(plugin, () -> com.aether.sky.core.config.CoreConfig.ProtectionSection.DEFAULTS);
    }

    public DefaultVisualService(
            Plugin plugin,
            java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.ProtectionSection> protectionConfig
    ) {
        this.protectionConfig = protectionConfig != null
                ? protectionConfig
                : () -> com.aether.sky.core.config.CoreConfig.ProtectionSection.DEFAULTS;
        this.borders = new PaperBorderService(plugin, this.protectionConfig);
    }

    public void bindPersistedManager(
            IslandVisualManager manager,
            java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.VisualSection> visualConfig
    ) {
        this.persistedManager = manager;
        this.visualConfig = visualConfig != null
                ? visualConfig
                : () -> com.aether.sky.core.config.CoreConfig.VisualSection.DEFAULTS;
    }

    public void installHologramService(HologramService service) {
        this.holograms = service;
    }

    public void installNpcService(NpcService service) {
        this.npcs = service;
    }

    public void installBorderService(BorderService service) {
        this.borders = service;
    }

    public void installOverlayService(DisplayOverlayService service) {
        this.overlays = service;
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
        return visualConfig.get().maxHologramsPerIsland();
    }

    @Override
    public int maxNpcsPerIsland() {
        return visualConfig.get().maxNpcsPerIsland();
    }

    @Override
    public String hologramLineDelimiter() {
        return visualConfig.get().effectiveHologramLineDelimiter();
    }

    @Override
    public String defaultNpcSkinMode() {
        String mode = visualConfig.get().npcDefaultSkinMode();
        return mode != null && !mode.isBlank() ? mode.trim() : "OWNER";
    }

    @Override
    public String addPersistedHologram(Island island, IslandPoint point, List<String> lines, int maxAllowed) {
        IslandVisualManager mgr = persistedManager;
        if (mgr == null) {
            throw new IllegalStateException("HOLOGRAMS_UNAVAILABLE");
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
            throw new IllegalStateException("NPCS_UNAVAILABLE");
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

    public static final class PaperBorderService implements BorderService {
        private final AetherScheduler scheduler;
        private final java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.ProtectionSection> protectionConfig;

        public PaperBorderService(Plugin plugin) {
            this(plugin, () -> com.aether.sky.core.config.CoreConfig.ProtectionSection.DEFAULTS);
        }

        public PaperBorderService(
                Plugin plugin,
                java.util.function.Supplier<com.aether.sky.core.config.CoreConfig.ProtectionSection> protectionConfig
        ) {
            this.scheduler = new AetherScheduler(plugin);
            this.protectionConfig = protectionConfig != null
                    ? protectionConfig
                    : () -> com.aether.sky.core.config.CoreConfig.ProtectionSection.DEFAULTS;
        }

        @Override
        public void applyBorder(Player player, Island island, BorderColor color) {
            if (color == BorderColor.OFF) {
                clearBorder(player);
                return;
            }
            scheduler.runForEntity(player, () -> {
                var prot = protectionConfig.get();
                WorldBorder border = Bukkit.createWorldBorder();
                border.setCenter(island.geometry().centerX() + 0.5, island.geometry().centerZ() + 0.5);
                double diameter = (island.geometry().protectionRadius() * 2.0) + 1.0;
                border.setSize(diameter);
                border.setWarningDistance(Math.max(0, prot.borderWarningDistance()));
                border.setWarningTime(Math.max(0, prot.borderWarningTime()));
                player.setWorldBorder(border);
            }, null);
        }

        @Override
        public void clearBorder(Player player) {
            scheduler.runForEntity(player, () -> player.setWorldBorder(null), null);
        }
    }

    private static final HologramService NOOP_HOLOGRAMS = new HologramService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public HologramHandle create(UUID islandId, IslandPoint point, List<MessageTemplate> lines) {
            throw new UnsupportedOperationException("HologramService requires PacketEvents.");
        }

        @Override
        public Optional<HologramHandle> get(UUID hologramId) {
            return Optional.empty();
        }

        @Override
        public void remove(UUID hologramId) {
        }

        @Override
        public void removeAllForIsland(UUID islandId) {
        }
    };

    private static final NpcService NOOP_NPCS = new NpcService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public NpcHandle spawn(UUID islandId, IslandPoint point, Component displayName, @Nullable String skinPlayerName) {
            throw new UnsupportedOperationException("NpcService requires PacketEvents.");
        }

        @Override
        public Optional<NpcHandle> get(UUID npcId) {
            return Optional.empty();
        }

        @Override
        public void remove(UUID npcId) {
        }

        @Override
        public void removeAllForIsland(UUID islandId) {
        }
    };
}
