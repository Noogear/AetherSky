package com.aether.sky.api.island;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

/**
 * Per-island player-configurable default policy for temporary {@link IslandCoop} grants.
 * Any {@code null} field in a patch leaves that setting unchanged or inherits the server default.
 */
public record IslandCoopPolicy(
        @Nullable String defaultTemplateKey,
        @Nullable Integer defaultDurationMinutes,
        @Nullable Boolean revokeOnOwnerOffline,
        @Nullable Boolean revokeOnAllMembersOffline,
        @Nullable Boolean revokeOnCoopOffline
) {

    public static final IslandMetaKey<String> KEY_DEFAULT_TEMPLATE =
            IslandMetaKey.ofString(new NamespacedKey("aethersky", "coop_default_template"));
    public static final IslandMetaKey<Integer> KEY_DEFAULT_DURATION_MINUTES =
            IslandMetaKey.ofInt(new NamespacedKey("aethersky", "coop_default_duration_minutes"));
    public static final IslandMetaKey<Boolean> KEY_REVOKE_OWNER_OFFLINE =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "coop_revoke_owner_offline"));
    public static final IslandMetaKey<Boolean> KEY_REVOKE_ALL_MEMBERS_OFFLINE =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "coop_revoke_all_members_offline"));
    public static final IslandMetaKey<Boolean> KEY_REVOKE_COOP_OFFLINE =
            IslandMetaKey.ofBoolean(new NamespacedKey("aethersky", "coop_revoke_coop_offline"));

    public static final IslandCoopPolicy EMPTY = new IslandCoopPolicy(null, null, null, null, null);
}
