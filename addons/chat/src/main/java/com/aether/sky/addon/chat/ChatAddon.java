package com.aether.sky.addon.chat;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;

/**
 * {@code AS-Chat} modular addon providing island team chat, coop inclusion,
 * admin team chat spy mode, and cross-node delivery over {@code ClusterSyncBus} custom channels.
 */
public final class ChatAddon extends AetherAddon {

    private ConfigHandle<ChatConfig> configHandle;
    private MessageBundle messages;
    private TeamChatService chatService;

    @Override
    public void onLoad(AddonContext ctx) {
        this.configHandle = ctx.configManager().load(ChatConfig.class, ctx.dataFolder().resolve("config.yml"));
        ctx.reportConfigDiagnostics(configHandle.lastDiagnostics());

        this.messages = MessageBundle.builder(ctx.configManager(), ctx.dataFolder().resolve("lang"))
                .defaultLocale(ctx.api().messages().defaultLocale())
                .parent(ctx.api().messages())
                .defaults(ctx.resources(), DirectoryConfig.DefaultSeedPolicy.FILL_MISSING,
                        "lang/en_US.yml", "lang/zh_CN.yml")
                .load();
    }

    @Override
    public void onEnable(AddonContext ctx) {
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_chat", messages));

        this.chatService = new TeamChatService(ctx.api().spatial(), messages, this::effectiveConfig);
        this.chatService.setContextResolver(ctx.api().contextResolver());
        this.chatService.setSyncBus(ctx.api().syncBus());

        ctx.registerListener(chatService);
        ctx.onCleanup(ctx.api().syncBus().subscribeCustom(TeamChatService.SYNC_CHANNEL, chatService::handleRemoteMessage));
        ctx.onCleanup(chatService::clearState);

        ChatCommands.registerAll(ctx.description().id(), ctx.api(), messages, chatService);
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
    }

    @Override
    public void onDisable() {
        if (chatService != null) {
            chatService.clearState();
        }
    }

    public ChatConfig effectiveConfig() {
        return configHandle != null ? configHandle.get() : ChatConfig.DEFAULTS;
    }
}
