package com.aether.sky.api.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * Paper Brigadier command registration bridge for core and addons.
 */
public interface CommandRegistrar {

    default void register(LiteralArgumentBuilder<CommandSourceStack> command, @Nullable String description) {
        register(command.build(), description, List.of());
    }

    default void register(
            LiteralArgumentBuilder<CommandSourceStack> command,
            @Nullable String description,
            Collection<String> aliases
    ) {
        register(command.build(), description, aliases);
    }

    void register(
            LiteralCommandNode<CommandSourceStack> command,
            @Nullable String description,
            Collection<String> aliases
    );
}
