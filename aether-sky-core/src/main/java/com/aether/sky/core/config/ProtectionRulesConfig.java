package com.aether.sky.core.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

import java.util.List;
import java.util.Map;

@Header({
        "AetherSky Protection Rules Override Configuration",
        "Maps Bukkit Material names to permission keys (e.g. 'redstone', 'interact_block', 'container_open',",
        "'block_break', or 'none' to exempt a block from automatic interact/projectile protection)."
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
        List<String> disabledProjectileHits
) {
}
