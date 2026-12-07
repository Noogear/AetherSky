package com.aether.sky.api.command;

import com.aether.command.AetherCommands;
import com.aether.command.RegistrationHandle;
import com.aether.command.dsl.CommandSpec;
import com.aether.command.help.HelpRenderer;
import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/** Declares the active game-mode player command root and attaches owner-scoped player or admin command groups. */
public interface IslandCommandRegistry {

    IslandCommandRegistry NOOP = new IslandCommandRegistry() {
        @Override
        public RegistrationHandle definePlayerRoot(
                GameModeAddon gameMode, @Nullable Object rootHandler, @Nullable String description,
                Collection<String> aliases
        ) {
            return RegistrationHandle.NOOP;
        }

        @Override
        public RegistrationHandle attachPlayer(
                @Nullable Predicate<GameModeAddon> filter, String ownerAddonId, Object subcommandGroup
        ) {
            return RegistrationHandle.NOOP;
        }

        @Override
        public RegistrationHandle attachPlayerSpec(@Nullable Predicate<GameModeAddon> filter, CommandSpec spec) {
            return RegistrationHandle.NOOP;
        }

        @Override
        public RegistrationHandle attachAdmin(String ownerAddonId, Object subcommandGroup) {
            return RegistrationHandle.NOOP;
        }

        @Override
        public RegistrationHandle attachAdminSpec(CommandSpec spec) {
            return RegistrationHandle.NOOP;
        }

        @Override
        public @Nullable AetherCommands commands() {
            return null;
        }

        @Override
        public HelpRenderer.HelpPage helpPage(
                @Nullable CommandSender viewer, int page, int pageSize, @Nullable String category
        ) {
            return new HelpRenderer.HelpPage(1, 1, 0, List.of());
        }

        @Override
        public int unregisterOwner(String ownerAddonId) {
            return 0;
        }
    };

    RegistrationHandle definePlayerRoot(
            GameModeAddon gameMode,
            @Nullable Object rootHandler,
            @Nullable String description,
            Collection<String> aliases
    );

    default RegistrationHandle attachPlayer(String ownerAddonId, Object subcommandGroup) {
        return attachPlayer(null, ownerAddonId, subcommandGroup);
    }

    RegistrationHandle attachPlayer(
            @Nullable Predicate<GameModeAddon> filter, String ownerAddonId, Object subcommandGroup
    );

    default RegistrationHandle attachPlayerSpec(CommandSpec spec) {
        return attachPlayerSpec(null, spec);
    }

    RegistrationHandle attachPlayerSpec(@Nullable Predicate<GameModeAddon> filter, CommandSpec spec);

    RegistrationHandle attachAdmin(String ownerAddonId, Object subcommandGroup);

    RegistrationHandle attachAdminSpec(CommandSpec spec);

    @Nullable AetherCommands commands();

    HelpRenderer.HelpPage helpPage(
            @Nullable CommandSender viewer, int page, int pageSize, @Nullable String category
    );

    int unregisterOwner(String ownerAddonId);
}
