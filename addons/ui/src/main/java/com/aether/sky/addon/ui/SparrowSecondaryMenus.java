package com.aether.sky.addon.ui;

import com.aether.gui.menu.MenuSession;
import com.aether.sky.addon.ui.api.UiMetaKeys;
import com.aether.sky.addon.ui.api.UiPreference;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Secondary island management menu openers and radius preview helper for {@link SparrowUiService}.
 */
final class SparrowSecondaryMenus {

    private final SparrowUiService ui;

    SparrowSecondaryMenus(SparrowUiService ui) {
        this.ui = ui;
    }

    void openSettingsMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        MenuSession session = MenuSession.builder()
                .contextTag("settings")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .build();
        ui.menuHost.open("settings", player, session);
    }

    void openBorderMenu(Player player, Island island) {
        String activeColor = ui.effectiveBorderColor(player).name();
        int curRadius = island.geometry().protectionRadius();
        int maxRadius = island.geometry().maxRadius();
        MenuSession session = MenuSession.builder()
                .contextTag("border")
                .attr(SkyMenuKeys.ISLAND, island)
                .var("border.color", activeColor)
                .var("radius", curRadius)
                .var("max_radius", maxRadius)
                .var("diameter", curRadius * 2 + 1)
                .build();
        ui.menuHost.open("border", player, session);
    }

    void openRadiusMenu(Player player, Island island) {
        RadiusBounds bounds = ui.provider.geometry().radiusBounds(island);
        int current = island.geometry().protectionRadius();
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_BORDER);

        MenuSession.Builder sb = MenuSession.builder()
                .contextTag("radius")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.RADIUS_BOUNDS, bounds)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .var("radius", current)
                .var("diameter", current * 2 + 1)
                .var("min", bounds.min())
                .var("initial", bounds.initial())
                .var("max", bounds.max())
                .var("remaining", Math.max(0, bounds.max() - current))
                .componentVar("edit_hint", ui.msg(player, canEdit ? "ui.lore-click-toggle" : "ui.lore-read-only"));

        List<ActionHintRegistry.ActionHint> unitHints = ui.provider.actionHints().collect(
                new ActionHintRegistry.ActionContext(
                        ActionHintRegistry.EXPAND_RADIUS, player, island, ui.resolveGameMode(island),
                        Map.of("currentRadius", current, "targetRadius", bounds.clamp(current + 1), "delta", 1)
                )
        );
        String unitCostLabel = "";
        boolean hasUnitCost = false;
        for (ActionHintRegistry.ActionHint h : unitHints) {
            if (h.formattedCost() != null && !h.formattedCost().isBlank()) {
                unitCostLabel = h.formattedCost();
                hasUnitCost = true;
                break;
            }
            if (h.monetaryCost() != null && h.monetaryCost() > 0.0) {
                unitCostLabel = ui.formatMoney(h.monetaryCost());
                hasUnitCost = true;
                break;
            }
        }
        sb.var("cost", unitCostLabel).var("radius.has_unit_cost", hasUnitCost);

        putRadiusStepVars(sb, player, island, "sub16", bounds.clamp(current - 16), canEdit);
        putRadiusStepVars(sb, player, island, "sub5", bounds.clamp(current - 5), canEdit);
        putRadiusStepVars(sb, player, island, "sub1", bounds.clamp(current - 1), canEdit);
        putRadiusStepVars(sb, player, island, "add1", bounds.clamp(current + 1), canEdit);
        putRadiusStepVars(sb, player, island, "add5", bounds.clamp(current + 5), canEdit);
        putRadiusStepVars(sb, player, island, "add16", bounds.clamp(current + 16), canEdit);
        putRadiusStepVars(sb, player, island, "max", bounds.max(), canEdit);

        ui.menuHost.open("radius", player, sb.build());
    }

    private void putRadiusStepVars(
            MenuSession.Builder sb,
            Player viewer,
            Island island,
            String key,
            int target,
            boolean canEdit
    ) {
        int current = island.geometry().protectionRadius();
        boolean unchanged = target == current;
        String formattedCost = "";
        if (!unchanged && target > current) {
            List<ActionHintRegistry.ActionHint> hints = ui.provider.actionHints().collect(
                    new ActionHintRegistry.ActionContext(
                            ActionHintRegistry.EXPAND_RADIUS, viewer, island, ui.resolveGameMode(island),
                            Map.of("currentRadius", current, "targetRadius", target, "delta", target - current)
                    )
            );
            for (ActionHintRegistry.ActionHint h : hints) {
                if (h.formattedCost() != null && !h.formattedCost().isBlank()) {
                    formattedCost = h.formattedCost();
                    break;
                }
                if (h.monetaryCost() != null && h.monetaryCost() > 0.0) {
                    formattedCost = ui.formatMoney(h.monetaryCost());
                    break;
                }
            }
        }
        sb.var("step." + key + ".target", target)
                .var("step." + key + ".diameter", target * 2 + 1)
                .var("step." + key + ".unchanged", unchanged);
        if (!formattedCost.isEmpty()) {
            String costLine = ui.messages.raw(ui.locale(viewer), "ui.radius-cost-lore")
                    .replace("<cost>", formattedCost);
            sb.loreVar("step." + key + ".cost_lore", List.of(costLine));
        } else {
            sb.loreVar("step." + key + ".cost_lore", List.of());
        }
        sb.loreVar("step." + key + ".edit_lore", !canEdit ? List.of("<lang:ui.lore-read-only>") : List.of());
    }

    void applyRadiusFromUi(Player player, Island island, RadiusBounds bounds, int target) {
        if (!bounds.contains(target)) {
            ui.messages.send(player, "ui.radius-out-of-range",
                    Placeholder.unparsed("min", String.valueOf(bounds.min())),
                    Placeholder.unparsed("max", String.valueOf(bounds.max())));
            return;
        }
        ui.provider.geometry().setProtectionRadius(island, target, player.getUniqueId()).whenComplete((v, err) -> {
            if (err != null) {
                ui.runOnPlayer(player, () -> ui.sendAsyncError(player, err));
                return;
            }
            ui.runOnPlayer(player, () -> {
                int applied = island.geometry().protectionRadius();
                ui.messages.send(player, "ui.radius-updated",
                        Placeholder.unparsed("radius", String.valueOf(applied)),
                        Placeholder.unparsed("max", String.valueOf(bounds.max())),
                        Placeholder.unparsed("diameter", String.valueOf(applied * 2 + 1)));
                if (ui.provider.visuals().overlays().isAvailable() && player.getLocation().getWorld() != null) {
                    var w = player.getLocation().getWorld();
                    int cx = island.geometry().centerX();
                    int cz = island.geometry().centerZ();
                    int py = player.getLocation().getBlockY();
                    UiConfig cfg = ui.uiConfig();
                    int minOffY = cfg.radiusPreviewMinOffsetY();
                    int maxOffY = cfg.radiusPreviewMaxOffsetY();
                    long previewTicks = Math.max(20L, cfg.radiusPreviewDurationTicks());
                    ui.provider.visuals().overlays().showCuboid(
                            player,
                            "radius_preview",
                            new Location(w, cx - applied, py + minOffY, cz - applied),
                            new Location(w, cx + applied + 1, py + maxOffY, cz + applied + 1),
                            cfg.effectiveRadiusPreviewMaterial(),
                            null,
                            Component.text((applied * 2 + 1) + "x" + (applied * 2 + 1), NamedTextColor.GREEN),
                            previewTicks
                    );
                }
                openRadiusMenu(player, island);
            });
        });
    }

    void openHomesMenu(Player player, Island island) {
        boolean canManage = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        MenuSession session = MenuSession.builder()
                .contextTag("homes")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_MANAGE_HOMES, canManage)
                .var("can_manage", canManage)
                .build();
        ui.menuHost.open("homes", player, session);
    }

    void openBiomeMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        MenuSession session = MenuSession.builder()
                .contextTag("biomes")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .build();
        ui.menuHost.open("biomes", player, session);
    }

    void openCoopsMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_ROLES)
                || ui.canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        MenuSession session = MenuSession.builder()
                .contextTag("coops")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .var("can_edit", canEdit)
                .build();
        ui.menuHost.open("coops", player, session);
    }

    void openTemplatesMenu(Player player, Island island) {
        MenuSession session = MenuSession.builder()
                .contextTag("templates")
                .attr(SkyMenuKeys.ISLAND, island)
                .build();
        ui.menuHost.open("templates", player, session);
    }

    void openBansMenu(Player player, Island island) {
        boolean canBan = ui.canManage(player, island, BuiltInPermissions.BAN_PLAYER);
        MenuSession session = MenuSession.builder()
                .contextTag("bans")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_BAN, canBan)
                .var("can_ban", canBan)
                .build();
        ui.menuHost.open("bans", player, session);
    }

    void openVisitorsMenu(Player player, Island island) {
        boolean canManage = ui.canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        boolean canManageSettings = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        boolean allowVisitors = island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW);
        MenuSession session = MenuSession.builder()
                .contextTag("visitors")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.CAN_MANAGE_VISITORS, canManage)
                .attr(SkyMenuKeys.ALLOW_VISITORS, allowVisitors)
                .var("can_manage", canManage)
                .var("can_manage_settings", canManageSettings)
                .var("visitors.allow", allowVisitors)
                .build();
        ui.menuHost.open("visitors", player, session);
    }

    void openConfirm(Player player, Component title, Component body, Runnable onConfirm) {
        UiPreference pref = ui.uiPreference(player);
        if (ui.menuHost.dialogAdapter() != null && ui.preferDialogFor(pref)) {
            ui.menuHost.dialogAdapter().showConfirm(
                    ui.plugin, player, title, body,
                    ui.msg(player, "ui.confirm-yes"),
                    ui.msg(player, "ui.confirm-no"),
                    onConfirm
            );
            return;
        }
        MenuSession session = MenuSession.builder()
                .contextTag("confirm")
                .attr(SkyMenuKeys.ON_CONFIRM, onConfirm)
                .componentVar("title", title)
                .componentVar("body", body)
                .build();
        ui.menuHost.open("confirm", player, session);
    }
}
