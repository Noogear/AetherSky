package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;

import java.util.Collection;
import java.util.Optional;

/**
 * Dynamic registry assigning persistent dense integer IDs to permissions and settings for bitset evaluation.
 */
public interface PermissionRegistry {

    void registerGroup(FlagGroup group);

    int registerPermission(IslandPermission permission);

    int registerSetting(IslandSetting setting);

    /**
     * Removes an addon-registered permission from active lookups while retaining persistent bitset ID assignments.
     */
    default boolean unregisterPermission(NamespacedKey key) {
        return false;
    }

    /**
     * Removes an addon-registered setting from active lookups while retaining persistent bitset ID assignments.
     */
    default boolean unregisterSetting(NamespacedKey key) {
        return false;
    }

    Optional<FlagGroup> getGroup(NamespacedKey id);

    Optional<IslandPermission> getPermission(NamespacedKey key);

    Optional<IslandPermission> getPermission(String rawKey);

    Optional<IslandSetting> getSetting(NamespacedKey key);

    Optional<IslandSetting> getSetting(String rawKey);

    Collection<FlagGroup> allGroups();

    Collection<IslandPermission> allPermissions();

    Collection<IslandSetting> allSettings();

    int permissionId(IslandPermission permission);

    int settingId(IslandSetting setting);

    long revision();
}
