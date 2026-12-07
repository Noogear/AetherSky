package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

import java.util.List;
import java.util.Map;

@Header({
        "AetherSky 空岛保护规则覆写配置",
        "将原版方块/物品材质名或原版方块标签映射到指定空岛权限键（例如 'redstone'、'interact-block'、",
        "'container-open'、'block-break'、'break-spawner'、'harvest-crop'、'ignite'，填 'none' 表示豁免）。"
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record ProtectionRulesConfig(
        @Comment({
                "自定义右键方块交互规则：原版方块材质名: 权限键（填 'none' 表示免检）。",
                "示例：BEACON: admin-override"
        })
        Map<String, String> interactBlocks,

        @Comment({
                "自定义玩家投射物击中方块规则：原版方块材质名: 权限键（填 'none' 表示免检）。",
                "示例：BELL: redstone"
        })
        Map<String, String> projectileHits,

        @Comment({"完全豁免方块交互保护检查的原版方块材质名列表。"})
        List<String> disabledInteractBlocks,

        @Comment({"完全豁免投射物击中保护检查的原版方块材质名列表。"})
        List<String> disabledProjectileHits,

        @Comment({
                "自定义右键原版方块标签规则：标签键: 权限键（填 'none' 表示免检）。",
                "示例：minecraft:candles: candle-cake"
        })
        Map<String, String> interactTags,

        @Comment({
                "自定义投射物击中原版方块标签规则：标签键: 权限键（填 'none' 表示免检）。",
                "示例：minecraft:buttons: button"
        })
        Map<String, String> projectileTags,

        @Comment({"完全豁免方块交互保护检查的原版方块标签列表。"})
        List<String> disabledInteractTags,

        @Comment({"完全豁免投射物击中保护检查的原版方块标签列表。"})
        List<String> disabledProjectileTags,

        @Comment({
                "自定义方块破坏细分类规则：原版方块材质名: 权限键（填 'none' 表示回退到普通 block-break 权限）。",
                "内置默认涵盖 SPAWNER / TRIAL_SPAWNER -> break-spawner、HOPPER -> break-hopper 及农作物 -> harvest-crop。"
        })
        Map<String, String> breakBlocks,

        @Comment({"禁用特殊破坏细分规则（刷怪笼/漏斗/农作物）并回退至普通 block-break 的原版方块材质名列表。"})
        List<String> disabledBreakBlocks,

        @Comment({
                "自定义方块破坏原版方块标签规则：标签键: 权限键（例如 minecraft:crops: harvest-crop）。"
        })
        Map<String, String> breakTags,

        @Comment({"禁用特殊破坏细分规则并回退至普通 block-break 的原版方块标签列表。"})
        List<String> disabledBreakTags,

        @Comment({
                "自定义手持物品右键使用规则：原版物品材质名: 权限键（填 'none' 表示免检）。",
                "内置默认涵盖 *_SPAWN_EGG -> spawn-egg、FLINT_AND_STEEL / FIRE_CHARGE -> ignite。"
        })
        Map<String, String> itemUseRules,

        @Comment({"完全豁免特殊手持物品使用保护检查的原版物品材质名列表。"})
        List<String> disabledItemUse,

        @Comment({
                "自定义桶/流体交互规则：原版物品材质名: 权限键（例如 WATER_BUCKET: bucket-water、LAVA_BUCKET: bucket-lava）。"
        })
        Map<String, String> bucketRules,

        @Comment({
                "自定义踩踏与物理触发规则（如压力板、耕地、海龟蛋）：原版方块材质名: 权限键 或 setting:<环境规则键>。"
        })
        Map<String, String> physicalRules
) {
    public ProtectionRulesConfig(
            Map<String, String> interactBlocks,
            Map<String, String> projectileHits,
            List<String> disabledInteractBlocks,
            List<String> disabledProjectileHits
    ) {
        this(interactBlocks, projectileHits, disabledInteractBlocks, disabledProjectileHits,
                Map.of(), Map.of(), List.of(), List.of(),
                Map.of(), List.of(), Map.of(), List.of(),
                Map.of(), List.of(), Map.of(), Map.of());
    }

    public ProtectionRulesConfig(
            Map<String, String> interactBlocks,
            Map<String, String> projectileHits,
            List<String> disabledInteractBlocks,
            List<String> disabledProjectileHits,
            Map<String, String> interactTags,
            Map<String, String> projectileTags,
            List<String> disabledInteractTags,
            List<String> disabledProjectileTags
    ) {
        this(interactBlocks, projectileHits, disabledInteractBlocks, disabledProjectileHits,
                interactTags, projectileTags, disabledInteractTags, disabledProjectileTags,
                Map.of(), List.of(), Map.of(), List.of(),
                Map.of(), List.of(), Map.of(), Map.of());
    }
}
