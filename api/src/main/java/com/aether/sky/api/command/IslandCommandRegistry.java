package com.aether.sky.api.command;

import com.aether.command.AetherCommands;
import com.aether.sky.api.addon.GameModeAddon;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Extensible Brigadier command registry allowing {@link GameModeAddon}s to declare root command slots
 * and feature addons to attach subcommands to game-mode or admin command trees with automatic
 * permission-filtered paginated help generation and teardown handles.
 */
public interface IslandCommandRegistry {

    record SubcommandMeta(
            String literal,
            String usage,
            String descriptionKey,
            @Nullable String permission,
            String category,
            String ownerAddonId
    ) {
        public SubcommandMeta {
            Objects.requireNonNull(literal, "literal");
            usage = (usage == null || usage.isBlank()) ? literal : usage.trim();
            descriptionKey = descriptionKey != null ? descriptionKey.trim() : "";
            if (permission != null && permission.isBlank()) {
                permission = null;
            }
            category = (category == null || category.isBlank()) ? "general" : category.trim().toLowerCase(Locale.ROOT);
            ownerAddonId = (ownerAddonId == null || ownerAddonId.isBlank()) ? "core" : ownerAddonId.trim();
        }
    }

    record HelpPage(
            int page,
            int totalPages,
            int totalEntries,
            List<SubcommandMeta> entries
    ) {
        public HelpPage {
            entries = List.copyOf(entries);
        }
    }

    IslandCommandRegistry NOOP = new IslandCommandRegistry() {
        @Override
        public AutoCloseable defineGameModeRoot(
                GameModeAddon gameMode,
                Supplier<LiteralArgumentBuilder<CommandSourceStack>> baseBuilder,
                @Nullable String description,
                Collection<String> aliases
        ) {
            return () -> {
            };
        }

        @Override
        public AutoCloseable attachGameModeSubcommand(
                @Nullable Predicate<GameModeAddon> targetFilter,
                SubcommandMeta meta,
                Function<GameModeAddon, LiteralArgumentBuilder<CommandSourceStack>> branchFactory
        ) {
            return () -> {
            };
        }

        @Override
        public AutoCloseable attachAdminSubcommand(
                SubcommandMeta meta,
                Supplier<LiteralArgumentBuilder<CommandSourceStack>> branchFactory
        ) {
            return () -> {
            };
        }

        @Override
        public HelpPage helpPage(
                String gameModeId,
                @Nullable CommandSender viewer,
                int page,
                int pageSize,
                @Nullable String category
        ) {
            return new HelpPage(1, 1, 0, List.of());
        }

        @Override
        public int unregisterOwner(String ownerAddonId) {
            return 0;
        }
    };

    AutoCloseable defineGameModeRoot(
            GameModeAddon gameMode,
            Supplier<LiteralArgumentBuilder<CommandSourceStack>> baseBuilder,
            @Nullable String description,
            Collection<String> aliases
    );

    AutoCloseable attachGameModeSubcommand(
            @Nullable Predicate<GameModeAddon> targetFilter,
            SubcommandMeta meta,
            Function<GameModeAddon, LiteralArgumentBuilder<CommandSourceStack>> branchFactory
    );

    AutoCloseable attachAdminSubcommand(
            SubcommandMeta meta,
            Supplier<LiteralArgumentBuilder<CommandSourceStack>> branchFactory
    );

    /**
     * Attaches an {@code @Sub}-annotated command handler object to matching GameMode root slots
     * via {@link AetherCommands} v2. Handlers may inject {@link GameModeAddon} directly as a
     * parameter (resolved automatically from each slot's attributes).
     */
    default AutoCloseable attachGameModeAnnotated(
            @Nullable Predicate<GameModeAddon> targetFilter,
            String ownerAddonId,
            Object subcommandGroup
    ) {
        return () -> {
        };
    }

    /**
     * Attaches an {@code @Sub}-annotated command handler object to the core admin root slot.
     */
    default AutoCloseable attachAdminAnnotated(String ownerAddonId, Object subcommandGroup) {
        return () -> {
        };
    }

    /**
     * Returns the underlying {@link AetherCommands} v2 engine when available.
     */
    default @Nullable AetherCommands commands() {
        return null;
    }

    HelpPage helpPage(
            String gameModeId,
            @Nullable CommandSender viewer,
            int page,
            int pageSize,
            @Nullable String category
    );

    int unregisterOwner(String ownerAddonId);
}
