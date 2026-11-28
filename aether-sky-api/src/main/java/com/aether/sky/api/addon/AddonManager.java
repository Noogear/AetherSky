package com.aether.sky.api.addon;

import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public interface AddonManager {

    Collection<AetherAddon> addons();

    Optional<AetherAddon> getAddon(String id);

    Optional<GameModeAddon> getGameMode(String gameModeId);

    Collection<GameModeAddon> gameModes();

    void registerExternal(Plugin ownerPlugin, AddonDescription description, AetherAddon addon);

    void reloadAll();

    default CompletableFuture<Void> reloadAllAsync() {
        reloadAll();
        return CompletableFuture.completedFuture(null);
    }

    default boolean reloadAddon(String addonId) {
        return false;
    }

    default CompletableFuture<Boolean> reloadAddonAsync(String addonId) {
        return CompletableFuture.completedFuture(reloadAddon(addonId));
    }

    default boolean unloadAddon(String addonId) {
        return false;
    }
}
