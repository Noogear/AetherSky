package com.aether.sky.addon.ui;

import com.aether.gui.menu.MenuSession;
import com.aether.sky.api.hint.ActionHintRegistry;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.SizeBounds;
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
 * Secondary island management menu openers and size preview helper for {@link SparrowUiService}.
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
        int curSize = island.geometry().sizeChunks();
        int maxSizeChunks = island.geometry().maxSizeChunks();
        MenuSession session = MenuSession.builder()
                .contextTag("border")
                .attr(SkyMenuKeys.ISLAND, island)
                .var("border.color", activeColor)
                .var("size", curSize)
                .var("max_size_chunks", maxSizeChunks)
                .var("diameter", (curSize << 4))
                .build();
        ui.menuHost.open("border", player, session);
    }

    void openSizeMenu(Player player, Island island) {
        SizeBounds bounds = ui.provider.geometry().sizeBounds(island);
        int current = island.geometry().sizeChunks();
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_BORDER);

        MenuSession.Builder sb = MenuSession.builder()
                .contextTag("size")
                .attr(SkyMenuKeys.ISLAND, island)
                .attr(SkyMenuKeys.SIZE_BOUNDS, bounds)
                .attr(SkyMenuKeys.CAN_EDIT, canEdit)
                .var("size", current)
                .var("diameter", (current << 4))
                .var("min", bounds.minChunks())
                .var("initial", bounds.initialChunks())
                .var("max", bounds.maxChunks())
                .var("remaining", Math.max(0, bounds.maxChunks() - current))
                .componentVar("edit_hint", ui.msg(player, canEdit ? "ui.lore-click-toggle" : "ui.lore-read-only"));

        List<ActionHintRegistry.ActionHint> unitHints = ui.provider.actionHints().collect(
                new ActionHintRegistry.ActionContext(
                        ActionHintRegistry.EXPAND_BORDER, player, island, ui.resolveGameMode(island),
                        Map.of("currentSize", current, "targetSize", bounds.clamp(current + 1), "delta", 1)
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
        sb.var("cost", unitCostLabel).var("size.has_unit_cost", hasUnitCost);

        putSizeStepVars(sb, player, island, "sub4", bounds.clamp(current - 4), canEdit);
        putSizeStepVars(sb, player, island, "sub2", bounds.clamp(current - 2), canEdit);
        putSizeStepVars(sb, player, island, "sub1", bounds.clamp(current - 1), canEdit);
        putSizeStepVars(sb, player, island, "add1", bounds.clamp(current + 1), canEdit);
        putSizeStepVars(sb, player, island, "add2", bounds.clamp(current + 2), canEdit);
        putSizeStepVars(sb, player, island, "add4", bounds.clamp(current + 4), canEdit);
        putSizeStepVars(sb, player, island, "max", bounds.maxChunks(), canEdit);

        ui.menuHost.open("size", player, sb.build());
    }

    private void putSizeStepVars(
            MenuSession.Builder sb,
            Player viewer,
            Island island,
            String key,
            int target,
            boolean canEdit
    ) {
        int current = island.geometry().sizeChunks();
        boolean unchanged = target == current;
        String formattedCost = "";
        if (!unchanged && target > current) {
            List<ActionHintRegistry.ActionHint> hints = ui.provider.actionHints().collect(
                    new ActionHintRegistry.ActionContext(
                            ActionHintRegistry.EXPAND_BORDER, viewer, island, ui.resolveGameMode(island),
                            Map.of("currentSize", current, "targetSize", target, "delta", target - current)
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
                .var("step." + key + ".diameter", (target << 4))
                .var("step." + key + ".unchanged", unchanged);
        if (!formattedCost.isEmpty()) {
            String costLine = ui.messages.raw(ui.locale(viewer), "ui.size-cost-lore")
                    .replace("<cost>", formattedCost);
            sb.loreVar("step." + key + ".cost_lore", List.of(costLine));
        } else {
            sb.loreVar("step." + key + ".cost_lore", List.of());
        }
        sb.loreVar("step." + key + ".edit_lore", !canEdit ? List.of("<lang:ui.lore-read-only>") : List.of());
    }

    void applySizeFromUi(Player player, Island island, SizeBounds bounds, int target) {
        if (!bounds.contains(target)) {
            ui.messages.send(player, "ui.size-out-of-range",
                    Placeholder.unparsed("min", String.valueOf(bounds.minChunks())),
                    Placeholder.unparsed("max", String.valueOf(bounds.maxChunks())));
            return;
        }
        ui.provider.geometry().setSizeChunks(island, target, player.getUniqueId()).whenComplete((v, err) -> {
            if (err != null) {
                ui.runOnPlayer(player, () -> ui.sendAsyncError(player, err));
                return;
            }
            ui.runOnPlayer(player, () -> {
                int applied = island.geometry().sizeChunks();
                ui.messages.send(player, "ui.size-updated",
                        Placeholder.unparsed("size", String.valueOf(applied)),
                        Placeholder.unparsed("max", String.valueOf(bounds.maxChunks())),
                        Placeholder.unparsed("diameter", String.valueOf((applied << 4))));
                if (ui.provider.visuals().overlays().isAvailable() && player.getLocation().getWorld() != null) {
                    var w = player.getLocation().getWorld();
                    var geom = island.geometry();
                    int py = player.getLocation().getBlockY();
                    UiConfig cfg = ui.uiConfig();
                    int minOffY = cfg.sizePreviewMinOffsetY();
                    int maxOffY = cfg.sizePreviewMaxOffsetY();
                    long previewTicks = Math.max(20L, cfg.sizePreviewDurationTicks());
                    ui.provider.visuals().overlays().showCuboid(
                            player,
                            "size_preview",
                            new Location(w, geom.minBlockX(), py + minOffY, geom.minBlockZ()),
                            new Location(w, geom.maxBlockX() + 1.0, py + maxOffY, geom.maxBlockZ() + 1.0),
                            cfg.effectiveSizePreviewMaterial(),
                            null,
                            Component.text(((applied << 4)) + "x" + ((applied << 4)), NamedTextColor.GREEN),
                            previewTicks
                    );
                }
                openSizeMenu(player, island);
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
}
