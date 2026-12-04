package com.aether.sky.addon.ui.api;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Un-relocated view of an active declarative menu session exposed to external addons.
 */
public interface UiSessionContext {

    Player viewer();

    @Nullable Island island();

    @Nullable GameModeAddon gameMode();

    @Nullable <T> T attr(String key, Class<T> type);

    @Nullable Object rawVar(String key);

    Component msg(String key, TagResolver... resolvers);
}
