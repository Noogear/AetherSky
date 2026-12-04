package com.aether.sky.addon.ui;

import com.aether.gui.menu.ContextKey;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.TriState;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Shared typed {@link ContextKey} contracts for {@code AS-UI}.
 */
final class SkyMenuKeys {

    private SkyMenuKeys() {
    }

    static final ContextKey<Player> VIEWER = ContextKey.of("viewer", Player.class);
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
    static final ContextKey<String> HOME_NAME = ContextKey.of("homeName", String.class);
    static final ContextKey<Boolean> HOME_IS_DEFAULT = ContextKey.of("homeIsDefault", Boolean.class);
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
    static final ContextKey<Boolean> CAN_BAN = ContextKey.of("canBan", Boolean.class);
    static final ContextKey<Boolean> CAN_MANAGE_VISITORS = ContextKey.of("canManageVisitors", Boolean.class);
    static final ContextKey<Boolean> ALLOW_VISITORS = ContextKey.of("allowVisitors", Boolean.class);
    static final ContextKey<String> DISPLAY_NAME = ContextKey.of("displayName", String.class);
    static final ContextKey<String> DESCRIPTION = ContextKey.of("description", String.class);
}
