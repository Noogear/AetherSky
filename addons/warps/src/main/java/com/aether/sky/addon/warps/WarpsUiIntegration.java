package com.aether.sky.addon.warps;

import com.aether.config.paper.MessageBundle;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.api.permission.SkyPermissions;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.AddonContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.permission.BuiltInPermissions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Classload-isolated optional {@code AS-UI} integration mounting the pinned {@code @ext:as_warps:main}
 * button onto the main island control panel and declarative {@code warps} / {@code public-warps} menus.
 */
final class WarpsUiIntegration {

    private WarpsUiIntegration() {
    }

    static void register(AddonContext ctx, MessageBundle messages, WarpService warps) {
        var uiOpt = ctx.api().services().find(UiMountService.class);
        if (uiOpt.isEmpty()) {
            return;
        }
        UiMountService ui = uiOpt.get();

        ctx.api().services().find(MenuExtensionRegistry.class).ifPresent(ext ->
                ctx.onCleanup(ext.registerButton("main", PanelButton.of(
                        "as_warps:main",
                        ctx.description().id(),
                        100,
                        session -> {
                            Player viewer = session.viewer();
                            Island isl = session.island();
                            int count = isl != null ? warps.listWarps(isl.id()).size() : 0;
                            Locale loc = viewer != null ? viewer.locale() : messages.defaultLocale();
                            return PanelIcon.builder(Material.ENDER_PEARL)
                                    .name(messages.render(loc, "warps.ui-main-btn"))
                                    .addLore(messages.render(loc, "warps.ui-main-lore-count",
                                            Placeholder.unparsed("count", String.valueOf(count))))
                                    .addLore(messages.render(loc, "warps.ui-main-lore-actions"))
                                    .build();
                        },
                        ac -> {
                            Player viewer = ac.viewer();
                            Island isl = ac.island();
                            if (viewer == null || isl == null) {
                                return;
                            }
                            ac.openMenu(
                                    "warps",
                                    islandAttrs(isl, ac.gameMode()),
                                    Map.of("can_manage", canManage(viewer, isl))
                            );
                        }
                )))
        );

        ctx.onCleanup(ui.registerDataSource("warps:island", (viewer, session) -> {
            Island isl = session.island();
            if (isl == null) {
                return List.of();
            }
            boolean canManage = viewer != null && canManage(viewer, isl);
            Locale loc = viewer != null ? viewer.locale() : messages.defaultLocale();
            List<WarpRecord> records = warps.listWarps(isl.id());
            List<UiEntry> entries = new ArrayList<>(records.size());
            for (WarpRecord r : records) {
                Component badge = messages.render(loc,
                        r.isPublic() ? "warps.ui-public-badge" : "warps.ui-private-badge");
                Component manageLore = canManage
                        ? messages.render(loc, "warps.ui-lore-manage")
                        : Component.empty();
                entries.add(UiEntry.builder()
                        .attr("warpName", r.name())
                        .attr("warpIslandId", r.islandId())
                        .var("warp", r.name())
                        .var("world", r.worldName())
                        .var("x", coord(r.x()))
                        .var("y", coord(r.y()))
                        .var("z", coord(r.z()))
                        .componentVar("warp.badge", badge)
                        .componentVar("warp.manage_lore", manageLore)
                        .build());
            }
            return entries;
        }));

        ctx.onCleanup(ui.registerDataSource("warps:public", (viewer, session) -> {
            List<WarpRecord> records = warps.listPublicWarps();
            List<UiEntry> entries = new ArrayList<>(records.size());
            for (WarpRecord r : records) {
                UUID ownerId = ctx.api().spatial().getIslandById(r.islandId())
                        .map(Island::owner)
                        .orElse(null);
                String resolvedOwner = ownerId != null ? ctx.api().players().resolveName(ownerId) : null;
                String ownerName = resolvedOwner != null && !resolvedOwner.isBlank() ? resolvedOwner : "?";
                UiEntry.Builder b = UiEntry.builder()
                        .attr("warpName", r.name())
                        .attr("warpIslandId", r.islandId())
                        .var("warp", r.name())
                        .var("owner", ownerName)
                        .var("world", r.worldName())
                        .var("x", coord(r.x()))
                        .var("y", coord(r.y()))
                        .var("z", coord(r.z()));
                if (ownerId != null && Bukkit.getServer() != null) {
                    b.skullOwner(Bukkit.getOfflinePlayer(ownerId));
                }
                entries.add(b.build());
            }
            return entries;
        }));

        ctx.onCleanup(ui.registerAction("warps:open", ac -> {
            Player viewer = ac.viewer();
            Island isl = ac.island();
            if (viewer == null || isl == null || !canUse(viewer, messages)) return;
            ac.openMenu(
                    "warps",
                    islandAttrs(isl, ac.gameMode()),
                    Map.of("can_manage", canManage(viewer, isl))
            );
        }));

        ctx.onCleanup(ui.registerAction("warps:open-public", ac -> {
            if (ac.viewer() != null && canUse(ac.viewer(), messages)) {
                ac.openMenu("public-warps", islandAttrs(ac.island(), ac.gameMode()), Map.of());
            }
        }));

        ctx.onCleanup(ui.registerAction("warps:back-main", UiActionContext::reopenMainPanel));

        ctx.onCleanup(ui.registerAction("warps:teleport", ac -> {
            Player viewer = ac.viewer();
            if (viewer == null || !canUse(viewer, messages)) return;
            String warpName = ac.attr("warpName", String.class);
            UUID targetIslId = ac.attr("warpIslandId", UUID.class);
            if (targetIslId == null && ac.island() != null) {
                targetIslId = ac.island().id();
            }
            if (warpName == null || targetIslId == null) {
                return;
            }
            Optional<WarpRecord> opt = warps.getWarp(targetIslId, warpName);
            if (opt.isEmpty()) {
                messages.send(viewer, "warps.not-found", Placeholder.unparsed("warp", warpName));
                return;
            }
            WarpRecord warp = opt.get();
            ac.close();
            messages.send(viewer, "warps.teleporting", Placeholder.unparsed("warp", warp.name()));
            warps.teleportToWarp(viewer, warp);
        }));

        ctx.onCleanup(ui.registerAction("warps:toggle-public", ac -> {
            Player viewer = ac.viewer();
            Island isl = ac.island();
            if (viewer == null || isl == null) {
                return;
            }
            if (!canManage(viewer, isl) || !viewer.hasPermission(SkyPermissions.PERK_WARP_PUBLIC)) {
                messages.send(viewer, "warps.no-permission");
                return;
            }
            String warpName = ac.attr("warpName", String.class);
            if (warpName == null) {
                return;
            }
            Optional<WarpRecord> opt = warps.getWarp(isl.id(), warpName);
            if (opt.isEmpty()) {
                return;
            }
            WarpRecord cur = opt.get();
            GameModeAddon gm = ac.gameMode();
            warps.setPublic(isl.id(), cur.name(), !cur.isPublic()).thenAccept(ok ->
                    ac.runOnViewer(() -> {
                        if (!ok && !cur.isPublic()) {
                            messages.send(viewer, "warps.public-disabled");
                        }
                        openWarpsMenu(ctx.api(), viewer, isl, gm);
                    }));
        }));

        ctx.onCleanup(ui.registerAction("warps:delete", ac -> {
            Player viewer = ac.viewer();
            Island isl = ac.island();
            if (viewer == null || isl == null) {
                return;
            }
            if (!canManage(viewer, isl)) {
                messages.send(viewer, "warps.no-permission");
                return;
            }
            String warpName = ac.attr("warpName", String.class);
            if (warpName == null) {
                return;
            }
            Locale loc = viewer.locale();
            ac.openConfirm("warps:delete-confirmed",
                    messages.render(loc, "warps.ui-confirm-delete-title"),
                    messages.render(loc, "warps.ui-confirm-delete-body", Placeholder.unparsed("warp", warpName)),
                    true);
        }));

        ctx.onCleanup(ui.registerAction("warps:delete-confirmed", ac -> {
            Player viewer = ac.viewer();
            Island island = ac.island();
            String warp = ac.attr("warpName", String.class);
            if (viewer == null || island == null || warp == null || !canManage(viewer, island)) return;
            warps.deleteWarp(island.id(), warp).thenRun(() ->
                    ac.runOnViewer(() -> openWarpsMenu(ctx.api(), viewer, island, ac.gameMode())));
        }));

        ctx.onCleanup(ui.registerAction("warps:create", ac -> {
            Player viewer = ac.viewer();
            Island isl = ac.island();
            if (viewer == null || isl == null) {
                return;
            }
            if (!canManage(viewer, isl)) {
                messages.send(viewer, "warps.no-permission");
                return;
            }
            Locale loc = viewer.locale();
            GameModeAddon gm = ac.gameMode();
            ui.openTextInput(
                    viewer,
                    messages.render(loc, "warps.ui-create-title"),
                    messages.render(loc, "warps.ui-create-prompt"),
                    "",
                    raw -> {
                        String trimmed = raw != null ? raw.trim() : "";
                        if (trimmed.isEmpty() || !canManage(viewer, isl)) {
                            return;
                        }
                        warps.setWarp(isl, viewer, trimmed, viewer.getLocation(), false).thenAccept(outcome ->
                                ac.runOnViewer(() -> {
                                    switch (outcome.status()) {
                                        case SUCCESS -> messages.send(viewer, "warps.set",
                                                Placeholder.unparsed("warp",
                                                        outcome.warp() != null ? outcome.warp().name() : trimmed));
                                        case OUT_OF_BOUNDS -> messages.send(viewer, "warps.out-of-bounds");
                                        case PUBLIC_DISABLED -> messages.send(viewer, "warps.public-disabled");
                                        case MAX_WARPS_REACHED -> messages.send(viewer, "warps.max-warps",
                                                Placeholder.unparsed("max", outcome.detail() != null ? outcome.detail() : "?"));
                                        case ECONOMY_UNAVAILABLE -> messages.send(viewer, "error.economy-unavailable");
                                        case BANK_NO_PERMISSION -> messages.send(viewer, "error.bank-no-permission");
                                        case INSUFFICIENT_FUNDS -> messages.send(viewer, "warps.insufficient-funds",
                                                Placeholder.unparsed("cost", outcome.detail() != null ? outcome.detail() : "?"));
                                        case CANCELLED, ERROR -> messages.send(viewer, "warps.failed",
                                                Placeholder.unparsed("error", outcome.detail() != null ? outcome.detail() : "cancelled"));
                                    }
                                    openWarpsMenu(ctx.api(), viewer, isl, gm);
                                }));
                    }
            );
        }));
        ctx.onCleanup(ui.mountMenus(
                ctx.description().id(),
                ctx.dataFolder().resolve("menus"),
                ctx.configManager(),
                ctx.resources(),
                List.of("menus/warps.yml", "menus/public-warps.yml"),
                messages
        ));
    }

    static boolean openWarpsMenu(AetherSkyProvider api, Player p, Island isl, GameModeAddon gm) {
        if (!p.hasPermission(SkyPermissions.PLAYER_WARP_USE)) return false;
        boolean canManage = canManage(p, isl);
        return api.services().find(UiMountService.class)
                .map(ui -> ui.openMenu("warps", p, islandAttrs(isl, gm), Map.of("can_manage", canManage)))
                .orElse(false);
    }

    private static Map<String, Object> islandAttrs(Island isl, GameModeAddon gm) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        if (isl != null) {
            attrs.put("island", isl);
        }
        if (gm != null) {
            attrs.put("gameMode", gm);
        }
        return attrs;
    }

    private static boolean canManage(Player p, Island isl) {
        return p.hasPermission(SkyPermissions.PLAYER_WARP_MANAGE) && (isl.owner().equals(p.getUniqueId())
                || p.hasPermission(WarpService.ADMIN_BYPASS)
                || isl.permissions().hasPermission(p.getUniqueId(), BuiltInPermissions.MANAGE_SETTINGS));
    }

    private static boolean canUse(Player player, MessageBundle messages) {
        if (player.hasPermission(SkyPermissions.PLAYER_WARP_USE)) return true;
        messages.sendArgs(player, "error.server-no-permission", "permission", SkyPermissions.PLAYER_WARP_USE);
        return false;
    }

    private static String coord(double val) {
        return String.valueOf((int) Math.floor(val));
    }
}
