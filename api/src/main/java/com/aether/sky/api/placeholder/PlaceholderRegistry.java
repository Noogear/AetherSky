package com.aether.sky.api.placeholder;

import com.aether.sky.api.island.Island;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Core modular placeholder registry supporting built-in {@code %aethersky_*%} tokens,
 * explicit multi-gamemode prefixes ({@code %aethersky_gm_<mode>_<var>%}), relational placeholders
 * ({@code %rel_aethersky_*%}), and addon-contributed namespaced placeholders.
 */
public interface PlaceholderRegistry {

    @FunctionalInterface
    interface PlaceholderResolver {
        @Nullable String resolve(@Nullable OfflinePlayer player, @Nullable Island resolvedIsland, String subKey);
    }

    @FunctionalInterface
    interface RelationalPlaceholderResolver {
        @Nullable String resolve(Player viewer, Player target, @Nullable Island targetIsland, String subKey);
    }

    PlaceholderRegistry NOOP = new PlaceholderRegistry() {
        @Override
        public AutoCloseable register(String namespace, String ownerAddonId, PlaceholderResolver resolver) {
            return () -> {
            };
        }

        @Override
        public AutoCloseable registerRelational(String namespace, String ownerAddonId, RelationalPlaceholderResolver resolver) {
            return () -> {
            };
        }

        @Override
        public int unregisterAll(String ownerAddonId) {
            return 0;
        }

        @Override
        public @Nullable String resolve(@Nullable OfflinePlayer player, String params) {
            return null;
        }

        @Override
        public @Nullable String resolveRelational(Player viewer, Player target, String params) {
            return null;
        }

        @Override
        public void registerDocs(Collection<String> docs) {
        }

        @Override
        public Set<String> namespaces() {
            return Set.of();
        }
    };

    AutoCloseable register(String namespace, String ownerAddonId, PlaceholderResolver resolver);

    default AutoCloseable registerRelational(String namespace, String ownerAddonId, RelationalPlaceholderResolver resolver) {
        return () -> {
        };
    }

    int unregisterAll(String ownerAddonId);

    @Nullable String resolve(@Nullable OfflinePlayer player, String params);

    default @Nullable String resolveRelational(Player viewer, Player target, String params) {
        return null;
    }

    default void registerDocs(Collection<String> docs) {
    }

    /** Event-driven cache invalidation for a single player's namespace placeholders. */
    default void invalidatePlayer(@Nullable UUID playerId, @Nullable String namespace) {
    }

    /** Event-driven cache invalidation across all players for a namespace. */
    default void invalidateGlobal(@Nullable String namespace) {
    }

    /** Event-driven cache invalidation for relational placeholders involving {@code playerId}. */
    default void invalidateRelational(@Nullable UUID playerId) {
    }

    Set<String> namespaces();
}
