package com.aether.sky.core.platform;

import com.aether.sky.api.island.IslandContextResolver;
import com.aether.sky.api.placeholder.PlaceholderRegistry;
import com.aether.sky.api.placeholder.SkyContextKeys;
import com.aether.text.placeholder.registry.AetherPlaceholderHub;
import com.aether.text.placeholder.registry.CompiledExpansion;
import com.aether.text.placeholder.registry.PlaceholderModuleBuilder;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class PlaceholderRegistryImpl implements PlaceholderRegistry {
    private final CompiledExpansion expansion;
    private final SkyContextKeys keys;

    public PlaceholderRegistryImpl(CompiledExpansion expansion, SkyContextKeys keys) {
        this.expansion = expansion;
        this.keys = keys;
    }

    public PlaceholderRegistryImpl(String version, IslandContextResolver resolver) {
        this(AetherPlaceholderHub.createLocal().register(resolver, "aethersky", "Aether", version, false),
                new SkyContextKeys(resolver, null, ignored -> Locale.US));
    }

    @Override public SkyContextKeys contextKeys() { return keys; }
    @Override public PlaceholderModuleBuilder module(String namespace, String owner) { return expansion.module(namespace, owner); }
    @Override public int unregisterAll(String owner) { return expansion.unregisterOwner(owner); }
    @Override public Set<String> namespaces() { return expansion.namespaces(); }
    @Override public String resolve(@Nullable OfflinePlayer player, String params) { return expansion.resolve(player, params); }
    @Override public String resolveRelational(Player viewer, Player target, String params) { return expansion.resolveRelational(viewer, target, params); }
    @Override public void invalidatePlayer(@Nullable UUID playerId, @Nullable String tag) { expansion.invalidatePlayer(playerId, tag); }
    @Override public void invalidateGlobal(@Nullable String tag) { expansion.invalidateTag(tag); }
    @Override public void invalidateIsland(UUID islandId, @Nullable String tag) { expansion.invalidateGroup(islandId, tag); }
}
