package com.aether.sky.addon.blueprints;

import com.aether.sky.api.permission.SkyPermissions;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import org.bukkit.Material;

/**
 * Optional {@code AS-UI} integration isolated from {@link BlueprintsAddon} classloading so
 * {@code AS-Blueprints} still operates cleanly when {@code AS-UI} is absent.
 */
final class BlueprintUiIntegration {

    private BlueprintUiIntegration() {
    }

    static void register(AddonContext ctx, MessageBundle messages) {
        ctx.api().services().find(MenuExtensionRegistry.class).ifPresent(ext -> {
            HandleHolder.registerManageButton(ctx, ext, messages);
        });
    }

    private static final class HandleHolder {
        private static void registerManageButton(AddonContext ctx, MenuExtensionRegistry ext, MessageBundle messages) {
            AutoCloseable handle = ext.registerButton(
                    "main",
                    new PanelButton(
                            "as_blueprints:admin_manage",
                            ctx.description().id(),
                            5,
                            "perm:" + SkyPermissions.ADMIN_BLUEPRINT,
                            session -> PanelIcon.builder(Material.CARTOGRAPHY_TABLE)
                                    .name(messages.render(session.viewer() != null ? session.viewer().locale() : java.util.Locale.US, "blueprint.ui-manage-btn"))
                                    .addLore(messages.render(session.viewer() != null ? session.viewer().locale() : java.util.Locale.US, "blueprint.ui-manage-lore"))
                                    .build(),
                            actionCtx -> {
                                GameModeAddon gm = actionCtx.gameMode();
                                if (gm != null && gm.supportsBlueprints()) {
                                    actionCtx.close();
                                    gm.openBlueprintManager(actionCtx.viewer());
                                }
                            },
                            (player, session) -> player != null
                                    && player.hasPermission(SkyPermissions.ADMIN_BLUEPRINT)
                                    && session.gameMode() != null
                                    && session.gameMode().supportsBlueprints()
                    )
            );
            ctx.onCleanup(handle);
        }
    }
}
