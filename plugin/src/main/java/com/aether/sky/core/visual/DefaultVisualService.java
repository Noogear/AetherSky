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

    public DefaultVisualService(Plugin plugin) {
        this.borders = new PaperBorderService(plugin);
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

    public static final class PaperBorderService implements BorderService {
        private final AetherScheduler scheduler;

        public PaperBorderService(Plugin plugin) {
            this.scheduler = new AetherScheduler(plugin);
        }

        @Override
        public void applyBorder(Player player, Island island, BorderColor color) {
            if (color == BorderColor.OFF) {
                clearBorder(player);
                return;
            }
            scheduler.runForEntity(player, () -> {
                WorldBorder border = Bukkit.createWorldBorder();
                border.setCenter(island.geometry().centerX() + 0.5, island.geometry().centerZ() + 0.5);
                double diameter = (island.geometry().protectionRadius() * 2.0) + 1.0;
                border.setSize(diameter);
                border.setWarningDistance(0);
                border.setWarningTime(0);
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
