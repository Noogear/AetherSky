package com.aether.sky.hook.packetevents;

import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.visual.BorderColor;
import com.aether.sky.api.visual.BorderService;
import com.aether.sky.core.config.CoreConfig;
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
    private volatile Supplier<CoreConfig.ProtectionSection> protectionConfig;

    public PacketBorderService(Plugin plugin) {
        this(plugin, () -> CoreConfig.ProtectionSection.DEFAULTS);
    }

    public PacketBorderService(Plugin plugin, Supplier<CoreConfig.ProtectionSection> protectionConfig) {
        this.scheduler = new AetherScheduler(plugin);
        this.protectionConfig = protectionConfig != null ? protectionConfig : () -> CoreConfig.ProtectionSection.DEFAULTS;
    }

    public void setProtectionConfig(Supplier<CoreConfig.ProtectionSection> protectionConfig) {
        this.protectionConfig = protectionConfig != null ? protectionConfig : () -> CoreConfig.ProtectionSection.DEFAULTS;
    }

    @Override
    public void applyBorder(Player player, Island island, BorderColor color) {
        if (color == BorderColor.OFF) {
            clearBorder(player);
            return;
        }
        scheduler.runForEntity(player, () -> {
            double cx = island.geometry().centerX() + 0.5;
            double cz = island.geometry().centerZ() + 0.5;
            double diameter = (island.geometry().protectionRadius() * 2.0) + 1.0;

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

            CoreConfig.ProtectionSection prot = protectionConfig.get();
            WrapperPlayServerInitializeWorldBorder packet = new WrapperPlayServerInitializeWorldBorder(
                    cx, cz, oldDiameter, newDiameter, speed, 29999984,
                    Math.max(0, prot.borderWarningTime()),
                    Math.max(0, prot.borderWarningDistance())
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
                    29999984, wb.getWarningDistance(), wb.getWarningTime()
            );
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        }, null);
    }
}
