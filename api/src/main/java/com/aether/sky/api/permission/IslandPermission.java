package com.aether.sky.api.permission;

import com.aether.registry.SchemaDescriptor;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Set;

/**
 * Player action permission evaluated per island in {@link IslandPermissionView},
 * supporting optional parent-child hierarchical inheritance.
 */
public record IslandPermission(
        NamespacedKey key,
        FlagGroup group,
        boolean defaultGuest,
        boolean defaultMember,
        Set<NamespacedKey> aliases,
        @Nullable IslandPermission parent
) implements SchemaDescriptor.Described {

    public IslandPermission(
            NamespacedKey key,
            FlagGroup group,
            boolean defaultGuest,
            boolean defaultMember,
            Set<NamespacedKey> aliases
    ) {
        this(key, group, defaultGuest, defaultMember, aliases, null);
    }

    public IslandPermission {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(group, "group");
        aliases = aliases != null ? Set.copyOf(aliases) : Set.of();
    }

    public static IslandPermission of(
            NamespacedKey key,
            FlagGroup group,
            boolean defaultGuest,
            boolean defaultMember,
            NamespacedKey... aliases
    ) {
        return new IslandPermission(key, group, defaultGuest, defaultMember, Set.of(aliases), null);
    }

    public static IslandPermission childOf(
            NamespacedKey key,
            FlagGroup group,
            IslandPermission parent,
            boolean defaultGuest,
            boolean defaultMember,
            NamespacedKey... aliases
    ) {
        Objects.requireNonNull(parent, "parent");
        return new IslandPermission(key, group, defaultGuest, defaultMember, Set.of(aliases), parent);
    }

    @Override
    public SchemaDescriptor schema() {
        var builder = SchemaDescriptor.builder(key.asString())
                .aliases(aliases.stream().map(NamespacedKey::asString).toList())
                .category("sky_permission")
                .owner(key.namespace())
                .meta("group", group.id().asString())
                .meta("defaultGuest", defaultGuest)
                .meta("defaultMember", defaultMember);
        if (parent != null) {
            builder.meta("parent", parent.key().asString());
        }
        return builder.build();
    }
}
