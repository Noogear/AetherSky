package com.aether.sky.core.visual;

import com.aether.text.CompiledMessage;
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
import com.aether.sky.core.config.CoreConfig;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Core fallback {@link VisualService} providing Paper-native per-player {@link WorldBorder} support
 * and NOOP placeholders for holograms, NPCs, and overlays when {@code AS-Visuals} is not installed.
 */
public final class DefaultVisualService implements VisualService {

    private final BorderService borders;

    public DefaultVisualService(Plugin plugin) {
        this(plugin, () -> CoreConfig.ProtectionSection.DEFAULTS);
    }

    public DefaultVisualService(
            Plugin plugin,
            @Nullable Supplier<CoreConfig.ProtectionSection> protectionConfig
    ) {
        Supplier<CoreConfig.ProtectionSection> cfg = protectionConfig != null
                ? protectionConfig
                : () -> CoreConfig.ProtectionSection.DEFAULTS;
        this.borders = new PaperBorderService(plugin, cfg);
    }

    @Override
    public HologramService holograms() {
        return NOOP_HOLOGRAMS;
    }

    @Override
    public NpcService npcs() {
        return NOOP_NPCS;
    }

    @Override
    public BorderService borders() {
        return borders;
    }

    @Override
    public DisplayOverlayService overlays() {
        return DisplayOverlayService.NOOP;
    }

    public static final class PaperBorderService implements BorderService {
        private final AetherScheduler scheduler;
        private final Supplier<CoreConfig.ProtectionSection> protectionConfig;

        public PaperBorderService(Plugin plugin) {
            this(plugin, () -> CoreConfig.ProtectionSection.DEFAULTS);
        }

        public PaperBorderService(Plugin plugin, Supplier<CoreConfig.ProtectionSection> protectionConfig) {
            this.scheduler = new AetherScheduler(plugin);
            this.protectionConfig = protectionConfig != null
                    ? protectionConfig
                    : () -> CoreConfig.ProtectionSection.DEFAULTS;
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
        @Override public boolean isAvailable() { return false; }
        @Override public HologramHandle create(UUID islandId, IslandPoint point, List<CompiledMessage> lines) {
            throw new UnsupportedOperationException("HologramService requires AS-Visuals + PacketEvents.");
        }
        @Override public Optional<HologramHandle> get(UUID hologramId) { return Optional.empty(); }
        @Override public void remove(UUID hologramId) {}
        @Override public void removeAllForIsland(UUID islandId) {}
    };

    private static final NpcService NOOP_NPCS = new NpcService() {
        @Override public boolean isAvailable() { return false; }
        @Override public NpcHandle spawn(UUID islandId, IslandPoint point, Component displayName, @Nullable String skinPlayerName) {
            throw new UnsupportedOperationException("NpcService requires AS-Visuals + PacketEvents.");
        }
        @Override public Optional<NpcHandle> get(UUID npcId) { return Optional.empty(); }
        @Override public void remove(UUID npcId) {}
        @Override public void removeAllForIsland(UUID islandId) {}
    };
}
