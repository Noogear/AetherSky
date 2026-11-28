package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

import java.util.List;
import java.util.Map;

@Header({
        "AetherSky Protection Rules Override Configuration",
        "Maps Bukkit Material names or Block Tags to permission keys (e.g. 'redstone', 'interact_block',",
        "'container_open', 'block_break', or 'none' to exempt from automatic interact/projectile protection)."
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ProtectionRulesConfig(
        @Comment({
                "Custom right-click block interaction rules: MATERIAL_NAME: permission_key (or 'none' to exempt).",
                "Example: BEACON: admin_override"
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
                "Example: minecraft:candles: candle_cake"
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
        List<String> disabledProjectileTags
) {
    public ProtectionRulesConfig(
            Map<String, String> interactBlocks,
            Map<String, String> projectileHits,
            List<String> disabledInteractBlocks,
            List<String> disabledProjectileHits
    ) {
        this(interactBlocks, projectileHits, disabledInteractBlocks, disabledProjectileHits,
                Map.of(), Map.of(), List.of(), List.of());
    }
}
