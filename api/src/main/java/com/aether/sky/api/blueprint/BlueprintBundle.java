package com.aether.sky.api.blueprint;

import com.aether.sky.api.world.SchematicPasteOptions;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rich island creation blueprint bundle combining multi-dimension schematics, GUI metadata,
 * permission/economy gates, spawn offset &amp; orientation, biome override, and post-paste commands.
 */
public record BlueprintBundle(
        String id,
        String displayName,
        List<String> description,
        String icon,
        int slot,
        Map<World.Environment, String> schematics,
        boolean requirePermission,
        @Nullable String permission,
        double cost,
        int maxUses,
        boolean previewEnabled,
        double spawnOffsetX,
        double spawnOffsetY,
        double spawnOffsetZ,
        float spawnYaw,
        float spawnPitch,
        boolean detectBedrockAnchor,
        @Nullable String defaultBiome,
        SchematicPasteOptions pasteOptions,
        List<String> postPasteCommands,
        int initialRadius,
        int maxRadius,
        Map<World.Environment, Integer> dimensionHeights
) {

    /**
     * Convenience constructor without per-blueprint radius or dimension height overrides.
     */
    public BlueprintBundle(
            String id,
            String displayName,
            List<String> description,
            String icon,
            int slot,
            Map<World.Environment, String> schematics,
            boolean requirePermission,
            @Nullable String permission,
            double cost,
            int maxUses,
            boolean previewEnabled,
            double spawnOffsetX,
            double spawnOffsetY,
            double spawnOffsetZ,
            float spawnYaw,
            float spawnPitch,
            boolean detectBedrockAnchor,
            @Nullable String defaultBiome,
            SchematicPasteOptions pasteOptions,
            List<String> postPasteCommands
    ) {
        this(id, displayName, description, icon, slot, schematics, requirePermission, permission, cost, maxUses,
                previewEnabled, spawnOffsetX, spawnOffsetY, spawnOffsetZ, spawnYaw, spawnPitch, detectBedrockAnchor,
                defaultBiome, pasteOptions, postPasteCommands, 0, 0, Map.of());
    }

    /**
     * Convenience constructor without per-dimension height overrides.
     */
    public BlueprintBundle(
            String id,
            String displayName,
            List<String> description,
            String icon,
            int slot,
            Map<World.Environment, String> schematics,
            boolean requirePermission,
            @Nullable String permission,
            double cost,
            int maxUses,
            boolean previewEnabled,
            double spawnOffsetX,
            double spawnOffsetY,
            double spawnOffsetZ,
            float spawnYaw,
            float spawnPitch,
            boolean detectBedrockAnchor,
            @Nullable String defaultBiome,
            SchematicPasteOptions pasteOptions,
            List<String> postPasteCommands,
            int initialRadius,
            int maxRadius
    ) {
        this(id, displayName, description, icon, slot, schematics, requirePermission, permission, cost, maxUses,
                previewEnabled, spawnOffsetX, spawnOffsetY, spawnOffsetZ, spawnYaw, spawnPitch, detectBedrockAnchor,
                defaultBiome, pasteOptions, postPasteCommands, initialRadius, maxRadius, Map.of());
    }

    public BlueprintBundle {
        initialRadius = Math.max(0, initialRadius);
        maxRadius = Math.max(0, maxRadius);
        Objects.requireNonNull(id, "id");
        displayName = displayName != null && !displayName.isBlank() ? displayName : id;
        description = description != null ? List.copyOf(description) : List.of();
        icon = icon != null && !icon.isBlank() ? icon : "GRASS_BLOCK";
        EnumMap<World.Environment, String> map = new EnumMap<>(World.Environment.class);
        if (schematics != null) {
            for (Map.Entry<World.Environment, String> e : schematics.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().isBlank()) {
                    map.put(e.getKey(), e.getValue().trim());
                }
            }
        }
        schematics = Collections.unmodifiableMap(map);
        EnumMap<World.Environment, Integer> heightMap = new EnumMap<>(World.Environment.class);
        if (dimensionHeights != null) {
            for (Map.Entry<World.Environment, Integer> e : dimensionHeights.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    heightMap.put(e.getKey(), e.getValue());
                }
            }
        }
        dimensionHeights = Collections.unmodifiableMap(heightMap);
        cost = Math.max(0.0, cost);
        maxUses = Math.max(0, maxUses);
        pasteOptions = pasteOptions != null ? pasteOptions : SchematicPasteOptions.DEFAULT;
        postPasteCommands = postPasteCommands != null ? List.copyOf(postPasteCommands) : List.of();
    }

    public static BlueprintBundle simple(String id, String normalSchematic) {
        return new BlueprintBundle(
                id,
                id,
                List.of(),
                "GRASS_BLOCK",
                -1,
                Map.of(World.Environment.NORMAL, normalSchematic),
                false,
                null,
                0.0,
                0,
                true,
                0.0,
                1.0,
                0.0,
                0.0f,
                0.0f,
                true,
                null,
                SchematicPasteOptions.DEFAULT,
                List.of()
        );
    }

    public String effectivePermission(String gameModeId) {
        if (permission != null && !permission.isBlank()) {
            return permission.trim();
        }
        return "aethersky.blueprint." + gameModeId + "." + id;
    }

    public @Nullable String schematicFor(World.Environment environment) {
        return schematics.get(environment);
    }

    public @Nullable Integer heightFor(World.Environment environment) {
        return dimensionHeights.get(environment);
    }
}
