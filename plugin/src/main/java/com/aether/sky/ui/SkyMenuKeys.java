package com.aether.sky.ui;

import com.aether.gui.menu.ContextKey;
import com.aether.gui.menu.MenuSpec;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Shared typed {@link ContextKey} contracts and biome display defaults for {@code com.aether.sky.ui}.
 */
final class SkyMenuKeys {

    private SkyMenuKeys() {
    }

    static final List<Biome> CURATED_BIOMES = List.of(
            Biome.PLAINS, Biome.FOREST, Biome.TAIGA, Biome.JUNGLE,
            Biome.SAVANNA, Biome.DESERT, Biome.SNOWY_PLAINS, Biome.SWAMP,
            Biome.MUSHROOM_FIELDS, Biome.CHERRY_GROVE, Biome.MEADOW, Biome.BEACH,
            Biome.RIVER, Biome.DEEP_OCEAN, Biome.NETHER_WASTES, Biome.THE_END
    );

    private static final Map<String, Material> DEFAULT_BIOME_ICONS = Map.ofEntries(
            Map.entry("PLAINS", Material.GRASS_BLOCK),
            Map.entry("FOREST", Material.OAK_SAPLING),
            Map.entry("TAIGA", Material.SPRUCE_SAPLING),
            Map.entry("JUNGLE", Material.JUNGLE_SAPLING),
            Map.entry("SAVANNA", Material.ACACIA_SAPLING),
            Map.entry("DESERT", Material.SAND),
            Map.entry("SNOWY_PLAINS", Material.SNOW_BLOCK),
            Map.entry("SWAMP", Material.MANGROVE_PROPAGULE),
            Map.entry("MUSHROOM_FIELDS", Material.MYCELIUM),
            Map.entry("CHERRY_GROVE", Material.CHERRY_SAPLING),
            Map.entry("MEADOW", Material.DANDELION),
            Map.entry("BEACH", Material.SANDSTONE),
            Map.entry("RIVER", Material.CLAY),
            Map.entry("DEEP_OCEAN", Material.PRISMARINE),
            Map.entry("NETHER_WASTES", Material.NETHERRACK),
            Map.entry("THE_END", Material.END_STONE)
    );

    static final ContextKey<Island> ISLAND = ContextKey.of("island", Island.class);
    static final ContextKey<GameModeAddon> GAME_MODE = ContextKey.of("gameMode", GameModeAddon.class);
    static final ContextKey<BlueprintBundle> BUNDLE = ContextKey.of("bundle", BlueprintBundle.class);
    static final ContextKey<String> BUNDLE_ID = ContextKey.of("bundleId", String.class);
    static final ContextKey<IslandMember> MEMBER = ContextKey.of("member", IslandMember.class);
    static final ContextKey<String> MEMBER_NAME = ContextKey.of("memberName", String.class);
    @SuppressWarnings("rawtypes")
    static final ContextKey<List> ROLES = ContextKey.of("roles", List.class);
    static final ContextKey<IslandRole> SELECTED_ROLE = ContextKey.of("selectedRole", IslandRole.class);
    static final ContextKey<IslandPermission> PERMISSION = ContextKey.of("permission", IslandPermission.class);
    static final ContextKey<TriState> PERM_STATE = ContextKey.of("permState", TriState.class);
    static final ContextKey<IslandSetting> SETTING = ContextKey.of("setting", IslandSetting.class);
    static final ContextKey<Boolean> SETTING_VALUE = ContextKey.of("settingValue", Boolean.class);
    static final ContextKey<Biome> BIOME = ContextKey.of("biome", Biome.class);
    static final ContextKey<String> HOME_NAME = ContextKey.of("homeName", String.class);
    static final ContextKey<Boolean> HOME_IS_DEFAULT = ContextKey.of("homeIsDefault", Boolean.class);
    static final ContextKey<IslandWarp> WARP = ContextKey.of("warp", IslandWarp.class);
    static final ContextKey<IslandCoop> COOP = ContextKey.of("coop", IslandCoop.class);
    static final ContextKey<String> TEMPLATE_KEY = ContextKey.of("templateKey", String.class);
    static final ContextKey<UUID> BANNED_ID = ContextKey.of("bannedId", UUID.class);
    static final ContextKey<String> BANNED_NAME = ContextKey.of("bannedName", String.class);
    static final ContextKey<UUID> VISITOR_ID = ContextKey.of("visitorId", UUID.class);
    static final ContextKey<String> VISITOR_NAME = ContextKey.of("visitorName", String.class);
    static final ContextKey<Runnable> ON_CONFIRM = ContextKey.of("onConfirm", Runnable.class);
    static final ContextKey<RadiusBounds> RADIUS_BOUNDS = ContextKey.of("bounds", RadiusBounds.class);
    static final ContextKey<Boolean> CAN_EDIT = ContextKey.of("canEdit", Boolean.class);
    static final ContextKey<Boolean> CAN_ROLES = ContextKey.of("canRoles", Boolean.class);
    static final ContextKey<Boolean> CAN_KICK = ContextKey.of("canKick", Boolean.class);
    static final ContextKey<Boolean> CAN_MANAGE_HOMES = ContextKey.of("canManageHomes", Boolean.class);
    static final ContextKey<Boolean> CAN_MANAGE_WARPS = ContextKey.of("canManageWarps", Boolean.class);
    static final ContextKey<Boolean> CAN_BAN = ContextKey.of("canBan", Boolean.class);
    static final ContextKey<Boolean> CAN_MANAGE_VISITORS = ContextKey.of("canManageVisitors", Boolean.class);
    static final ContextKey<Boolean> ALLOW_VISITORS = ContextKey.of("allowVisitors", Boolean.class);
    static final ContextKey<String> DISPLAY_NAME = ContextKey.of("displayName", String.class);
    static final ContextKey<String> DESCRIPTION = ContextKey.of("description", String.class);

    static List<Biome> resolveConfiguredBiomes(@Nullable MenuSpec biomeMenu) {
        List<String> keys = biomeMenu != null ? biomeMenu.extraStringList("curated-biomes") : List.of();
        if (keys.isEmpty()) {
            return CURATED_BIOMES;
        }
        var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
        List<Biome> resolved = new ArrayList<>();
        for (String key : keys) {
            if (key == null || key.isBlank()) {
                continue;
            }
            NamespacedKey ns = NamespacedKey.fromString(key.trim().toLowerCase(Locale.ROOT));
            Biome b = ns != null ? reg.get(ns) : null;
            if (b != null) {
                resolved.add(b);
            }
        }
        return resolved.isEmpty() ? CURATED_BIOMES : resolved;
    }

    static Material resolveBiomeIcon(@Nullable MenuSpec biomeMenu, @Nullable Biome biome) {
        if (biome == null) {
            return Material.GRASS_BLOCK;
        }
        String key = biome.getKey().getKey();
        String upper = key.toUpperCase(Locale.ROOT);
        if (biomeMenu != null) {
            Map<String, String> configured = biomeMenu.extraStringMap("biome-icons");
            String raw = configured.getOrDefault(upper, configured.get(key));
            if (raw != null && !raw.isBlank()) {
                Material parsed = Material.matchMaterial(raw.trim());
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        return DEFAULT_BIOME_ICONS.getOrDefault(upper, Material.GRASS_BLOCK);
    }
}
