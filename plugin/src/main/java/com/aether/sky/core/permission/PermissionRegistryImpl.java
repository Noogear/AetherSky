package com.aether.sky.core.permission;

import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionRegistry;
import org.bukkit.NamespacedKey;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe permission and setting registry mapping {@link NamespacedKey}s to dense persistent integers.
 */
public final class PermissionRegistryImpl implements PermissionRegistry {

    public enum Kind {
        PERMISSION,
        SETTING
    }

    public record RegistryEntry(int id, Kind kind, String key) {
    }

    private final Map<NamespacedKey, FlagGroup> groups = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, IslandPermission> permissions = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, IslandPermission> permissionAliases = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, Integer> permissionIds = new ConcurrentHashMap<>();

    private final Map<NamespacedKey, IslandSetting> settings = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, IslandSetting> settingAliases = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, Integer> settingIds = new ConcurrentHashMap<>();

    private final AtomicInteger nextPermissionId = new AtomicInteger(0);
    private final AtomicInteger nextSettingId = new AtomicInteger(0);
    private final AtomicLong revision = new AtomicLong(0L);

    private volatile java.util.function.Consumer<RegistryEntry> persistenceHook;

    public PermissionRegistryImpl() {
        for (FlagGroup group : BuiltInFlagGroups.all()) {
            registerGroup(group);
        }
        for (IslandPermission perm : BuiltInPermissions.all()) {
            registerPermission(perm);
        }
        for (IslandSetting setting : BuiltInSettings.all()) {
            registerSetting(setting);
        }
    }

    public void loadPersistedIds(Collection<RegistryEntry> entries) {
        for (RegistryEntry entry : entries) {
            NamespacedKey key = NamespacedKey.fromString(entry.key());
            if (key == null) {
                continue;
            }
            if (entry.kind() == Kind.PERMISSION) {
                permissionIds.putIfAbsent(key, entry.id());
                nextPermissionId.accumulateAndGet(entry.id() + 1, Math::max);
            } else {
                settingIds.putIfAbsent(key, entry.id());
                nextSettingId.accumulateAndGet(entry.id() + 1, Math::max);
            }
        }
        // Reconcile any newly built-in keys that weren't persisted yet
        for (IslandPermission perm : permissions.values()) {
            permissionIds.computeIfAbsent(perm.key(), k -> nextPermissionId.getAndIncrement());
        }
        for (IslandSetting setting : settings.values()) {
            settingIds.computeIfAbsent(setting.key(), k -> nextSettingId.getAndIncrement());
        }
        revision.incrementAndGet();
    }

    public void setPersistenceHook(java.util.function.Consumer<RegistryEntry> persistenceHook) {
        this.persistenceHook = persistenceHook;
    }

    @Override
    public void registerGroup(FlagGroup group) {
        groups.put(group.id(), group);
        revision.incrementAndGet();
    }

    @Override
    public int registerPermission(IslandPermission permission) {
        groups.putIfAbsent(permission.group().id(), permission.group());
        permissions.put(permission.key(), permission);
        for (NamespacedKey alias : permission.aliases()) {
            permissionAliases.put(alias, permission);
        }
        Integer existing = permissionIds.get(permission.key());
        if (existing != null) {
            revision.incrementAndGet();
            return existing;
        }
        int assigned = permissionIds.computeIfAbsent(permission.key(), k -> {
            int id = nextPermissionId.getAndIncrement();
            var hook = persistenceHook;
            if (hook != null) {
                hook.accept(new RegistryEntry(id, Kind.PERMISSION, k.asString()));
            }
            return id;
        });
        revision.incrementAndGet();
        return assigned;
    }

    @Override
    public int registerSetting(IslandSetting setting) {
        groups.putIfAbsent(setting.group().id(), setting.group());
        settings.put(setting.key(), setting);
        for (NamespacedKey alias : setting.aliases()) {
            settingAliases.put(alias, setting);
        }
        Integer existing = settingIds.get(setting.key());
        if (existing != null) {
            revision.incrementAndGet();
            return existing;
        }
        int assigned = settingIds.computeIfAbsent(setting.key(), k -> {
            int id = nextSettingId.getAndIncrement();
            var hook = persistenceHook;
            if (hook != null) {
                hook.accept(new RegistryEntry(id, Kind.SETTING, k.asString()));
            }
            return id;
        });
        revision.incrementAndGet();
        return assigned;
    }

    @Override
    public boolean unregisterPermission(NamespacedKey key) {
        if (key == null) {
            return false;
        }
        IslandPermission removed = permissions.remove(key);
        if (removed == null) {
            return false;
        }
        for (NamespacedKey alias : removed.aliases()) {
            permissionAliases.remove(alias, removed);
        }
        revision.incrementAndGet();
        return true;
    }

    @Override
    public boolean unregisterSetting(NamespacedKey key) {
        if (key == null) {
            return false;
        }
        IslandSetting removed = settings.remove(key);
        if (removed == null) {
            return false;
        }
        for (NamespacedKey alias : removed.aliases()) {
            settingAliases.remove(alias, removed);
        }
        revision.incrementAndGet();
        return true;
    }

    @Override
    public Optional<FlagGroup> getGroup(NamespacedKey id) {
        return Optional.ofNullable(groups.get(id));
    }

    @Override
    public Optional<IslandPermission> getPermission(NamespacedKey key) {
        IslandPermission perm = permissions.get(key);
        return Optional.ofNullable(perm != null ? perm : permissionAliases.get(key));
    }

    @Override
    public Optional<IslandPermission> getPermission(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawKey.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "aethersky:" + normalized;
        }
        NamespacedKey nk = NamespacedKey.fromString(normalized);
        return nk != null ? getPermission(nk) : Optional.empty();
    }

    @Override
    public Optional<IslandSetting> getSetting(NamespacedKey key) {
        IslandSetting setting = settings.get(key);
        return Optional.ofNullable(setting != null ? setting : settingAliases.get(key));
    }

    @Override
    public Optional<IslandSetting> getSetting(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawKey.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "aethersky:" + normalized;
        }
        NamespacedKey nk = NamespacedKey.fromString(normalized);
        return nk != null ? getSetting(nk) : Optional.empty();
    }

    @Override
    public Collection<FlagGroup> allGroups() {
        return groups.values().stream()
                .sorted(Comparator.comparingInt(FlagGroup::order))
                .toList();
    }

    @Override
    public Collection<IslandPermission> allPermissions() {
        return Collections.unmodifiableCollection(permissions.values());
    }

    @Override
    public Collection<IslandSetting> allSettings() {
        return Collections.unmodifiableCollection(settings.values());
    }

    @Override
    public int permissionId(IslandPermission permission) {
        Integer id = permissionIds.get(permission.key());
        return id != null ? id : registerPermission(permission);
    }

    @Override
    public int settingId(IslandSetting setting) {
        Integer id = settingIds.get(setting.key());
        return id != null ? id : registerSetting(setting);
    }

    @Override
    public long revision() {
        return revision.get();
    }

    public Collection<RegistryEntry> snapshotEntries() {
        java.util.List<RegistryEntry> out = new java.util.ArrayList<>(permissionIds.size() + settingIds.size());
        permissionIds.forEach((k, id) -> out.add(new RegistryEntry(id, Kind.PERMISSION, k.asString())));
        settingIds.forEach((k, id) -> out.add(new RegistryEntry(id, Kind.SETTING, k.asString())));
        return out;
    }
}
