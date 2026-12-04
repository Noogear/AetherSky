package com.aether.sky.api.player;

import org.bukkit.NamespacedKey;

import java.util.Optional;
import java.util.Set;

/**
 * Concurrent key-value metadata container attached to a player UUID for addon-owned preferences and state.
 */
public interface PlayerMetaContainer {

    PlayerMetaContainer EMPTY = new PlayerMetaContainer() {
        @Override
        public <T> Optional<T> get(PlayerMetaKey<T> key) {
            return Optional.empty();
        }

        @Override
        public <T> void set(PlayerMetaKey<T> key, T value) {
        }

        @Override
        public void remove(PlayerMetaKey<?> key) {
        }

        @Override
        public Set<NamespacedKey> keys() {
            return Set.of();
        }
    };

    <T> Optional<T> get(PlayerMetaKey<T> key);

    default <T> T getOrDefault(PlayerMetaKey<T> key, T fallback) {
        return get(key).orElse(fallback);
    }

    <T> void set(PlayerMetaKey<T> key, T value);

    void remove(PlayerMetaKey<?> key);

    Set<NamespacedKey> keys();
}
