package com.aether.sky.api.visual;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Pure client-side packet overlay service (6-face BlockDisplay cuboids, scaled 3D mini models,
 * and marker beams) designed to work without spawning server entities or extra worlds on Paper &amp; Folia.
 */
public interface DisplayOverlayService {

    record DisplayBlock(double dx, double dy, double dz, String blockData) {
    }

    DisplayOverlayService NOOP = new DisplayOverlayService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public void showCuboid(
                Player player,
                String key,
                Location minCorner,
                Location maxCornerExclusive,
                Material wallMaterial,
                @Nullable Location originMarker,
                @Nullable Component label,
                long durationTicks
        ) {
        }

        @Override
        public void showMiniModel(
                Player player,
                String key,
                Location centerAnchor,
                List<DisplayBlock> blocks,
                float scale,
                boolean rotate,
                long durationTicks
        ) {
        }

        @Override
        public void showMarkerBeam(
                Player player,
                String key,
                Location target,
                Material beamMaterial,
                Component label,
                long durationTicks
        ) {
        }

        @Override
        public void hide(Player player, String key) {
        }

        @Override
        public void hideAll(Player player) {
        }
    };

    boolean isAvailable();

    void showCuboid(
            Player player,
            String key,
            Location minCorner,
            Location maxCornerExclusive,
            Material wallMaterial,
            @Nullable Location originMarker,
            @Nullable Component label,
            long durationTicks
    );

    void showMiniModel(
            Player player,
            String key,
            Location centerAnchor,
            List<DisplayBlock> blocks,
            float scale,
            boolean rotate,
            long durationTicks
    );

    void showMarkerBeam(
            Player player,
            String key,
            Location target,
            Material beamMaterial,
            Component label,
            long durationTicks
    );

    void hide(Player player, String key);

    void hideAll(Player player);

    default void shutdown() {
    }
}
