package com.aether.sky.core.command;

import com.aether.command.AetherCommands;
import com.aether.sky.api.command.CommandRegistrar;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * {@link CommandRegistrar} adapter backed by {@code aether-command} v2's {@link AetherCommands}.
 */
public final class CommandRegistrarImpl implements CommandRegistrar {

    private final AetherCommands delegate = AetherCommands.create(null);

    public void attachToLifecycle(Plugin plugin) {
        delegate.attachToLifecycle(plugin);
    }

    @Override
    public void register(
            LiteralCommandNode<CommandSourceStack> command,
            @Nullable String description,
            Collection<String> aliases
    ) {
        delegate.registerRawNode("core", command, description, aliases);
    }

    public List<AetherCommands.RawCommandRegistration> registered() {
        return delegate.rawRegistrations();
    }
}
