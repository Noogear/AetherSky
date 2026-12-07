package com.aether.sky.addon.visuals;

import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.BorderService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerInitializeWorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;

/**
 * Packet-level per-player world border supporting blue, green, and red visual tints cleanly on Paper &amp; Folia.
 */
public final class PacketBorderService implements BorderService {

    private final AetherScheduler scheduler;
    private volatile Supplier<VisualsConfig> config;

    public PacketBorderService(Plugin plugin) {
        this(plugin, () -> VisualsConfig.DEFAULTS);
    }

    public PacketBorderService(Plugin plugin, Supplier<VisualsConfig> config) {
        this.scheduler = new AetherScheduler(plugin);
        this.config = config != null ? config : () -> VisualsConfig.DEFAULTS;
    }

    public void setConfig(Supplier<VisualsConfig> config) {
        this.config = config != null ? config : () -> VisualsConfig.DEFAULTS;
    }

    @Override
    public void applyBorder(Player player, Island island, BorderColor color) {
        if (color == BorderColor.OFF) {
            clearBorder(player);
            return;
        }
        scheduler.runForEntity(player, () -> {
            double cx = island.geometry().borderCenterX();
            double cz = island.geometry().borderCenterZ();
            double diameter = island.geometry().sizeBlocks();

            double oldDiameter = diameter;
            double newDiameter = diameter;
            long speed = 0L;
            if (color == BorderColor.GREEN) {
                oldDiameter = diameter - 0.1;
                newDiameter = diameter;
                speed = Long.MAX_VALUE / 2;
            } else if (color == BorderColor.RED) {
                oldDiameter = diameter + 0.1;
                newDiameter = diameter;
                speed = Long.MAX_VALUE / 2;
            }

            VisualsConfig cfg = config.get();
            WrapperPlayServerInitializeWorldBorder packet = new WrapperPlayServerInitializeWorldBorder(
                    cx, cz, oldDiameter, newDiameter, speed, 29999984,
                    Math.max(0, cfg.borderWarningTime()),
                    Math.max(0, cfg.borderWarningDistance())
            );
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        }, null);
    }

    @Override
    public void clearBorder(Player player) {
        scheduler.runForEntity(player, () -> {
            var wb = player.getWorld().getWorldBorder();
            WrapperPlayServerInitializeWorldBorder packet = new WrapperPlayServerInitializeWorldBorder(
                    wb.getCenter().getX(), wb.getCenter().getZ(),
                    wb.getSize(), wb.getSize(), 0L,
                    29999984, wb.getWarningTimeTicks() / 20, wb.getWarningDistance()
            );
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        }, null);
    }
}
