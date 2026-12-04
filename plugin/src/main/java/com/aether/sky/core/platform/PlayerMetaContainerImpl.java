package com.aether.sky.core.platform;

import com.aether.database.NamespacedMetaStore;
import com.aether.sky.api.player.PlayerMetaContainer;
import com.aether.sky.api.player.PlayerMetaKey;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory concurrent {@link PlayerMetaContainer} backed by AetherLib's {@link NamespacedMetaStore}.
 */
public final class PlayerMetaContainerImpl implements PlayerMetaContainer {

    private final UUID playerId;
    private final ConcurrentHashMap<String, String> entries = new ConcurrentHashMap<>();
    private final @Nullable NamespacedMetaStore store;

    public PlayerMetaContainerImpl(UUID playerId, @Nullable NamespacedMetaStore store) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.store = store;
    }

    public void hydrate(Map<String, String> initial) {
        entries.clear();
        if (initial != null) {
            entries.putAll(initial);
        }
    }

    @Override
    public <T> Optional<T> get(PlayerMetaKey<T> key) {
        Objects.requireNonNull(key, "key");
        String raw = entries.get(key.key().asString());
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(key.deserializer().apply(raw));
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    @Override
    public <T> void set(PlayerMetaKey<T> key, T value) {
        Objects.requireNonNull(key, "key");
        if (value == null) {
            remove(key);
            return;
        }
        String raw = key.serializer().apply(value);
        String k = key.key().asString();
        entries.put(k, raw);
        if (store != null) {
            store.queuePut(playerId.toString(), k, raw);
        }
    }

    @Override
    public void remove(PlayerMetaKey<?> key) {
        Objects.requireNonNull(key, "key");
        String k = key.key().asString();
        if (entries.remove(k) != null && store != null) {
            store.queueRemove(playerId.toString(), k);
        }
    }

    @Override
    public Set<NamespacedKey> keys() {
        return entries.keySet().stream()
                .map(NamespacedKey::fromString)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }
}
