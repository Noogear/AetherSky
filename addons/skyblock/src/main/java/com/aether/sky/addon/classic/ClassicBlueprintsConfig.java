package com.aether.sky.addon.classic;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.world.SchematicPasteOptions;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration model for {@code blueprints.yml}, exposing rich per-blueprint bundle metadata,
 * multi-dimension schematic mappings, economy costs, permission gates, spawn offsets, paste options,
 * and post-paste commands for Classic Skyblock.
 */
@Header({
        "Classic Skyblock Blueprint Bundles (blueprints.yml)",
        "Define starter island blueprints shown in /is create and available for /is reset <blueprint>."
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ClassicBlueprintsConfig(
        @Comment("Map of blueprint ID -> bundle definition.")
        Map<String, BundleEntry> bundles
) {

    public ClassicBlueprintsConfig {
        if (bundles == null || bundles.isEmpty()) {
            bundles = Map.of("default", new BundleEntry(
                    "<green><bold>Classic Island</bold></green>",
                    List.of(
                            "<gray>Traditional floating Skyblock starter island.",
                            "<gray>Includes starter chest contents, oak tree, and bedrock anchor."
                    ),
                    "GRASS_BLOCK",
                    0,
                    "classic_island.schem",
                    null,
                    null,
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
                    "plains",
                    true,
                    true,
                    true,
                    0,
                    List.of(),
                    0,
                    0
            ));
        }
    }

    public record BundleEntry(
            @Comment("MiniMessage display name shown in /is create GUI.")
            @Default("<green><bold>Classic Island</bold></green>") String displayName,

            @Comment("MiniMessage lore description lines shown in /is create GUI.")
            List<String> description,

            @Comment("Bukkit Material name for the GUI icon.")
            @Default("GRASS_BLOCK") String icon,

            @Comment("Preferred GUI slot index (-1 for automatic placement).")
            @Default("-1") int slot,

            @Comment("Overworld schematic filename inside schematics/ directory.")
            @Default("classic_island.schem") String overworld,

            @Comment("Optional Nether schematic filename inside schematics/ directory.")
            @Nullable String nether,

            @Comment("Optional End schematic filename inside schematics/ directory.")
            @Nullable String end,

            @Comment("Whether a Bukkit permission is required to select this blueprint.")
            @Default("false") boolean requirePermission,

            @Comment("Bukkit permission node when requirePermission is true.")
            @Nullable String permission,

            @Comment("Optional extra Vault cost added to core economy.createIslandCost.")
            @Default("0.0") double cost,

            @Comment("Maximum uses per player (0 = unlimited).")
            @Default("0") int maxUses,

            @Comment("Allow players to preview this blueprint using client-side ghost blocks (/is preview).")
            @Default("true") boolean previewEnabled,

            @Comment("Relative X spawn offset from anchor block when bedrock auto-detection is off or missing.")
            @Default("0.0") double spawnOffsetX,

            @Comment("Relative Y spawn offset.")
            @Default("1.0") double spawnOffsetY,

            @Comment("Relative Z spawn offset.")
            @Default("0.0") double spawnOffsetZ,

            @Comment("Default spawn yaw in degrees.")
            @Default("0.0") float spawnYaw,

            @Comment("Default spawn pitch in degrees.")
            @Default("0.0") float spawnPitch,

            @Comment("Auto-detect bedrock anchor block inside pasted schematic chunks as spawn/home anchor.")
            @Default("true") boolean detectBedrockAnchor,

            @Comment("Optional biome override applied when this blueprint is pasted (e.g. plains, cherry_grove).")
            @Nullable String defaultBiome,

            @Comment("Skip pasting air blocks from the schematic.")
            @Default("true") boolean ignoreAir,

            @Comment("Paste stored entities from the schematic.")
            @Default("true") boolean copyEntities,

            @Comment("Apply stored 3D/2D biome data from the schematic if present.")
            @Default("true") boolean copyBiomes,

            @Comment("Schematic rotation around anchor in degrees (0, 90, 180, 270).")
            @Default("0") int rotation,

            @Comment("Commands executed as console after island creation completes. Placeholders: <player>, <uuid>, <world>, <x>, <y>, <z>, <bundle>.")
            List<String> postPasteCommands,

            @Comment("Optional initial protection radius override for islands created with this blueprint (0 inherits ClassicConfig.defaultProtectionRadius).")
            @Default("0") int initialRadius,

            @Comment("Optional maximum protection radius override for islands created with this blueprint (0 inherits ClassicConfig.maxProtectionRadius).")
            @Default("0") int maxRadius,

            @Comment("Optional Overworld paste Y override for this blueprint (null inherits ClassicConfig.islandCenterY).")
            @Nullable Integer overworldY,

            @Comment("Optional Nether paste Y override for this blueprint (null inherits island center Y).")
            @Nullable Integer netherY,

            @Comment("Optional End paste Y override for this blueprint (null inherits island center Y).")
            @Nullable Integer endY
    ) {
        public BundleEntry(
                String displayName,
                List<String> description,
                String icon,
                int slot,
                String overworld,
                @Nullable String nether,
                @Nullable String end,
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
                boolean ignoreAir,
                boolean copyEntities,
                boolean copyBiomes,
                int rotation,
                List<String> postPasteCommands
        ) {
            this(displayName, description, icon, slot, overworld, nether, end, requirePermission, permission,
                    cost, maxUses, previewEnabled, spawnOffsetX, spawnOffsetY, spawnOffsetZ, spawnYaw, spawnPitch,
                    detectBedrockAnchor, defaultBiome, ignoreAir, copyEntities, copyBiomes, rotation,
                    postPasteCommands, 0, 0, null, null, null);
        }

        public BundleEntry(
                String displayName,
                List<String> description,
                String icon,
                int slot,
                String overworld,
                @Nullable String nether,
                @Nullable String end,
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
                boolean ignoreAir,
                boolean copyEntities,
                boolean copyBiomes,
                int rotation,
                List<String> postPasteCommands,
                int initialRadius,
                int maxRadius
        ) {
            this(displayName, description, icon, slot, overworld, nether, end, requirePermission, permission,
                    cost, maxUses, previewEnabled, spawnOffsetX, spawnOffsetY, spawnOffsetZ, spawnYaw, spawnPitch,
                    detectBedrockAnchor, defaultBiome, ignoreAir, copyEntities, copyBiomes, rotation,
                    postPasteCommands, initialRadius, maxRadius, null, null, null);
        }

        public BlueprintBundle toBlueprintBundle(String id, ClassicConfig cfg) {
            Map<World.Environment, String> envs = new EnumMap<>(World.Environment.class);
            String ow = (overworld != null && !overworld.isBlank()) ? overworld.trim() : cfg.defaultSchematic();
            envs.put(World.Environment.NORMAL, ow);
            String n = (nether != null && !nether.isBlank()) ? nether.trim()
                    : (cfg.netherEnabled() ? cfg.netherSchematic() : null);
            if (n != null && !n.isBlank()) {
                envs.put(World.Environment.NETHER, n);
            }
            String e = (end != null && !end.isBlank()) ? end.trim()
                    : (cfg.endEnabled() ? cfg.endSchematic() : null);
            if (e != null && !e.isBlank()) {
                envs.put(World.Environment.THE_END, e);
            }
            Map<World.Environment, Integer> heights = new EnumMap<>(World.Environment.class);
            if (overworldY != null) {
                heights.put(World.Environment.NORMAL, overworldY);
            }
            if (netherY != null) {
                heights.put(World.Environment.NETHER, netherY);
            }
            if (endY != null) {
                heights.put(World.Environment.THE_END, endY);
            }
            return new BlueprintBundle(
                    id,
                    displayName != null && !displayName.isBlank() ? displayName : id,
                    description != null ? description : List.of(),
                    icon != null && !icon.isBlank() ? icon : "GRASS_BLOCK",
                    slot,
                    envs,
                    requirePermission,
                    permission,
                    cost,
                    maxUses,
                    previewEnabled,
                    spawnOffsetX,
                    spawnOffsetY,
                    spawnOffsetZ,
                    spawnYaw,
                    spawnPitch,
                    detectBedrockAnchor,
                    defaultBiome,
                    new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotation),
                    postPasteCommands != null ? postPasteCommands : List.of(),
                    initialRadius,
                    maxRadius,
                    heights
            );
        }
    }

    public ClassicBlueprintsConfig withBundle(String id, BundleEntry entry) {
        Map<String, BundleEntry> copy = new LinkedHashMap<>(bundles != null ? bundles : Map.of());
        copy.put(id.trim(), entry);
        return new ClassicBlueprintsConfig(Collections.unmodifiableMap(copy));
    }

    public ClassicBlueprintsConfig withoutBundle(String id) {
        Map<String, BundleEntry> copy = new LinkedHashMap<>(bundles != null ? bundles : Map.of());
        copy.remove(id.trim());
        return new ClassicBlueprintsConfig(Collections.unmodifiableMap(copy));
    }

    public Map<String, BlueprintBundle> effectiveBundles(ClassicConfig cfg) {
        Map<String, BundleEntry> resolved = new LinkedHashMap<>();
        if (bundles != null) {
            resolved.putAll(bundles);
        }
        if (resolved.isEmpty()) {
            resolved.putAll(defaultBundles(cfg));
        }
        for (Map.Entry<String, String> legacy : cfg.effectiveSchematics().entrySet()) {
            resolved.putIfAbsent(legacy.getKey(), simpleEntry(
                    legacy.getKey(),
                    legacy.getValue(),
                    cfg
            ));
        }
        Map<String, BlueprintBundle> out = new LinkedHashMap<>();
        for (Map.Entry<String, BundleEntry> e : resolved.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null) {
                out.put(e.getKey().trim(), e.getValue().toBlueprintBundle(e.getKey().trim(), cfg));
            }
        }
        return Collections.unmodifiableMap(out);
    }

    public static ClassicBlueprintsConfig defaultsFor(ClassicConfig cfg) {
        return new ClassicBlueprintsConfig(defaultBundles(cfg));
    }

    public static Map<String, BundleEntry> defaultBundles(ClassicConfig cfg) {
        Map<String, BundleEntry> map = new LinkedHashMap<>();
        map.put("default", new BundleEntry(
                "<green><bold>Classic Island</bold></green>",
                List.of(
                        "<gray>Traditional floating Skyblock starter island.",
                        "<gray>Includes starter chest contents, oak tree, and bedrock anchor."
                ),
                "GRASS_BLOCK",
                0,
                cfg.defaultSchematic(),
                cfg.netherEnabled() ? cfg.netherSchematic() : null,
                cfg.endEnabled() ? cfg.endSchematic() : null,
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
                cfg.primaryDefaultBiome(),
                true,
                true,
                true,
                0,
                List.of()
        ));
        for (Map.Entry<String, String> extra : cfg.effectiveSchematics().entrySet()) {
            if (!map.containsKey(extra.getKey())) {
                map.put(extra.getKey(), simpleEntry(extra.getKey(), extra.getValue(), cfg));
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private static BundleEntry simpleEntry(String id, String file, ClassicConfig cfg) {
        return new BundleEntry(
                "<aqua><bold>" + id + "</bold></aqua>",
                List.of("<gray>Custom starter blueprint: " + id),
                "OAK_SAPLING",
                -1,
                file,
                cfg.netherEnabled() ? cfg.netherSchematic() : null,
                cfg.endEnabled() ? cfg.endSchematic() : null,
                false,
                "aethersky.blueprint." + id,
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
                true,
                true,
                true,
                0,
                List.of()
        );
    }
}
