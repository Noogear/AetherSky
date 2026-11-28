package com.aether.sky.api.island;

import org.bukkit.NamespacedKey;

import java.util.Objects;
import java.util.function.Function;

/**
 * Type-safe namespaced key for storing addon-owned extension state on an {@link Island}.
 */
public record IslandMetaKey<T>(
        NamespacedKey key,
        Class<T> type,
        Function<T, String> serializer,
        Function<String, T> deserializer
) {

    public IslandMetaKey {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(serializer, "serializer");
        Objects.requireNonNull(deserializer, "deserializer");
    }

    public static IslandMetaKey<String> ofString(NamespacedKey key) {
        return new IslandMetaKey<>(key, String.class, Function.identity(), Function.identity());
    }

    public static IslandMetaKey<Integer> ofInt(NamespacedKey key) {
        return new IslandMetaKey<>(key, Integer.class, String::valueOf, Integer::parseInt);
    }

    public static IslandMetaKey<Long> ofLong(NamespacedKey key) {
        return new IslandMetaKey<>(key, Long.class, String::valueOf, Long::parseLong);
    }

    public static IslandMetaKey<Double> ofDouble(NamespacedKey key) {
        return new IslandMetaKey<>(key, Double.class, String::valueOf, Double::parseDouble);
    }

    public static IslandMetaKey<Boolean> ofBoolean(NamespacedKey key) {
        return new IslandMetaKey<>(key, Boolean.class, String::valueOf, Boolean::parseBoolean);
    }
}
