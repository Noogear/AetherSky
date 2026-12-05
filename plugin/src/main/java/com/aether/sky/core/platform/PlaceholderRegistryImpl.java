package com.aether.sky.core.platform;

import com.aether.hook.placeholder.ModularPlaceholderBridge;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core {@link PlaceholderRegistry} backed by AetherLib's {@link ModularPlaceholderBridge}
 * and {@link IslandContextResolver}, supporting {@code gm_<mode>_<var>} prefixes and
 * owner-tracked addon namespace teardown.
 */
public final class PlaceholderRegistryImpl implements PlaceholderRegistry {

    private record Entry(
            String namespace,
            String ownerAddonId,
            @Nullable PlaceholderResolver resolver,
            AutoCloseable bridgeHandle
    ) {
    }

    private final ModularPlaceholderBridge bridge;
    private final IslandContextResolver contextResolver;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Entry> relationalEntries = new ConcurrentHashMap<>();
    private volatile @Nullable PlaceholderResolver rootResolverDelegate;
    private volatile boolean hasMultiSegmentEntry;

    public PlaceholderRegistryImpl(String version, IslandContextResolver contextResolver) {
        this.bridge = new ModularPlaceholderBridge("aethersky", "AetherSky", version != null ? version : "1.0.0");
        this.contextResolver = Objects.requireNonNull(contextResolver, "contextResolver");
        this.bridge.registerNamespace("gm", (player, subKey) -> {
            if (subKey == null || subKey.isBlank()) {
                return null;
            }
            int sep = subKey.indexOf('_');
            if (sep <= 0 || sep >= subKey.length() - 1) {
                return null;
            }
            String explicitMode = subKey.substring(0, sep);
            String rest = subKey.substring(sep + 1);
            return resolveWithExplicitMode(player, explicitMode, rest);
        });
    }

    public ModularPlaceholderBridge bridge() {
        return bridge;
    }

    public void setRootFallback(@Nullable PlaceholderResolver rootResolver) {
        this.rootResolverDelegate = rootResolver;
        if (rootResolver == null) {
            bridge.setRootResolver(null);
            return;
        }
        bridge.setRootResolver((player, params) -> {
            Island isl = resolveIsland(player, null);
            return rootResolver.resolve(player, isl, params);
        });
    }

    public void setRootRelationalFallback(@Nullable RelationalPlaceholderResolver rootRelationalResolver) {
        if (rootRelationalResolver == null) {
            bridge.setRootRelationalResolver(null);
            return;
        }
        bridge.setRootRelationalResolver((viewer, target, params) -> {
            Island isl = resolveIsland(target, null);
            return rootRelationalResolver.resolve(viewer, target, isl, params);
        });
    }

    @Override
    public AutoCloseable registerRelational(String namespace, String ownerAddonId, RelationalPlaceholderResolver resolver) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(resolver, "resolver");
        String norm = namespace.trim().toLowerCase(Locale.ROOT);
        String owner = (ownerAddonId == null || ownerAddonId.isBlank()) ? "core" : ownerAddonId.trim();
        AutoCloseable bridgeHandle = bridge.registerRelationalNamespace(norm, (viewer, target, subKey) -> {
            Island isl = resolveIsland(target, null);
            return resolver.resolve(viewer, target, isl, subKey);
        });
        Entry entry = new Entry(norm, owner, null, bridgeHandle);
        relationalEntries.put(norm, entry);
        return () -> {
            if (relationalEntries.remove(norm, entry)) {
                closeQuietly(bridgeHandle);
            }
        };
    }

    @Override
    public @Nullable String resolveRelational(Player viewer, Player target, String params) {
        if (viewer == null || target == null || params == null || params.isBlank()) {
            return null;
        }
        return bridge.resolveRelational(viewer, target, params.trim().toLowerCase(Locale.ROOT));
    }

    @Override
    public void registerDocs(Collection<String> docs) {
        bridge.registerPlaceholderDocs(docs);
    }

    @Override
    public void invalidatePlayer(@Nullable UUID playerId, @Nullable String namespace) {
        bridge.invalidatePlayer(playerId, namespace);
    }

    @Override
    public void invalidateGlobal(@Nullable String namespace) {
        bridge.invalidateGlobal(namespace);
    }

    @Override
    public void invalidateRelational(@Nullable UUID playerId) {
        bridge.invalidateRelational(playerId);
    }

    @Override
    public AutoCloseable register(String namespace, String ownerAddonId, PlaceholderResolver resolver) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(resolver, "resolver");
        String norm = namespace.trim().toLowerCase(Locale.ROOT);
        if ("gm".equals(norm)) {
            throw new IllegalArgumentException("Placeholder namespace 'gm' is reserved for explicit game-mode routing");
        }
        String owner = (ownerAddonId == null || ownerAddonId.isBlank()) ? "core" : ownerAddonId.trim();
        AutoCloseable bridgeHandle = bridge.registerNamespace(norm, (player, subKey) -> {
            Island isl = resolveIsland(player, null);
            return resolver.resolve(player, isl, subKey);
        });
        Entry entry = new Entry(norm, owner, resolver, bridgeHandle);
        entries.put(norm, entry);
        recomputeMultiSegmentEntry();
        return () -> {
            if (entries.remove(norm, entry)) {
                recomputeMultiSegmentEntry();
                closeQuietly(bridgeHandle);
            }
        };
    }

    @Override
    public int unregisterAll(String ownerAddonId) {
        if (ownerAddonId == null || ownerAddonId.isBlank()) {
            return 0;
        }
        int removed = 0;
        for (Entry entry : java.util.List.copyOf(entries.values())) {
            if (ownerAddonId.equals(entry.ownerAddonId()) && entries.remove(entry.namespace(), entry)) {
                closeQuietly(entry.bridgeHandle());
                removed++;
            }
        }
        if (removed > 0) {
            recomputeMultiSegmentEntry();
        }
        for (Entry entry : java.util.List.copyOf(relationalEntries.values())) {
            if (ownerAddonId.equals(entry.ownerAddonId()) && relationalEntries.remove(entry.namespace(), entry)) {
                closeQuietly(entry.bridgeHandle());
                removed++;
            }
        }
        return removed;
    }

    @Override
    public @Nullable String resolve(@Nullable OfflinePlayer player, String params) {
        if (params == null || params.isBlank()) {
            return null;
        }
        return bridge.resolve(player, params);
    }

    private @Nullable String resolveWithExplicitMode(
            @Nullable OfflinePlayer player,
            String explicitMode,
            String rest
    ) {
        // Dispatch directly to the target resolver with the explicit mode's Island context
        // without re-entering bridge.resolve(...), so gm_<mode>_<var> stays isolated in its own cache slot.
        Island explicitIsland = resolveIsland(player, explicitMode);
        Entry matched = matchEntry(rest);
        if (matched != null && matched.resolver() != null) {
            String ns = matched.namespace();
            String subKey = rest.length() == ns.length() ? "" : rest.substring(ns.length() + 1);
            String resolved = matched.resolver().resolve(player, explicitIsland, subKey);
            if (resolved != null) {
                return resolved;
            }
        }
        PlaceholderResolver root = this.rootResolverDelegate;
        return root != null ? root.resolve(player, explicitIsland, rest) : null;
    }

    private @Nullable Entry matchEntry(String norm) {
        if (entries.isEmpty()) {
            return null;
        }
        if (!hasMultiSegmentEntry) {
            int sep = norm.indexOf('_');
            String prefix = sep > 0 ? norm.substring(0, sep) : norm;
            return entries.get(prefix);
        }
        Entry exact = entries.get(norm);
        if (exact != null) {
            return exact;
        }
        int idx = norm.lastIndexOf('_');
        while (idx > 0) {
            Entry candidate = entries.get(norm.substring(0, idx));
            if (candidate != null) {
                return candidate;
            }
            idx = norm.lastIndexOf('_', idx - 1);
        }
        return null;
    }

    private void recomputeMultiSegmentEntry() {
        boolean multi = false;
        for (String ns : entries.keySet()) {
            if (ns.indexOf('_') >= 0) {
                multi = true;
                break;
            }
        }
        this.hasMultiSegmentEntry = multi;
    }

    private @Nullable Island resolveIsland(@Nullable OfflinePlayer player, @Nullable String explicitMode) {
        if (player == null) {
            return null;
        }
        Player online = player.getPlayer();
        if (online != null) {
            return contextResolver.resolveForPlayer(online, explicitMode).orElse(null);
        }
        return contextResolver.resolveForOffline(player.getUniqueId(), explicitMode).orElse(null);
    }

    @Override
    public Set<String> namespaces() {
        return Set.copyOf(entries.keySet());
    }

    private static void closeQuietly(AutoCloseable c) {
        try {
            c.close();
        } catch (Exception ignored) {
        }
    }
}
