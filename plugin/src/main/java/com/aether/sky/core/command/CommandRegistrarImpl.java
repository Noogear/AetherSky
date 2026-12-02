package com.aether.sky.core.command;

import com.aether.command.AetherCommandRegistrar;
import com.aether.sky.api.command.CommandRegistrar;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * {@link CommandRegistrar} adapter backed by AetherLib's {@link AetherCommandRegistrar}.
 */
public final class CommandRegistrarImpl implements CommandRegistrar {

    private final AetherCommandRegistrar delegate = new AetherCommandRegistrar();

    public void attachToLifecycle(Plugin plugin) {
        delegate.attachToLifecycle(plugin);
    }

    @Override
    public void register(
            LiteralCommandNode<CommandSourceStack> command,
            @Nullable String description,
            Collection<String> aliases
    ) {
        delegate.register(command, description, aliases);
    }

    public List<AetherCommandRegistrar.RegisteredCommand> registered() {
        return delegate.registered();
    }
}
