package com.aether.sky.addon.chat;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.PlayerOnly;
import com.aether.command.annotation.Sub;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.command.IslandCommandRegistry;
import com.aether.sky.api.island.Island;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Registers player {@code /<gm> chat [message]} and admin {@code /asky spy} subcommands via
 * {@code aether-command} v2 annotations.
 */
final class ChatCommands {

    private ChatCommands() {
    }

    static void registerAll(
            String ownerAddonId,
            AetherSkyProvider api,
            MessageBundle messages,
            TeamChatService chatService
    ) {
        IslandCommandRegistry cmdReg = api.commandRegistry();
        cmdReg.attachGameMode(null, ownerAddonId, new PlayerChatHandler(api, messages, chatService));
        cmdReg.attachAdmin(ownerAddonId, new AdminSpyHandler(messages, chatService));
    }

    public static final class PlayerChatHandler {
        private final AetherSkyProvider api;
        private final MessageBundle messages;
        private final TeamChatService chatService;

        PlayerChatHandler(AetherSkyProvider api, MessageBundle messages, TeamChatService chatService) {
            this.api = api;
            this.messages = messages;
            this.chatService = chatService;
        }

        @Sub(value = "chat [message...]", desc = "as_chat:chat.cmd-desc", category = "chat")
        @Perm(value = SkyPermissions.PLAYER_CHAT, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @PlayerOnly
        public void chat(Player p, GameModeAddon gm, @Arg(greedy = true, optional = true) @Nullable String message) {
            Optional<Island> isl = api.spatial().getIslandByMember(p.getUniqueId(), gm.gameModeId())
                    .or(() -> api.contextResolver().resolveForPlayer(p));
            if (isl.isEmpty()) {
                messages.send(p, "chat.no-island");
                return;
            }
            if (message == null || message.isBlank()) {
                boolean enabled = chatService.toggleTeamChat(p.getUniqueId());
                messages.send(p, enabled ? "chat.enabled" : "chat.disabled");
            } else {
                chatService.dispatchTeamMessage(p, isl.get(), message);
            }
        }
    }

    public static final class AdminSpyHandler {
        private final MessageBundle messages;
        private final TeamChatService chatService;

        AdminSpyHandler(MessageBundle messages, TeamChatService chatService) {
            this.messages = messages;
            this.chatService = chatService;
        }

        @Sub(value = "spy", desc = "as_chat:chat.admin-spy-desc", category = "chat")
        @Perm(SkyPermissions.ADMIN_SPY)
        @PlayerOnly
        public void spy(Player p) {
            boolean enabled = chatService.toggleSpy(p.getUniqueId());
            messages.send(p, enabled ? "chat.spy-enabled" : "chat.spy-disabled");
        }
    }
}
