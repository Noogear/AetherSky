package com.aether.sky.api.island;

import org.bukkit.NamespacedKey;

import java.util.Optional;
import java.util.Set;

/**
 * Concurrent key-value metadata store attached to an {@link Island} for addon extension data.
 */
public interface IslandMetaContainer {

    <T> Optional<T> get(IslandMetaKey<T> key);

    <T> void set(IslandMetaKey<T> key, T value);

    void remove(IslandMetaKey<?> key);

    Set<NamespacedKey> keys();
}
