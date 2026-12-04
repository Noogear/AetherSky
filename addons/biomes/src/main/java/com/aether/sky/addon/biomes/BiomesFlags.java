package com.aether.sky.addon.biomes;

import com.aether.sky.api.island.IslandMetaKey;
import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.player.PlayerMetaKey;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

/**
 * Custom island permission, persisted per-dimension biome metadata keys, and player UI preferences
 * contributed by {@code AS-Biomes}.
 */
public final class BiomesFlags {

    public static final String ADMIN_BYPASS = "aethersky.admin.bypass";
    public static final String PERM_USE = "aethersky.island.biome";
    public static final String PERM_SCOPE_ISLAND = "aethersky.biomes.scope.island";
    public static final String PERM_SCOPE_CHUNK = "aethersky.biomes.scope.chunk";
    public static final String PERM_SCOPE_RANGE = "aethersky.biomes.scope.range";
    public static final String PERM_BYPASS_COST = "aethersky.biomes.bypass.cost";
    public static final String PERM_BYPASS_COOLDOWN = "aethersky.biomes.bypass.cooldown";
    public static final String PERM_ADMIN = "aethersky.admin.biome";

    public static final NamespacedKey AUDIT_BIOME_CHANGE = new NamespacedKey("as_biomes", "change");

    public static final IslandPermission CHANGE_BIOME = IslandPermission.childOf(
            new NamespacedKey("as_biomes", "change_biome"),
            BuiltInFlagGroups.MANAGEMENT,
            BuiltInPermissions.MANAGE_SETTINGS,
            false,
            false
    );

    public static final IslandMetaKey<String> BIOME_NORMAL =
            IslandMetaKey.ofString(new NamespacedKey("as_biomes", "biome_normal"));
    public static final IslandMetaKey<String> BIOME_NETHER =
            IslandMetaKey.ofString(new NamespacedKey("as_biomes", "biome_nether"));
    public static final IslandMetaKey<String> BIOME_END =
            IslandMetaKey.ofString(new NamespacedKey("as_biomes", "biome_end"));

    public static final PlayerMetaKey<String> UI_SELECTED_SCOPE =
            PlayerMetaKey.ofString(new NamespacedKey("as_biomes", "ui_scope"));
    public static final PlayerMetaKey<Integer> UI_SELECTED_RADIUS =
            PlayerMetaKey.ofInt(new NamespacedKey("as_biomes", "ui_radius"));

    private BiomesFlags() {
    }

    public static IslandMetaKey<String> metaKeyFor(World.Environment environment) {
        if (environment == World.Environment.NETHER) {
            return BIOME_NETHER;
        }
        if (environment == World.Environment.THE_END) {
            return BIOME_END;
        }
        return BIOME_NORMAL;
    }
}
