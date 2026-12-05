package com.aether.sky.addon.ui;

import org.bukkit.permissions.PermissionDefault;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.PlayerOnly;
import com.aether.command.annotation.Sub;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.extension.ServicePriority;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.UiMetaKeys;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.addon.ui.api.UiPreference;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.AetherAddon;
import com.aether.sky.api.ui.UiService;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code AS-UI} modular addon providing declarative inventory &amp; Paper Dialog UIs,
 * shared {@link UiMountService}, and dynamic {@link MenuExtensionRegistry}.
 */
public final class UiAddon extends AetherAddon {

    private AddonContext context;
    private ConfigHandle<UiConfig> configHandle;
    private MessageBundle messages;
    private SparrowUiService uiService;

    @Override
    public void onLoad(AddonContext ctx) {
        this.context = ctx;
        this.configHandle = ctx.configManager().load(UiConfig.class, ctx.dataFolder().resolve("config.yml"));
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
        ctx.onCleanup(ctx.api().messages().mountNamespace("as_ui", messages));

        this.uiService = new SparrowUiService(
                ctx.api().plugin(),
                ctx.api(),
                messages,
                ctx.dataFolder().resolve("menus"),
                ctx.configManager(),
                ctx.resources(),
                () -> configHandle != null ? configHandle.get() : UiConfig.DEFAULTS
        );

        ctx.registerService(UiService.class, uiService, ServicePriority.NORMAL);
        ctx.registerService(UiMountService.class, uiService.mountBridge, ServicePriority.NORMAL);
        ctx.registerService(MenuExtensionRegistry.class, uiService.mountBridge, ServicePriority.NORMAL);

        ctx.onCleanup(uiService::shutdown);

        registerCommands(ctx);
        registerPlaceholders(ctx);
    }

    @Override
    public void onReload() {
        if (configHandle != null) {
            configHandle.reload();
        }
        if (messages != null) {
            messages.reload();
        }
        if (uiService != null) {
            uiService.reload();
        }
    }

    @Override
    public void onDisable() {
        if (uiService != null) {
            uiService.shutdown();
        }
    }

    private void registerCommands(AddonContext ctx) {
        String id = ctx.description().id();
        ctx.commandRegistry().attachGameMode(null, id, new PlayerUiCommand());
        ctx.commandRegistry().attachAdmin(id, new AdminUiCommand());
    }

    public final class PlayerUiCommand {
        @Sub(value = "ui", desc = "as_ui:ui.cmd-desc", category = "preferences")
        @Perm(value = SkyPermissions.PLAYER_UI, def = PermissionDefault.FALSE, bundles = SkyPermissions.BUNDLE_PLAYER, hideWithoutPerm = false)
        @PlayerOnly
        public void setMode(Player player, UiPreference mode) {
            handlePlayerUiMode(player, mode);
        }
    }

    public final class AdminUiCommand {
        @Sub(value = "ui", desc = "as_ui:ui.admin-cmd-desc", category = "ui")
        @Perm(SkyPermissions.ADMIN_PLAYER)
        public void setAdminMode(
                CommandSender sender,
                @Arg(suggest = "online_players") String player,
                UiPreference mode
        ) {
            handleAdminSetUi(sender, player, mode);
        }
    }

    private void registerPlaceholders(AddonContext ctx) {
        ctx.registerPlaceholder("ui", (player, island, params) -> {
            if (player == null) {
                return "";
            }
            if ("mode".equalsIgnoreCase(params)) {
                return ctx.api().players().meta(player.getUniqueId())
                        .getOrDefault(UiMetaKeys.UI_PREFERENCE, UiPreference.AUTO).name();
            }
            return null;
        });
    }

    private void handlePlayerUiMode(Player player, UiPreference pref) {
        String modeKey = "ui.mode-label." + pref.name().toLowerCase(Locale.ROOT);
        Locale loc = uiService.locale(player);
        String label = messages.hasKey(loc, modeKey) ? messages.raw(loc, modeKey) : pref.name();
        context.api().players().meta(player.getUniqueId()).set(UiMetaKeys.UI_PREFERENCE, pref);
        messages.send(player, "ui.mode-updated", Placeholder.unparsed("mode", label));
    }

    private void handleAdminSetUi(CommandSender sender, String targetName, UiPreference pref) {
        Optional<UUID> pid = context.api().players().resolveUuid(targetName);
        if (pid.isEmpty()) {
            context.api().messages().send(sender, "admin.unknown-player", Placeholder.unparsed("player", targetName));
            return;
        }
        context.api().players().meta(pid.get()).set(UiMetaKeys.UI_PREFERENCE, pref);
        context.api().messages().send(sender, "admin.player-updated",
                Placeholder.unparsed("player", targetName),
                Placeholder.unparsed("field", "ui"),
                Placeholder.unparsed("value", pref.name()));
    }
}
