package com.aether.sky.addon.biomes;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import com.aether.text.ParticleSpec;
import com.aether.text.SoundSpec;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration model for {@code AS-Biomes} ({@code plugins/AetherSky/addons/as_biomes/config.yml}).
 */
@Header({
        "AS-Biomes Configuration",
        "Island, chunk, and range biome replacement powered by async FAWE with seamless client biome packet refresh."
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record BiomesConfig(
        @Comment({"Biome mutation engine mode: AUTO (FAWE on Paper, Native on Folia), FAWE, or NATIVE_FOLIA."})
        @Default("AUTO") EngineMode engineMode,

        @Comment({"Set true ONLY when using a Folia-compatible FAWE fork."})
        @Default("false") boolean allowFaweOnFolia,

        @Comment({"Skip unloaded/ungenerated void chunks when replacing a full island (recommended false for FAWE, true for Native)."})
        @Default("false") boolean faweOnlyLoadedChunks,

        @Comment({"Chunks processed per tick by the Native Folia fallback engine."})
        @Range(min = 1, max = 64)
        @Default("4") int nativeChunksPerTick,

        @Comment({"Allow the Native Folia fallback engine to generate unloaded chunks during full-island changes."})
        @Default("false") boolean nativeGenerateUnloadedChunks,

        @Comment({"Immediately push seamless biome-only chunk updates to online players viewing modified chunks."})
        @Default("true") boolean seamlessClientRefresh,

        @Comment({"Default scope when running /is biome <biome> or opening the GUI for the first time: ISLAND, CHUNK, or RANGE."})
        @Default("ISLAND") BiomeScope defaultScope,

        @Comment({"Default radius (in blocks) selected for RANGE mode."})
        @Range(min = 1, max = 256)
        @Default("16") int defaultRangeRadius,

        @Comment({"Maximum allowed radius (in blocks) players can specify for RANGE mode."})
        @Range(min = 1, max = 512)
        @Default("64") int maxRangeRadius,

        @Comment({"Restrict player biome changes strictly to the configured catalog entries below (admins always bypass)."})
        @Default("true") boolean enforceCatalogWhitelist,

        @Comment({"Cooldown in seconds between player biome changes (0 disables cooldown)."})
        @Range(min = 0, max = 86400)
        @Default("30") int cooldownSeconds,

        @Comment({"Enable Vault economy charges for player-initiated biome changes."})
        @Default("true") boolean economyEnabled,

        @Comment({"Who pays for player-initiated biome changes: ACTOR or OWNER."})
        @Default("ACTOR") ChargeTarget chargeTarget,

        @Comment({"Default base cost when a catalog entry does not specify its own cost (0 = free)."})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double defaultCost,

        @Comment({"Cost multiplier applied in ISLAND scope."})
        @Range(min = 0, max = 100)
        @Default("1.0") double islandCostMultiplier,

        @Comment({"Cost multiplier applied in CHUNK scope."})
        @Range(min = 0, max = 100)
        @Default("0.25") double chunkCostMultiplier,

        @Comment({"Cost multiplier applied in RANGE scope."})
        @Range(min = 0, max = 100)
        @Default("0.5") double rangeCostMultiplier,

        @Comment({"Automatically apply a blueprint's defaultBiome silently (free, no cooldown) after island create/reset."})
        @Default("true") boolean applyBlueprintDefaultBiome,

        @Comment({"Sound played to the player when a biome change succeeds."})
        @Default("minecraft:block.enchantment_table.use;0.8;1.1") SoundSpec changeSound,

        @Comment({"Particle spawned around the player when a biome change succeeds."})
        @Default("ENCHANT;16;0.5;0.2") ParticleSpec changeParticle,

        @Comment({"Curated biome catalog (key = NamespacedKey such as plains, cherry_grove, or terralith:sakura_grove)."})
        Map<String, BiomeEntryConfig> biomes
) {

    public enum EngineMode {
        AUTO,
        FAWE,
        NATIVE_FOLIA
    }

    public enum ChargeTarget {
        ACTOR,
        OWNER
    }

    public record BiomeEntryConfig(
            @Comment("Optional MiniMessage display name. Leave blank to use the player's localized Minecraft biome name.")
            @Default("") String displayName,

            @Comment("Optional lore description lines shown in the biome GUI.")
            List<String> description,

            @Comment("Bukkit Material name for the GUI icon.")
            @Default("GRASS_BLOCK") String icon,

            @Comment("Base economy cost override for this biome (-1 inherits default-cost, 0 = free).")
            @Default("-1.0") double cost,

            @Comment("Optional extra Bukkit permission node required to select this biome (blank = no extra permission).")
            @Nullable String permission,

            @Comment("Allowed world environments: NORMAL, NETHER, THE_END (empty = allowed in all dimensions).")
            List<String> environments
    ) {
        public BiomeEntryConfig {
            displayName = displayName != null ? displayName : "";
            description = description != null ? List.copyOf(description) : List.of();
            icon = (icon != null && !icon.isBlank()) ? icon.trim() : "GRASS_BLOCK";
            environments = environments != null ? List.copyOf(environments) : List.of();
        }
    }

    public static final BiomesConfig DEFAULTS = new BiomesConfig(
            EngineMode.AUTO,
            false,
            false,
            4,
            false,
            true,
            BiomeScope.ISLAND,
            16,
            64,
            true,
            30,
            true,
            ChargeTarget.ACTOR,
            0.0,
            1.0,
            0.25,
            0.5,
            true,
            SoundSpec.parse("minecraft:block.enchantment_table.use;0.8;1.1"),
            ParticleSpec.parse("ENCHANT;16;0.5;0.2"),
            defaultCatalog()
    );

    public BiomesConfig {
        engineMode = engineMode != null ? engineMode : EngineMode.AUTO;
        defaultScope = defaultScope != null ? defaultScope : BiomeScope.ISLAND;
        chargeTarget = chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
        changeSound = changeSound != null ? changeSound : SoundSpec.NONE;
        changeParticle = changeParticle != null ? changeParticle : ParticleSpec.NONE;
        if (biomes == null || biomes.isEmpty()) {
            biomes = defaultCatalog();
        }
    }

    public EngineMode effectiveEngineMode() {
        return engineMode != null ? engineMode : EngineMode.AUTO;
    }

    public BiomeScope effectiveDefaultScope() {
        return defaultScope != null ? defaultScope : BiomeScope.ISLAND;
    }

    public ChargeTarget effectiveChargeTarget() {
        return chargeTarget != null ? chargeTarget : ChargeTarget.ACTOR;
    }

    public int clampRangeRadius(int requested) {
        int max = Math.max(1, maxRangeRadius);
        return Math.max(1, Math.min(max, requested));
    }

    public double multiplierFor(BiomeScope scope) {
        return switch (scope) {
            case ISLAND -> Math.max(0.0, islandCostMultiplier);
            case CHUNK -> Math.max(0.0, chunkCostMultiplier);
            case RANGE -> Math.max(0.0, rangeCostMultiplier);
        };
    }

    public static Map<String, BiomeEntryConfig> defaultCatalog() {
        Map<String, BiomeEntryConfig> map = new LinkedHashMap<>();
        List<String> overworld = List.of("NORMAL");
        List<String> nether = List.of("NETHER");
        List<String> end = List.of("THE_END");
        map.put("plains", entry("GRASS_BLOCK", -1.0, overworld));
        map.put("forest", entry("OAK_SAPLING", -1.0, overworld));
        map.put("flower_forest", entry("POPPY", -1.0, overworld));
        map.put("birch_forest", entry("BIRCH_SAPLING", -1.0, overworld));
        map.put("taiga", entry("SPRUCE_SAPLING", -1.0, overworld));
        map.put("jungle", entry("JUNGLE_SAPLING", -1.0, overworld));
        map.put("savanna", entry("ACACIA_SAPLING", -1.0, overworld));
        map.put("desert", entry("SAND", -1.0, overworld));
        map.put("badlands", entry("RED_SAND", -1.0, overworld));
        map.put("snowy_plains", entry("SNOW_BLOCK", -1.0, overworld));
        map.put("swamp", entry("LILY_PAD", -1.0, overworld));
        map.put("mangrove_swamp", entry("MANGROVE_PROPAGULE", -1.0, overworld));
        map.put("mushroom_fields", entry("MYCELIUM", -1.0, overworld));
        map.put("cherry_grove", entry("CHERRY_SAPLING", -1.0, overworld));
        map.put("meadow", entry("DANDELION", -1.0, overworld));
        map.put("beach", entry("SANDSTONE", -1.0, overworld));
        map.put("river", entry("CLAY", -1.0, overworld));
        map.put("warm_ocean", entry("BRAIN_CORAL_BLOCK", -1.0, overworld));
        map.put("deep_ocean", entry("PRISMARINE", -1.0, overworld));
        map.put("nether_wastes", entry("NETHERRACK", -1.0, nether));
        map.put("crimson_forest", entry("CRIMSON_NYLIUM", -1.0, nether));
        map.put("warped_forest", entry("WARPED_NYLIUM", -1.0, nether));
        map.put("soul_sand_valley", entry("SOUL_SAND", -1.0, nether));
        map.put("basalt_deltas", entry("BASALT", -1.0, nether));
        map.put("the_end", entry("END_STONE", -1.0, end));
        return Collections.unmodifiableMap(map);
    }

    private static BiomeEntryConfig entry(String icon, double cost, List<String> envs) {
        return new BiomeEntryConfig("", List.of(), icon, cost, null, envs);
    }
}
