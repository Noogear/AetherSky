package com.aether.sky.core.permission;

import com.aether.registry.RegistrationHandle;
import com.aether.registry.TypeRegistry;
import com.aether.sky.api.permission.BuiltInFlagGroups;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.FlagGroup;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionRegistry;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe {@link TypeRegistry}-backed permission and setting registry mapping
 * {@link NamespacedKey}s (and aliases) to dense persistent integers.
 */
public final class PermissionRegistryImpl implements PermissionRegistry {

    public enum Kind {
        PERMISSION,
        SETTING
    }

    public record RegistryEntry(int id, Kind kind, String key) {
    }

    private final TypeRegistry<FlagGroup> groups = new TypeRegistry<>();
    private final Map<NamespacedKey, RegistrationHandle> groupHandles = new ConcurrentHashMap<>();

    private final TypeRegistry<IslandPermission> permissions = new TypeRegistry<>();
    private final Map<NamespacedKey, RegistrationHandle> permissionHandles = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, Integer> permissionIds = new ConcurrentHashMap<>();

    private final TypeRegistry<IslandSetting> settings = new TypeRegistry<>();
    private final Map<NamespacedKey, RegistrationHandle> settingHandles = new ConcurrentHashMap<>();
    private final Map<NamespacedKey, Integer> settingIds = new ConcurrentHashMap<>();

    private final Object mutationLock = new Object();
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

    public TypeRegistry<FlagGroup> groupRegistry() {
        return groups;
    }

    public TypeRegistry<IslandPermission> permissionRegistry() {
        return permissions;
    }

    public TypeRegistry<IslandSetting> settingRegistry() {
        return settings;
    }

    public int unregisterOwner(@Nullable String namespace) {
        if (namespace == null || namespace.isBlank()) {
            return 0;
        }
        String norm = namespace.trim().toLowerCase(Locale.ROOT);
        int removed;
        synchronized (mutationLock) {
            removed = groups.unregisterOwner(norm)
                    + permissions.unregisterOwner(norm)
                    + settings.unregisterOwner(norm);
            groupHandles.keySet().removeIf(k -> k.namespace().equalsIgnoreCase(norm));
            permissionHandles.keySet().removeIf(k -> k.namespace().equalsIgnoreCase(norm));
            settingHandles.keySet().removeIf(k -> k.namespace().equalsIgnoreCase(norm));
        }
        if (removed > 0) {
            revision.incrementAndGet();
        }
        return removed;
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
        synchronized (mutationLock) {
            RegistrationHandle prev = groupHandles.remove(group.id());
            if (prev != null) {
                prev.close();
            }
            RegistrationHandle handle = groups.register(
                    group.id().asString(), group, group.id().namespace(), TypeRegistry.DEFAULT_PRIORITY, List.of());
            groupHandles.put(group.id(), handle);
        }
        revision.incrementAndGet();
    }

    private void ensureGroupPresent(FlagGroup group) {
        if (!groupHandles.containsKey(group.id())) {
            RegistrationHandle handle = groups.register(
                    group.id().asString(), group, group.id().namespace(), TypeRegistry.DEFAULT_PRIORITY, List.of());
            groupHandles.put(group.id(), handle);
        }
    }

    @Override
    public int registerPermission(IslandPermission permission) {
        List<String> aliasKeys = permission.aliases().stream().map(NamespacedKey::asString).toList();
        synchronized (mutationLock) {
            ensureGroupPresent(permission.group());
            RegistrationHandle prev = permissionHandles.remove(permission.key());
            if (prev != null) {
                prev.close();
            }
            RegistrationHandle handle = permissions.register(
                    permission.key().asString(), permission, permission.key().namespace(),
                    TypeRegistry.DEFAULT_PRIORITY, aliasKeys);
            permissionHandles.put(permission.key(), handle);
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
        List<String> aliasKeys = setting.aliases().stream().map(NamespacedKey::asString).toList();
        synchronized (mutationLock) {
            ensureGroupPresent(setting.group());
            RegistrationHandle prev = settingHandles.remove(setting.key());
            if (prev != null) {
                prev.close();
            }
            RegistrationHandle handle = settings.register(
                    setting.key().asString(), setting, setting.key().namespace(),
                    TypeRegistry.DEFAULT_PRIORITY, aliasKeys);
            settingHandles.put(setting.key(), handle);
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
        RegistrationHandle removed;
        synchronized (mutationLock) {
            removed = permissionHandles.remove(key);
            if (removed != null) {
                removed.close();
            }
        }
        if (removed == null) {
            return false;
        }
        revision.incrementAndGet();
        return true;
    }

    @Override
    public boolean unregisterSetting(NamespacedKey key) {
        if (key == null) {
            return false;
        }
        RegistrationHandle removed;
        synchronized (mutationLock) {
            removed = settingHandles.remove(key);
            if (removed != null) {
                removed.close();
            }
        }
        if (removed == null) {
            return false;
        }
        revision.incrementAndGet();
        return true;
    }

    @Override
    public Optional<FlagGroup> getGroup(NamespacedKey id) {
        return id == null ? Optional.empty() : groups.find(id.asString());
    }

    @Override
    public Optional<IslandPermission> getPermission(NamespacedKey key) {
        return key == null ? Optional.empty() : permissions.find(key.asString());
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
        return key == null ? Optional.empty() : settings.find(key.asString());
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
        return permissions.values();
    }

    @Override
    public Collection<IslandSetting> allSettings() {
        return settings.values();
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
