package com.aether.sky.addon.advancements;

import com.aether.advancement.AdvancementUiOpener;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.api.addon.AddonContext;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Classload-isolated optional {@code AS-UI} main panel entry for island advancements. */
final class AdvancementsUiIntegration {
    private AdvancementsUiIntegration() {}

    static void register(AddonContext ctx, String ownerId, MessageBundle messages) {
        var opt = ctx.api().services().find(MenuExtensionRegistry.class);
        if (opt.isEmpty()) return;
        ctx.onCleanup(opt.get().registerButton("main", PanelButton.of(
                "as_advancements:open",
                ownerId,
                120,
                session -> {
                    Player viewer = session.viewer();
                    var loc = viewer != null ? viewer.locale() : messages.defaultLocale();
                    return PanelIcon.builder(Material.NETHER_STAR)
                            .name(messages.render(loc, "ui.button-name"))
                            .addLore(messages.render(loc, "ui.button-lore"))
                            .build();
                },
                action -> {
                    Player viewer = action.viewer();
                    if (viewer == null) return;
                    action.runOnViewer(() -> {
                        var ui = AdvancementUiOpener.find(ctx.api().plugin());
                        if (ui == null) {
                            messages.send(viewer, "cmd.adv-unavailable");
                            return;
                        }
                        ui.openForOwner(viewer, ownerId);
                    });
                }
        )));
    }
}
