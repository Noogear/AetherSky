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
        "AS-Biomes 空岛生物群系扩展配置",
        "支持整岛、单区块与自定义范围修改生物群系，修改后即时同步至在线玩家视野。"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record BiomesConfig(
        @Comment("整岛修改时仅处理已经加载的区块。")
        @Default("false") boolean skipUnloadedChunks,

        @Comment("整岛修改时是否允许生成尚不存在的区块。")
        @Default("false") boolean generateUnloadedChunks,

        @Comment({"群系修改完成后，是否立即向正在查看对应区块的在线玩家无感刷新群系外观。"})
        @Default("true") boolean seamlessClientRefresh,

        @Comment({"执行 /is island biome <群系> 或首次打开菜单时的默认修改范围：ISLAND（整岛）、CHUNK（当前区块）或 RANGE（指定半径）。"})
        @Default("ISLAND") BiomeScope defaultScope,

        @Comment({"RANGE（范围）模式默认选中的半径（格）。"})
        @Range(min = 1, max = 256)
        @Default("16") int defaultRangeRadius,

        @Comment({"玩家在 RANGE（范围）模式下允许指定的最大半径（格）。"})
        @Range(min = 1, max = 512)
        @Default("64") int maxRangeRadius,

        @Comment({"是否仅允许玩家选择下方目录中配置的群系（管理员不受限制）。"})
        @Default("true") boolean enforceCatalogWhitelist,

        @Comment({"玩家两次修改生物群系之间的冷却时间（秒，0 表示无冷却）。"})
        @Range(min = 0, max = 86400)
        @Default("30") int cooldownSeconds,

        @Comment({"当目录条目未单独指定价格时的默认基础费用（0.0 = 免费）。"})
        @Range(min = 0, max = 1_000_000_000)
        @Default("0.0") double defaultCost,

        @Comment({"ISLAND（整岛）范围模式的费用倍率。"})
        @Range(min = 0, max = 100)
        @Default("1.0") double islandCostMultiplier,

        @Comment({"CHUNK（单区块）范围模式的费用倍率。"})
        @Range(min = 0, max = 100)
        @Default("0.25") double chunkCostMultiplier,

        @Comment({"RANGE（范围）模式的费用倍率。"})
        @Range(min = 0, max = 100)
        @Default("0.5") double rangeCostMultiplier,

        @Comment({"创建或重置空岛后，是否自动静默应用蓝图配置的 default-biome（免费且不计冷却）。"})
        @Default("true") boolean applyBlueprintDefaultBiome,

        @Comment({"修改生物群系成功时播放给玩家的音效（格式：音效ID;音量;音调，填 NONE 关闭）。"})
        @Default("minecraft:block.enchantment_table.use;0.8;1.1") SoundSpec changeSound,

        @Comment({"修改生物群系成功时在玩家周围生成的粒子特效（格式：粒子名;数量;扩散偏移;速度，填 NONE 关闭）。"})
        @Default("ENCHANT;16;0.5;0.2") ParticleSpec changeParticle,

        @Comment({"可选生物群系目录（键名为群系标识，例如 plains、cherry_grove 或数据包群系 terralith:sakura_grove）。"})
        Map<String, BiomeEntryConfig> biomes
) {

    public record BiomeEntryConfig(
            @Comment("可选：MiniMessage 格式的自定义显示名称；留空则自动显示玩家客户端对应语言的原版群系名称。")
            @Default("") String displayName,

            @Comment("可选：在群系菜单中展示的额外说明文本（支持 MiniMessage）。")
            List<String> description,

            @Comment("菜单中该群系按钮使用的原版物品/方块材质名。")
            @Default("GRASS_BLOCK") String icon,

            @Comment("该群系的基础费用覆写（-1 继承 default-cost，0 = 免费）。")
            @Default("-1.0") double cost,

            @Comment("可选：选择该群系所需的额外权限节点（留空则无需额外权限）。")
            @Nullable String permission,

            @Comment("允许应用该群系的维度环境列表：NORMAL（主世界）、NETHER（地狱）、THE_END（末地）；留空表示全维度通用。")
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
            false,
            false,
            true,
            BiomeScope.ISLAND,
            16,
            64,
            true,
            30,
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
        defaultScope = defaultScope != null ? defaultScope : BiomeScope.ISLAND;
        changeSound = changeSound != null ? changeSound : SoundSpec.NONE;
        changeParticle = changeParticle != null ? changeParticle : ParticleSpec.NONE;
        if (biomes == null || biomes.isEmpty()) {
            biomes = defaultCatalog();
        }
    }

    public BiomeScope effectiveDefaultScope() {
        return defaultScope != null ? defaultScope : BiomeScope.ISLAND;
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
