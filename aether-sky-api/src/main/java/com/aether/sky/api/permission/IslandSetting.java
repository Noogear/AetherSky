package com.aether.sky.api.permission;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Set;

/**
 * Island-wide environment rule (non-player-specific) supporting optional parent-child inheritance.
 */
public record IslandSetting(
        NamespacedKey key,
        FlagGroup group,
        boolean defaultValue,
        Set<NamespacedKey> aliases,
        @Nullable IslandSetting parent
) {

    public IslandSetting(
            NamespacedKey key,
            FlagGroup group,
            boolean defaultValue,
            Set<NamespacedKey> aliases
    ) {
        this(key, group, defaultValue, aliases, null);
    }

    public IslandSetting {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(group, "group");
        aliases = aliases != null ? Set.copyOf(aliases) : Set.of();
    }

    public static IslandSetting of(
            NamespacedKey key,
            FlagGroup group,
            boolean defaultValue,
            NamespacedKey... aliases
    ) {
        return new IslandSetting(key, group, defaultValue, Set.of(aliases), null);
    }

    public static IslandSetting childOf(
            NamespacedKey key,
            FlagGroup group,
            IslandSetting parent,
            boolean defaultValue,
            NamespacedKey... aliases
    ) {
        Objects.requireNonNull(parent, "parent");
        return new IslandSetting(key, group, defaultValue, Set.of(aliases), parent);
    }
}
