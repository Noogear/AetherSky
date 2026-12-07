package com.aether.sky.addon.classic;

import com.aether.runtime.PaperMaterials;
import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.RequiresRestart;
import com.aether.config.annotation.Version;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Header({
        "AS-Skyblock 经典空岛玩法配置文件",
        "控制空岛世界参数、网格间距、保护边长、成员/回家点上限、冷却时间、维度开启与基础玩法机制。"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record ClassicConfig(
        @Comment({"主空岛世界名称（修改后需重启服务器生效）。"})
        @RequiresRestart("经典空岛主世界名称")
        @Default("skyblock_world") String worldName,

        @Comment({"主空岛世界维度环境类型：NORMAL（主世界）、NETHER（地狱）或 THE_END（末地）；修改后需重启生效。"})
        @RequiresRestart("经典空岛主世界维度环境")
        @Default("NORMAL") World.Environment environment,

        @Comment({"网格槽位边长（区块，32 区块对应一个 Region 文件；修改后需重启，已有世界须保持原值）。"})
        @RequiresRestart("空岛网格间距")
        @Range(min = 1, max = 4096)
        @Default("32") int spacingChunks,

        @Comment({"新建经典空岛粘贴时的默认中心 Y 坐标。"})
        @Range(min = -32, max = 280)
        @Default("100") int islandCenterY,

        @Comment({"玩家可将空岛保护边长缩小的最小值（区块；需满足 1 <= 最小 <= 默认 <= 最大 <= spacing-chunks）。"})
        @Range(min = 1, max = 4096)
        @Default("2") int minSizeChunks,

        @Comment({"新建空岛的初始保护边长（区块；最高可扩展至 max-size-chunks）。"})
        @Range(min = 1, max = 4096)
        @Default("8") int defaultSizeChunks,

        @Comment({"单座空岛允许扩展到的最大保护边长（区块；自动受 spacing-chunks 网格间距上限约束）。"})
        @Range(min = 1, max = 4096)
        @Default("24") int maxSizeChunks,

        @Comment({"单座空岛的团队总人数上限（包含岛主本人）。"})
        @Range(min = 1, max = 100)
        @Default("8") int maxMembers,

        @Comment({"每座空岛允许创建的自定义回家点数量上限（/is home set <名称>）。"})
        @Range(min = 1, max = 50)
        @Default("5") int maxHomes,

        @Comment({"玩家发起 /is team invite 组队邀请后的有效等待时间（秒）。"})
        @Range(min = 10, max = 600)
        @Default("60") int inviteExpireSeconds,

        @Comment({"两次执行 /is island create 建岛之间的冷却时间（秒，0 表示无冷却）。"})
        @Range(min = 0, max = 86400)
        @Default("300") int createCooldownSeconds,

        @Comment({"两次执行 /is island reset 重置空岛之间的冷却时间（秒，0 表示无冷却）。"})
        @Range(min = 0, max = 86400)
        @Default("300") int resetCooldownSeconds,

        @Comment({"每名玩家允许重置空岛的最大次数（0 = 无限制；可通过权限节点 aethersky.skyblock.limit.resets.<数值> 覆写）。"})
        @Range(min = 0, max = 1000)
        @Default("0") int maxResets,

        @Comment({"执行 /is island create 建岛完成后，是否自动将岛主传送至新空岛。"})
        @Default("true") boolean teleportOnCreate,

        @Comment({"执行 /is island reset 重置完成后，是否自动将岛主传送回空岛回家点。"})
        @Default("true") boolean teleportOnReset,

        @Comment({"被邀请玩家执行 /is team accept 加入团队后，是否自动传送至该空岛。"})
        @Default("true") boolean teleportOnAccept,

        @Comment({"默认开局结构文件名（存放于 plugins/AetherSky/addons/as_skyblock/schematics/ 目录中）。"})
        @Default("classic_island.schem") String defaultSchematic,

        @Comment({"可供 /is island create <名称> 使用的额外结构文件映射（格式：结构名称: 文件名）。"})
        Map<String, String> schematics,

        @Comment({"启用 AS-Visuals 与 PacketEvents 时，是否在新空岛上方自动生成欢迎悬浮全息文字。"})
        @Default("true") boolean welcomeHologramEnabled,

        @Comment({"欢迎全息文字相对于空岛中心 Y 坐标的垂直高度偏移（区块）。"})
        @Default("3.0") double welcomeHologramOffsetY,

        @Comment({"自定义欢迎全息文字内容（支持 MiniMessage 格式与 <owner> 占位符；留空使用内置默认文本）。"})
        List<String> welcomeHologramLines,

        @Comment({"经典空岛玩家主指令名称（不带斜杠，默认 is；修改后需重启生效）。"})
        @RequiresRestart("经典空岛玩家主指令")
        @Default("is") String primaryCommand,

        @Comment({"在 /help 中显示的经典空岛指令简介（修改后需重启生效）。"})
        @RequiresRestart("经典空岛指令简介")
        @Default("Classic Skyblock island command") String commandDescription,

        @Comment({"经典空岛主指令 primary-command 的额外别名列表（留空默认注册 island、skyblock；修改后需重启生效）。"})
        @RequiresRestart("经典空岛指令别名")
        List<String> commandAliases,

        @Comment({"是否启用空岛地狱维度（Folia 服务端需在 bukkit.yml 中预先配置对应世界生成器）。"})
        @Default("false") boolean netherEnabled,

        @Comment({"空岛地狱维度对应的世界名称。"})
        @Default("skyblock_world_nether") String netherWorldName,

        @Comment({"空岛地狱维度使用的默认结构文件名（位于 schematics/ 目录中）。"})
        @Default("classic_nether.schem") String netherSchematic,

        @Comment({"空岛地狱维度新生成虚空区块的默认生物群系标识。"})
        @Default("nether_wastes") String netherDefaultBiome,

        @Comment({"是否启用空岛末地维度（Folia 服务端需在 bukkit.yml 中预先配置对应世界生成器）。"})
        @Default("false") boolean endEnabled,

        @Comment({"空岛末地维度对应的世界名称。"})
        @Default("skyblock_world_the_end") String endWorldName,

        @Comment({"空岛末地维度使用的默认结构文件名（位于 schematics/ 目录中）。"})
        @Default("classic_end.schem") String endSchematic,

        @Comment({"空岛末地维度新生成虚空区块的默认生物群系标识。"})
        @Default("the_end") String endDefaultBiome,

        @Comment({"创建主空岛世界时使用的世界种子（0 表示随机/使用默认种子）。"})
        @Default("0") long worldSeed,

        @Comment({"主空岛世界新生成虚空区块的默认生物群系标识。"})
        @Default("plains") String primaryDefaultBiome,

        @Comment({"创建空岛地狱维度时使用的世界种子（0 表示随机/使用默认种子）。"})
        @Default("0") long netherSeed,

        @Comment({"创建空岛末地维度时使用的世界种子（0 表示随机/使用默认种子）。"})
        @Default("0") long endSeed,

        @Comment({"执行 /is island reset <蓝图> 时，是否允许玩家重新选择其他开局蓝图。"})
        @Default("true") boolean resetAllowBlueprintChoice,

        @Comment({"当磁盘中缺失默认结构文件时，自动生成的初始岛屿中心锚点方块材质名（如 BEDROCK）。"})
        @Default("BEDROCK") String starterAnchorBlock,

        @Comment({"是否允许拥有岩浆桶或破坏权限的玩家在经典空岛上用空桶右键黑曜石将其还原为岩浆。"})
        @Default("true") boolean enableObsidianToLava
) {
    public Material effectiveStarterAnchorBlock() {
        if (starterAnchorBlock == null || starterAnchorBlock.isBlank()) {
            return Material.BEDROCK;
        }
        Material matched = PaperMaterials.find(starterAnchorBlock.trim().toUpperCase(java.util.Locale.ROOT));
        return (matched != null && (org.bukkit.Bukkit.getServer() == null || matched.isBlock())) ? matched : Material.BEDROCK;
    }

    public Map<String, String> effectiveSchematics() {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("default", defaultSchematic);
        if (schematics != null) {
            for (Map.Entry<String, String> e : schematics.entrySet()) {
                if (e.getKey() != null && !e.getKey().isBlank()
                        && e.getValue() != null && !e.getValue().isBlank()) {
                    merged.put(e.getKey().trim(), e.getValue().trim());
                }
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    public String effectivePrimaryCommand() {
        return primaryCommand != null && !primaryCommand.isBlank() ? primaryCommand.trim() : "is";
    }

    public String effectiveCommandDescription() {
        return commandDescription != null && !commandDescription.isBlank()
                ? commandDescription.trim()
                : "Classic Skyblock island command";
    }

    public List<String> effectiveHologramLines() {
        if (welcomeHologramLines == null || welcomeHologramLines.isEmpty()) {
            String cmd = effectivePrimaryCommand();
            return List.of(
                    "<gradient:#55FFFF:#55AAFF><bold><owner>'s Island</bold></gradient>",
                    "<gray>Use <yellow>/" + cmd + " island info</yellow> to manage members & templates"
            );
        }
        return welcomeHologramLines;
    }

    public List<String> effectiveCommandAliases() {
        if (commandAliases == null || commandAliases.isEmpty()) {
            return List.of("island", "skyblock");
        }
        return commandAliases;
    }
}
