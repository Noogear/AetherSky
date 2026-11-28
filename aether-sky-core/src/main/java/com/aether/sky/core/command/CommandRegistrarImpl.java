package com.aether.sky.core.command;

import com.aether.sky.api.command.CommandRegistrar;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Collects Brigadier command trees from core and addons and registers them via Paper's {@link LifecycleEvents#COMMANDS}.
 */
public final class CommandRegistrarImpl implements CommandRegistrar {

    public record RegisteredCommand(
            LiteralCommandNode<CommandSourceStack> node,
            @Nullable String description,
            Collection<String> aliases
    ) {
    }

    private final List<RegisteredCommand> registered = new CopyOnWriteArrayList<>();

    public void attachToLifecycle(Plugin plugin) {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var commands = event.registrar();
            for (RegisteredCommand cmd : registered) {
                commands.register(cmd.node(), cmd.description(), cmd.aliases());
            }
        });
    }

    @Override
    public void register(
            LiteralCommandNode<CommandSourceStack> command,
            @Nullable String description,
            Collection<String> aliases
    ) {
        registered.add(new RegisteredCommand(command, description, aliases != null ? List.copyOf(aliases) : List.of()));
    }

    public List<RegisteredCommand> registered() {
        return List.copyOf(registered);
    }
}
