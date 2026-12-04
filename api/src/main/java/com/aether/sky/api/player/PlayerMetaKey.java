package com.aether.sky.api.player;

import org.bukkit.NamespacedKey;

import java.util.Objects;
import java.util.function.Function;

/**
 * Type-safe namespaced key for storing addon-owned extension preferences and counters on a player.
 */
public record PlayerMetaKey<T>(
        NamespacedKey key,
        Class<T> type,
        Function<T, String> serializer,
        Function<String, T> deserializer
) {
    public PlayerMetaKey {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(serializer, "serializer");
        Objects.requireNonNull(deserializer, "deserializer");
    }

    public static PlayerMetaKey<String> ofString(NamespacedKey key) {
        return new PlayerMetaKey<>(key, String.class, Function.identity(), Function.identity());
    }

    public static PlayerMetaKey<Integer> ofInt(NamespacedKey key) {
        return new PlayerMetaKey<>(key, Integer.class, String::valueOf, Integer::parseInt);
    }

    public static PlayerMetaKey<Long> ofLong(NamespacedKey key) {
        return new PlayerMetaKey<>(key, Long.class, String::valueOf, Long::parseLong);
    }

    public static PlayerMetaKey<Double> ofDouble(NamespacedKey key) {
        return new PlayerMetaKey<>(key, Double.class, String::valueOf, Double::parseDouble);
    }

    public static PlayerMetaKey<Boolean> ofBoolean(NamespacedKey key) {
        return new PlayerMetaKey<>(key, Boolean.class, String::valueOf, Boolean::parseBoolean);
    }
}
