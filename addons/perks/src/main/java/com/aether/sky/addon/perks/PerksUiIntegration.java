package com.aether.sky.addon.perks;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.island.Island;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Classload-isolated optional {@code AS-UI} integration mounting the pinned {@code @ext:as_perks:fly} button
 * onto the main island control panel.
 */
final class PerksUiIntegration {

    private PerksUiIntegration() {
    }

    static void register(AddonContext ctx, MessageBundle messages, PerksListener listener) {
        var opt = ctx.api().services().find(MenuExtensionRegistry.class);
        if (opt.isEmpty()) {
            return;
        }
        MenuExtensionRegistry extReg = opt.get();
        ctx.onCleanup(extReg.registerButton("main", PanelButton.of(
                "as_perks:fly",
                ctx.description().id(),
                100,
                session -> {
                    Player viewer = session.viewer();
                    Island isl = session.island();
                    boolean flyEnabled = viewer != null
                            && ctx.api().players().meta(viewer.getUniqueId()).getOrDefault(PerksFlags.FLY_ENABLED, false);
                    boolean allowed = viewer != null && listener.canFlyOnIsland(viewer, isl);
                    String statusKey = !allowed
                            ? "perks.ui-fly-locked"
                            : (flyEnabled ? "perks.ui-fly-on" : "perks.ui-fly-off");
                    var loc = viewer != null ? viewer.locale() : messages.defaultLocale();
                    return PanelIcon.builder(Material.FEATHER)
                            .name(messages.render(loc, "perks.ui-fly-name"))
                            .addLore(messages.render(loc, statusKey))
                            .glow(allowed && flyEnabled)
                            .build();
                },
                ac -> {
                    Player viewer = ac.viewer();
                    Island isl = ac.island();
                    if (viewer == null || isl == null) {
                        return;
                    }
                    if (!listener.canFlyOnIsland(viewer, isl)) {
                        messages.send(viewer, "perks.fly-no-permission");
                        return;
                    }
                    var meta = ctx.api().players().meta(viewer.getUniqueId());
                    boolean next = !meta.getOrDefault(PerksFlags.FLY_ENABLED, false);
                    meta.set(PerksFlags.FLY_ENABLED, next);
                    ac.runOnViewer(() -> {
                        listener.syncPlayerFlyNow(viewer);
                        messages.send(viewer, next ? "perks.fly-enabled" : "perks.fly-disabled");
                        ac.reopenMainPanel();
                    });
                }
        )));
    }
}
