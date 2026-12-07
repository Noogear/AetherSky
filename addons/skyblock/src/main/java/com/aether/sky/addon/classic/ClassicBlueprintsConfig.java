package com.aether.sky.addon.classic;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.permission.SkyPermissions;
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
        "AS-Skyblock 经典空岛蓝图包配置文件（blueprints.yml）",
        "配置在 /is island create 创建菜单和 /is island reset <蓝图> 中可供玩家选择的开局空岛蓝图。"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ClassicBlueprintsConfig(
        @Comment("蓝图包列表（格式：蓝图ID -> 蓝图详细配置）。")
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
            @Comment("在创建/重置空岛菜单中显示的蓝图名称（支持 MiniMessage 颜色格式）。")
            @Default("<green><bold>Classic Island</bold></green>") String displayName,

            @Comment("在创建/重置空岛菜单中显示的蓝图简介（多行文本，支持 MiniMessage）。")
            List<String> description,

            @Comment("菜单中该蓝图图标使用的原版物品/方块材质名（也支持 head:<纹理>）。")
            @Default("GRASS_BLOCK") String icon,

            @Comment("在菜单中的优先显示槽位编号（-1 表示按顺序自动排布）。")
            @Default("-1") int slot,

            @Comment("主世界空岛结构文件名（存放于 addons/as_skyblock/schematics/ 目录中）。")
            @Default("classic_island.schem") String overworld,

            @Comment("可选：地狱维度空岛结构文件名（存放于 schematics/ 目录；留空或省略表示继承默认配置）。")
            @Nullable String nether,

            @Comment("可选：末地维度空岛结构文件名（存放于 schematics/ 目录；留空或省略表示继承默认配置）。")
            @Nullable String end,

            @Comment("选择该蓝图建岛时是否需要拥有指定权限节点。")
            @Default("false") boolean requirePermission,

            @Comment("当 require-permission 为 true 时校验的权限节点名。")
            @Nullable String permission,

            @Comment("选择该蓝图时额外扣除的经济费用（会在核心 config.yml 的 economy.costs.create-island 基础上叠加；0.0 表示无额外费用）。")
            @Default("0.0") double cost,

            @Comment("每名玩家允许使用此蓝图创建/重置的最大次数（0 = 无限制）。")
            @Default("0") int maxUses,

            @Comment("是否允许玩家通过 /is island preview 预览此蓝图外观。")
            @Default("true") boolean previewEnabled,

            @Comment("未开启基岩锚点检测或结构中无基岩时，出生点相对中心锚点的 X 轴偏移（格）。")
            @Default("0.0") double spawnOffsetX,

            @Comment("出生点相对中心锚点的 Y 轴高度偏移（格）。")
            @Default("1.0") double spawnOffsetY,

            @Comment("出生点相对中心锚点的 Z 轴偏移（格）。")
            @Default("0.0") double spawnOffsetZ,

            @Comment("玩家传送至默认出生点时的水平朝向角（Yaw，单位：度）。")
            @Default("0.0") float spawnYaw,

            @Comment("玩家传送至默认出生点时的俯仰视角（Pitch，单位：度）。")
            @Default("0.0") float spawnPitch,

            @Comment("粘贴结构后是否自动识别其中的基岩方块作为空岛出生点与回家锚点。")
            @Default("true") boolean detectBedrockAnchor,

            @Comment("可选：粘贴此蓝图后默认应用的生物群系标识（如 plains、cherry_grove；留空或省略表示继承默认）。")
            @Nullable String defaultBiome,

            @Comment("粘贴此蓝图结构时是否跳过空气方块。")
            @Default("true") boolean ignoreAir,

            @Comment("粘贴此蓝图结构时是否复制其中保存的实体。")
            @Default("true") boolean copyEntities,

            @Comment("粘贴此蓝图结构时是否应用其中保存的生物群系数据。")
            @Default("true") boolean copyBiomes,

            @Comment("粘贴结构时绕中心锚点的水平旋转角度（支持 0、90、180、270）。")
            @Default("0") int rotation,

            @Comment("建岛完成后以控制台身份自动执行的指令列表（可用占位符：<player>、<uuid>、<world>、<x>、<y>、<z>、<bundle>）。")
            List<String> postPasteCommands,

            @Comment("可选：使用此蓝图建岛时的初始保护边长覆写（区块；0 表示继承经典空岛配置中的 default-size-chunks）。")
            @Default("0") int initialSizeChunks,

            @Comment("可选：使用此蓝图建岛时的最大保护边长覆写（区块；0 表示继承经典空岛配置中的 max-size-chunks）。")
            @Default("0") int maxSizeChunks,

            @Comment("可选：此蓝图主世界粘贴 Y 坐标覆写（留空或省略表示继承经典空岛配置中的 island-center-y）。")
            @Nullable Integer overworldY,

            @Comment("可选：此蓝图地狱维度粘贴 Y 坐标覆写（留空或省略表示继承默认中心高度）。")
            @Nullable Integer netherY,

            @Comment("可选：此蓝图末地维度粘贴 Y 坐标覆写（留空或省略表示继承默认中心高度）。")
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
                int initialSizeChunks,
                int maxSizeChunks
        ) {
            this(displayName, description, icon, slot, overworld, nether, end, requirePermission, permission,
                    cost, maxUses, previewEnabled, spawnOffsetX, spawnOffsetY, spawnOffsetZ, spawnYaw, spawnPitch,
                    detectBedrockAnchor, defaultBiome, ignoreAir, copyEntities, copyBiomes, rotation,
                    postPasteCommands, initialSizeChunks, maxSizeChunks, null, null, null);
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
                    new SchematicPasteOptions(ignoreAir, copyEntities, copyBiomes, rotation, null, Map.of()),
                    postPasteCommands != null ? postPasteCommands : List.of(),
                    initialSizeChunks,
                    maxSizeChunks,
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
                SkyPermissions.blueprintPermission("skyblock", id),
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
