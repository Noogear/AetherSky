package com.aether.sky.core.permission;

import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateScope;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class PermissionTemplateImpl implements PermissionTemplate {

    private final UUID id;
    private volatile String key;
    private volatile String displayName;
    private final TemplateScope scope;
    private final TemplateSource source;
    private final @Nullable UUID ownerId;
    private volatile Map<NamespacedKey, TriState> entries;
    private volatile TriStateBitSet bitSet;

    public PermissionTemplateImpl(
            UUID id,
            String key,
            String displayName,
            TemplateScope scope,
            TemplateSource source,
            @Nullable UUID ownerId,
            Map<NamespacedKey, TriState> entries,
            PermissionRegistryImpl registry
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.key = Objects.requireNonNull(key, "key");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.source = Objects.requireNonNull(source, "source");
        this.ownerId = ownerId;
        updateEntries(entries, registry);
    }

    public void updateEntries(Map<NamespacedKey, TriState> nextEntries, PermissionRegistryImpl registry) {
        Map<NamespacedKey, TriState> copy = Collections.unmodifiableMap(new LinkedHashMap<>(nextEntries));
        TriStateBitSet bits = compileBitSet(copy, scope, registry);
        this.entries = copy;
        this.bitSet = bits;
    }

    public void setKey(String key) {
        this.key = Objects.requireNonNull(key, "key");
    }

    public void setDisplayName(String displayName) {
        this.displayName = Objects.requireNonNull(displayName, "displayName");
    }

    public static Map<NamespacedKey, TriState> decodeEntries(
            TriStateBitSet bits,
            TemplateScope scope,
            PermissionRegistryImpl registry
    ) {
        Map<NamespacedKey, TriState> out = new LinkedHashMap<>();
        if (scope == TemplateScope.SETTING) {
            for (var setting : registry.allSettings()) {
                TriState state = bits.get(registry.settingId(setting));
                if (state != TriState.INHERIT) {
                    out.put(setting.key(), state);
                }
            }
        } else {
            for (var perm : registry.allPermissions()) {
                TriState state = bits.get(registry.permissionId(perm));
                if (state != TriState.INHERIT) {
                    out.put(perm.key(), state);
                }
            }
        }
        return out;
    }

    public static TriStateBitSet compileBitSet(
            Map<NamespacedKey, TriState> map,
            TemplateScope scope,
            PermissionRegistryImpl registry
    ) {
        TriStateBitSet bits = TriStateBitSet.EMPTY;
        for (Map.Entry<NamespacedKey, TriState> entry : map.entrySet()) {
            TriState state = entry.getValue();
            if (state == null || state == TriState.INHERIT) {
                continue;
            }
            if (scope == TemplateScope.SETTING) {
                var settingOpt = registry.getSetting(entry.getKey());
                if (settingOpt.isPresent()) {
                    bits = bits.with(registry.settingId(settingOpt.get()), state);
                }
            } else {
                var permOpt = registry.getPermission(entry.getKey());
                if (permOpt.isPresent()) {
                    bits = bits.with(registry.permissionId(permOpt.get()), state);
                }
            }
        }
        return bits;
    }

    @Override
    public UUID id() {
        return id;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public String displayName() {
        return displayName;
    }

    @Override
    public TemplateScope scope() {
        return scope;
    }

    @Override
    public TemplateSource source() {
        return source;
    }

    @Override
    public @Nullable UUID ownerId() {
        return ownerId;
    }

    @Override
    public Map<NamespacedKey, TriState> entries() {
        return entries;
    }

    public TriStateBitSet bitSet() {
        return bitSet;
    }
}
