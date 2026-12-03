package com.aether.sky.api.ui;

import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Unified UI service backed by Sparrow-UI chest menus and Paper 1.21.8+ native Dialogs.
 */
public interface UiService {

    UiService NOOP = new UiService() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public boolean isDialogSupported() {
            return false;
        }

        @Override
        public void openMainPanel(Player player, Island island, GameModeAddon gameMode) {
        }

        @Override
        public void openCreateMenu(Player player, GameModeAddon gameMode) {
        }

        @Override
        public void openMembersMenu(Player player, Island island) {
        }

        @Override
        public void openPermissionsMenu(Player player, Island island, @Nullable UUID roleId) {
        }

        @Override
        public void openSettingsMenu(Player player, Island island) {
        }

        @Override
        public void openWarpsMenu(Player player, @Nullable Island island) {
        }

        @Override
        public void openBorderMenu(Player player, Island island) {
        }

        @Override
        public void openBiomeMenu(Player player, Island island) {
        }

        @Override
        public void openBansMenu(Player player, Island island) {
        }

        @Override
        public void openVisitorsMenu(Player player, Island island) {
        }

        @Override
        public void openConfirm(Player player, Component title, Component body, Runnable onConfirm) {
        }

        @Override
        public void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit) {
        }
    };

    boolean isAvailable();

    boolean isDialogSupported();

    void openMainPanel(Player player, Island island, GameModeAddon gameMode);

    void openCreateMenu(Player player, GameModeAddon gameMode);

    default void openResetMenu(Player player, Island island, GameModeAddon gameMode) {
        String cmd = gameMode != null ? gameMode.primaryCommand() : "is";
        player.performCommand(cmd + " reset");
    }

    void openMembersMenu(Player player, Island island);

    void openPermissionsMenu(Player player, Island island, @Nullable UUID roleId);

    void openSettingsMenu(Player player, Island island);

    void openWarpsMenu(Player player, @Nullable Island island);

    void openBorderMenu(Player player, Island island);

    void openBiomeMenu(Player player, Island island);

    void openBansMenu(Player player, Island island);

    void openVisitorsMenu(Player player, Island island);

    void openConfirm(Player player, Component title, Component body, Runnable onConfirm);

    void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit);

    default void openCoopsMenu(Player player, Island island) {
    }

    default void openTemplatesMenu(Player player, Island island) {
    }

    /**
     * Opens the protection radius adjustment menu. Falls back to the {@code /is radius} status command.
     */
    default void openRadiusMenu(Player player, Island island) {
        player.performCommand("is radius");
    }

    /**
     * Opens the island homes management menu. Falls back to {@code /is homes}.
     */
    default void openHomesMenu(Player player, Island island) {
        player.performCommand("is homes");
    }

    default void reload() {
    }
}
