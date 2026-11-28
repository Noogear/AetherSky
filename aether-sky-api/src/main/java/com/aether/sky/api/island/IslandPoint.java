package com.aether.sky.api.island;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Thread-safe immutable world coordinate point without holding a hard reference to a {@link World}.
 */
public record IslandPoint(
        String worldName,
        double x,
        double y,
        double z,
        float yaw,
        float pitch
) {

    public IslandPoint {
        Objects.requireNonNull(worldName, "worldName");
    }

    public static IslandPoint of(Location location) {
        World world = Objects.requireNonNull(location.getWorld(), "location.world");
        return new IslandPoint(
                world.getName(),
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch()
        );
    }

    public static IslandPoint of(String worldName, double x, double y, double z) {
        return new IslandPoint(worldName, x, y, z, 0.0f, 0.0f);
    }

    public @Nullable Location toLocation() {
        World world = Bukkit.getWorld(worldName);
        return world != null ? new Location(world, x, y, z, yaw, pitch) : null;
    }
}
