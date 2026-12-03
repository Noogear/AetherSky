package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

import java.util.List;
import java.util.Map;

@Header({
        "AetherSky Protection Rules Override Configuration",
        "Maps Bukkit Material names or Block Tags to permission keys (e.g. 'redstone', 'interact-block',",
        "'container-open', 'block-break', 'break-spawner', 'harvest-crop', 'ignite', or 'none' to exempt)."
})
@Version(value = 2, key = "config-version", autoBackup = true)
public record ProtectionRulesConfig(
        @Comment({
                "Custom right-click block interaction rules: MATERIAL_NAME: permission_key (or 'none' to exempt).",
                "Example: BEACON: admin-override"
        })
        Map<String, String> interactBlocks,

        @Comment({
                "Custom player projectile hit rules: MATERIAL_NAME: permission_key (or 'none' to exempt).",
                "Example: BELL: redstone"
        })
        Map<String, String> projectileHits,

        @Comment({"Materials completely exempted from block interaction protection checks."})
        List<String> disabledInteractBlocks,

        @Comment({"Materials completely exempted from projectile hit protection checks."})
        List<String> disabledProjectileHits,

        @Comment({
                "Custom right-click block Tag rules: TAG_KEY: permission_key (or 'none' to exempt).",
                "Example: minecraft:candles: candle-cake"
        })
        Map<String, String> interactTags,

        @Comment({
                "Custom projectile-hit block Tag rules: TAG_KEY: permission_key (or 'none' to exempt).",
                "Example: minecraft:buttons: button"
        })
        Map<String, String> projectileTags,

        @Comment({"Bukkit block Tags exempted from block interaction protection checks."})
        List<String> disabledInteractTags,

        @Comment({"Bukkit block Tags exempted from projectile hit protection checks."})
        List<String> disabledProjectileTags,

        @Comment({
                "Custom block break classification rules: MATERIAL_NAME: permission_key (or 'none' to fall back to block-break).",
                "Built-in defaults cover SPAWNER/TRIAL_SPAWNER -> break-spawner, HOPPER -> break-hopper, and crops -> harvest-crop."
        })
        Map<String, String> breakBlocks,

        @Comment({"Materials whose specialized break rule override (crop/hopper/spawner) is disabled (uses normal block-break)."})
        List<String> disabledBreakBlocks,

        @Comment({
                "Custom block break Tag rules: TAG_KEY: permission_key (e.g. minecraft:crops: harvest-crop)."
        })
        Map<String, String> breakTags,

        @Comment({"Bukkit block Tags whose specialized break rule override is disabled."})
        List<String> disabledBreakTags,

        @Comment({
                "Custom held-item right-click rules: ITEM_MATERIAL_NAME: permission_key (or 'none' to disable).",
                "Built-in defaults cover *_SPAWN_EGG -> spawn-egg, FLINT_AND_STEEL/FIRE_CHARGE -> ignite."
        })
        Map<String, String> itemUseRules,

        @Comment({"Held item materials exempted from specialized item-use protection rules."})
        List<String> disabledItemUse,

        @Comment({
                "Custom bucket/fluid target rules: MATERIAL_NAME: permission_key (e.g. WATER_BUCKET: bucket-water, LAVA_BUCKET: bucket-lava)."
        })
        Map<String, String> bucketRules,

        @Comment({
                "Custom physical pressure-plate/trampling rules: MATERIAL_NAME: permission_key or setting:<setting_key> (e.g. FARMLAND, TURTLE_EGG)."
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
