package com.aether.sky.api.addon;

import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.Optional;

public interface AddonManager {

    Collection<AetherAddon> addons();

    Optional<AetherAddon> getAddon(String id);

    Optional<GameModeAddon> getGameMode(String gameModeId);

    Collection<GameModeAddon> gameModes();

    void registerExternal(Plugin ownerPlugin, AddonDescription description, AetherAddon addon);

    void reloadAll();
}
