package com.aether.sky.api.placeholder;

import com.aether.text.placeholder.registry.AetherPlaceholderHub;
import com.aether.text.placeholder.registry.PlaceholderModuleBuilder;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;

public interface PlaceholderRegistry {
    PlaceholderRegistry NOOP = new PlaceholderRegistry() {
        private final SkyContextKeys keys = new SkyContextKeys(null, null, ignored -> java.util.Locale.US);
        @Override public SkyContextKeys contextKeys() { return keys; }
        @Override public PlaceholderModuleBuilder module(String namespace, String owner) {
            return AetherPlaceholderHub.createLocal().register(this, "aethersky", "", "", false).module(namespace, owner);
        }
    };

    PlaceholderModuleBuilder module(String namespace, String owner);
    SkyContextKeys contextKeys();

    default int unregisterAll(String owner) { return 0; }
    default @Nullable String resolve(@Nullable OfflinePlayer player, String params) { return null; }
    default @Nullable String resolveRelational(Player viewer, Player target, String params) { return null; }
    default void invalidatePlayer(@Nullable UUID playerId, @Nullable String tag) { }
    default void invalidateGlobal(@Nullable String tag) { }
    default void invalidateIsland(UUID islandId, @Nullable String tag) { }
    default Set<String> namespaces() { return Set.of(); }
}
