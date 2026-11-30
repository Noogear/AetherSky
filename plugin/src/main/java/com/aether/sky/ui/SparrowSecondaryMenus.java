package com.aether.sky.ui;

import com.aether.gui.menu.PaginatedMenuBuilder;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.CompiledMenu;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.AetherDataLayout;

import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.paper.MessageBundle;
import com.aether.sky.api.AetherSkyProvider;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.blueprint.BlueprintBundle;
import com.aether.sky.api.blueprint.PreviewResult;
import com.aether.sky.api.island.CoopGrantOptions;
import com.aether.sky.api.island.Island;
import com.aether.sky.api.island.IslandCoop;
import com.aether.sky.api.island.IslandMember;
import com.aether.sky.api.island.IslandPoint;
import com.aether.sky.api.island.IslandRole;
import com.aether.sky.api.island.IslandWarp;
import com.aether.sky.api.island.RadiusBounds;
import com.aether.sky.api.permission.BuiltInPermissions;
import com.aether.sky.api.permission.BuiltInSettings;
import com.aether.sky.api.permission.IslandPermission;
import com.aether.sky.api.permission.IslandSetting;
import com.aether.sky.api.permission.PermissionTemplate;
import com.aether.sky.api.permission.TemplateSource;
import com.aether.sky.api.permission.TriState;
import com.aether.sky.api.player.PlayerProfile;
import com.aether.sky.api.player.UiPreference;
import com.aether.sky.api.ui.DialogAdapter;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.momirealms.sparrow.ui.SparrowUI;
import com.aether.gui.menu.GuiSharedCache;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Unified {@link UiService} built on {@link SparrowUI} chest GUIs and optional Paper 1.21.8+ native Dialogs.
 */
final class SparrowSecondaryMenus {
    private final SparrowUiService ui;

    SparrowSecondaryMenus(SparrowUiService ui) {
        this.ui = ui;
    }

    public void openSettingsMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Item> entries = new ArrayList<>();
        for (IslandSetting setting : ui.provider.permissions().allSettings()) {
            boolean cur = island.permissions().getSetting(setting);
            Locale loc = ui.locale(player);
            String flagKey = "settings." + setting.key().value();
            Component name = ui.provider.messages().hasKey(loc, flagKey)
                    ? ui.provider.messages().render(loc, flagKey)
                    : GuiItems.plain(setting.key().value(), NamedTextColor.WHITE);
            List<Component> lore = List.of(
                    ui.msg(player, cur ? "ui.state-enabled" : "ui.state-disabled"),
                    canEdit ? ui.msg(player, "ui.lore-click-toggle") : ui.msg(player, "ui.lore-read-only")
            );
            entries.add(ui.configuredButton("settings", cur ? "enabled" : "disabled",
                    cur ? Material.LIME_CONCRETE : Material.RED_CONCRETE, name, lore, cur, p -> {
                if (!canEdit) {
                    return;
                }
                ui.provider.islands().setSetting(island, setting, !cur).thenRun(() ->
                        p.getScheduler().run(ui.plugin, t -> openSettingsMenu(p, island), null));
            }));
        }
        ui.openPaginated(player, "settings", ui.resolveTitle(player, "settings", "ui.settings-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    public void openWarpsMenu(Player player, @Nullable Island island) {
        boolean canManageWarps = island != null && ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<IslandWarp> list = new ArrayList<>(
                island != null ? ui.provider.islands().getWarps(island) : ui.provider.islands().allPublicWarps()
        );
        list.sort(Comparator.comparing(IslandWarp::name, String.CASE_INSENSITIVE_ORDER));
        List<Item> entries = new ArrayList<>(list.size());
        for (IslandWarp warp : list) {
            String ownerName = ui.provider.spatial().getIslandById(warp.islandId())
                    .map(isl -> ui.provider.players().resolveName(isl.owner()))
                    .orElse("Unknown");
            List<Component> lore = new ArrayList<>();
            lore.add(GuiItems.plain(ownerName, NamedTextColor.GRAY));
            lore.add(ui.msg(player, warp.isPublic() ? "ui.warp-public" : "ui.warp-private"));
            if (canManageWarps) {
                lore.add(ui.msg(player, "ui.lore-warp-manage"));
            }
            GuiItemSpec warpCfg = ui.menuItemSpec("warps", warp.isPublic() ? "entry" : "private_entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromConfig(
                            warpCfg,
                            warp.isPublic() ? Material.ENDER_EYE : Material.ENDER_PEARL,
                            GuiItems.plain(warp.name(), NamedTextColor.LIGHT_PURPLE),
                            lore,
                            warp.isPublic(),
                            null,
                            Placeholder.unparsed("warp", warp.name()),
                            Placeholder.unparsed("owner", ownerName)))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), warpCfg);
                        Player p = click.player();
                        if (canManageWarps && click.clickType().isShiftClick()) {
                            openConfirm(p, ui.msg(p, "ui.confirm-delete-warp-title"),
                                    ui.msg(p, "ui.confirm-delete-warp-body", Placeholder.unparsed("warp", warp.name())),
                                    () -> ui.provider.islands().deleteWarp(island, warp.name()).whenComplete((ok, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(ui.plugin, t -> ui.sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(ui.plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    }));
                            return;
                        }
                        if (canManageWarps && click.clickType().isRightClick()) {
                            ui.provider.islands().setWarp(island, warp.name(), warp.location(), !warp.isPublic())
                                    .whenComplete((w, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(ui.plugin, t -> ui.sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(ui.plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    });
                            return;
                        }
                        p.closeInventory();
                        ui.provider.teleports().teleportWithWarmup(p,
                                () -> ui.provider.teleports().teleportSafe(p, warp.location()));
                    })
                    .build());
        }
        Item addWarpBtn = canManageWarps
                ? ui.configuredButton("warps", "L", Material.ANVIL, ui.msg(player, "ui.btn-add-warp"),
                        List.of(ui.msg(player, "ui.lore-add-warp")), true, p ->
                                ui.openTextInput(p, ui.msg(p, "ui.warp-create-title"), ui.msg(p, "ui.warp-create-prompt"), "", name -> {
                                    if (name.isBlank()) {
                                        return;
                                    }
                                    if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                                        ui.provider.messages().send(p, "ui.must-stand-inside");
                                        return;
                                    }
                                    IslandPoint here = IslandPoint.of(p.getLocation());
                                    ui.provider.islands().setWarp(island, name.trim(), here, true).whenComplete((w, err) -> {
                                        if (err != null) {
                                            p.getScheduler().run(ui.plugin, t -> ui.sendAsyncError(p, err), null);
                                        } else {
                                            p.getScheduler().run(ui.plugin, t -> openWarpsMenu(p, island), null);
                                        }
                                    });
                                }))
                : null;
        Item switchGlobalBtn = island != null
                ? ui.configuredButton("warps", "R", Material.COMPASS, ui.msg(player, "ui.btn-public-warps"),
                        List.of(), false, p -> openWarpsMenu(p, null))
                : null;

        ui.openPaginated(player, "warps",
                ui.resolveTitle(player, "warps", island != null ? "ui.warps-title" : "ui.public-warps-title"),
                entries, addWarpBtn, switchGlobalBtn,
                island != null ? () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)) : null);
    }

    public void openBorderMenu(Player player, Island island) {
        UiConfig cfg = ui.uiConfig;
        MenuSpec borderMenu = ui.menuSpec("border");
        PlayerProfile cur = ui.provider.players().getOrDefault(player.getUniqueId());
        Item filler = Item.simple(GuiItems.fromConfig(ui.menuItemSpec("border", "#"),
                cfg.fillerMaterial(), Component.text(" "), List.of(), false, null));

        Item blueBtn = borderColorButton(player, island, BorderColor.BLUE, "1", Material.BLUE_STAINED_GLASS, cur);
        Item greenBtn = borderColorButton(player, island, BorderColor.GREEN, "2", Material.GREEN_STAINED_GLASS, cur);
        Item redBtn = borderColorButton(player, island, BorderColor.RED, "3", Material.RED_STAINED_GLASS, cur);
        Item offBtn = borderColorButton(player, island, BorderColor.OFF, "4", Material.BARRIER, cur);
        Item radiusLink = ui.configuredButton("border", "D", cfg.icon("radius", Material.PISTON), ui.msg(player, "ui.btn-radius"),
                List.of(ui.msg(player, "ui.lore-radius",
                        Placeholder.unparsed("radius", String.valueOf(island.geometry().protectionRadius())),
                        Placeholder.unparsed("max_radius", String.valueOf(island.geometry().maxRadius())),
                        Placeholder.unparsed("diameter", String.valueOf(island.geometry().protectionRadius() * 2 + 1)))),
                false, p -> openRadiusMenu(p, island));
        Item backBtn = ui.configuredButton("border", "B", Material.ARROW, ui.msg(player, "ui.btn-back"),
                List.of(), false, p -> ui.openMainPanel(p, island, ui.resolveGameMode(island)));

        String[] layout = SparrowUiService.sanitizeLayout(
                borderMenu != null ? borderMenu.layout() : List.of(),
                List.of("#########", "#.1.2.3.#", "##4###D##", "####B####"));
        Pane.Builder<NormalPane, ?> pane = Pane.builder(ui.sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('1', blueBtn)
                .addIngredient('2', greenBtn)
                .addIngredient('3', redBtn)
                .addIngredient('4', offBtn)
                .addIngredient('D', radiusLink)
                .addIngredient('B', backBtn);
        if (SparrowUiService.hasLayoutChar(List.of(layout), '.')) {
            pane.addIngredient('.', Item.simple(GuiItems.fromConfig(ui.menuItemSpec("border", "."),
                    cfg.fillerMaterial(), Component.text(" "), List.of(), false, null)));
        }

        Window.builder(pane.build()).setTitle(ui.resolveTitle(player, "border", "ui.border-title")).open(player);
    }

    public void openRadiusMenu(Player player, Island island) {
        UiConfig cfg = ui.uiConfig;
        MenuSpec radiusMenu = ui.menuSpec("radius");
        RadiusBounds bounds = ui.provider.islands().radiusBounds(island);
        int current = island.geometry().protectionRadius();
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_BORDER);

        Item filler = Item.simple(GuiItems.fromConfig(ui.menuItemSpec("radius", "#"),
                cfg.fillerMaterial(), Component.text(" "), List.of(), false, null));
        double stepUnitCost = current < bounds.max() ? ui.provider.islands().radiusChangeCost(island, current + 1) : 0.0;
        List<Component> infoLore = new ArrayList<>();
        infoLore.add(ui.msg(player, "ui.radius-info-current",
                Placeholder.unparsed("radius", String.valueOf(current)),
                Placeholder.unparsed("diameter", String.valueOf(current * 2 + 1))));
        infoLore.add(ui.msg(player, "ui.radius-info-bounds",
                Placeholder.unparsed("min", String.valueOf(bounds.min())),
                Placeholder.unparsed("initial", String.valueOf(bounds.initial())),
                Placeholder.unparsed("max", String.valueOf(bounds.max()))));
        infoLore.add(ui.msg(player, "ui.radius-info-remaining",
                Placeholder.unparsed("remaining", String.valueOf(Math.max(0, bounds.max() - current)))));
        if (stepUnitCost > 0.0) {
            infoLore.add(ui.msg(player, "ui.radius-info-cost", Placeholder.unparsed("cost", formatMoney(stepUnitCost))));
        } else {
            infoLore.add(ui.msg(player, "ui.radius-info-free"));
        }
        Item infoBtn = Item.simple(GuiItems.fromConfig(ui.menuItemSpec("radius", "I"),
                cfg.icon("radius", Material.BEACON),
                ui.msg(player, "ui.radius-info-title"), infoLore, true, null));

        Item sub16 = radiusStepButton(player, island, bounds, -16, "-16", "1", Material.RED_CONCRETE, canEdit);
        Item sub5 = radiusStepButton(player, island, bounds, -5, "-5", "2", Material.ORANGE_CONCRETE, canEdit);
        Item sub1 = radiusStepButton(player, island, bounds, -1, "-1", "3", Material.YELLOW_CONCRETE, canEdit);
        Item add1 = radiusStepButton(player, island, bounds, 1, "+1", "4", Material.LIME_CONCRETE, canEdit);
        Item add5 = radiusStepButton(player, island, bounds, 5, "+5", "5", Material.GREEN_CONCRETE, canEdit);
        Item add16 = radiusStepButton(player, island, bounds, 16, "+16", "6", Material.EMERALD_BLOCK, canEdit);
        Item maxBtn = radiusTargetButton(player, island, bounds, bounds.max(),
                ui.msg(player, "ui.radius-max-btn", Placeholder.unparsed("max", String.valueOf(bounds.max()))),
                "M", Material.GOLD_BLOCK, canEdit);

        Item customBtn = ui.configuredButton("radius", "C", Material.ANVIL, ui.msg(player, "ui.radius-custom-btn"),
                List.of(canEdit ? ui.msg(player, "ui.lore-click-toggle") : ui.msg(player, "ui.lore-read-only")),
                false, p -> {
                    if (!canEdit) {
                        ui.provider.messages().send(p, "addon.error-no-perm");
                        return;
                    }
                    ui.openTextInput(p, ui.msg(p, "ui.radius-custom-title"),
                            ui.msg(p, "ui.radius-custom-prompt",
                                    Placeholder.unparsed("min", String.valueOf(bounds.min())),
                                    Placeholder.unparsed("max", String.valueOf(bounds.max()))),
                            String.valueOf(current), text -> {
                                int parsed;
                                try {
                                    parsed = Integer.parseInt(text.trim());
                                } catch (NumberFormatException ex) {
                                    ui.provider.messages().send(p, "ui.radius-invalid-number");
                                    return;
                                }
                                applyRadiusFromUi(p, island, bounds, parsed);
                            });
                });

        Item backBtn = ui.configuredButton("radius", "B", Material.ARROW, ui.msg(player, "ui.btn-back"),
                List.of(), false, p -> ui.openMainPanel(p, island, ui.resolveGameMode(island)));

        String[] layout = SparrowUiService.sanitizeLayout(
                radiusMenu != null ? radiusMenu.layout() : List.of(),
                List.of("####I####", "#123.456#", "##C###M##", "####B####"));
        Pane.Builder<NormalPane, ?> pane = Pane.builder(ui.sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('I', infoBtn)
                .addIngredient('1', sub16)
                .addIngredient('2', sub5)
                .addIngredient('3', sub1)
                .addIngredient('4', add1)
                .addIngredient('5', add5)
                .addIngredient('6', add16)
                .addIngredient('C', customBtn)
                .addIngredient('M', maxBtn)
                .addIngredient('B', backBtn);
        if (SparrowUiService.hasLayoutChar(List.of(layout), '.')) {
            pane.addIngredient('.', Item.simple(GuiItems.fromConfig(ui.menuItemSpec("radius", "."),
                    cfg.fillerMaterial(), Component.text(" "), List.of(), false, null)));
        }

        Window.builder(pane.build()).setTitle(ui.resolveTitle(player, "radius", "ui.radius-title")).open(player);
    }

    private Item radiusStepButton(
            Player viewer, Island island, RadiusBounds bounds, int delta, String label, String itemKey, Material activeMat, boolean canEdit
    ) {
        int current = island.geometry().protectionRadius();
        int target = bounds.clamp(current + delta);
        return radiusTargetButton(viewer, island, bounds, target,
                ui.msg(viewer, "ui.radius-step-btn",
                        Placeholder.unparsed("label", label),
                        Placeholder.unparsed("target", String.valueOf(target))),
                itemKey, activeMat, canEdit);
    }

    private Item radiusTargetButton(
            Player viewer, Island island, RadiusBounds bounds, int target, Component title, String itemKey, Material activeMat, boolean canEdit
    ) {
        int current = island.geometry().protectionRadius();
        boolean unchanged = target == current;
        double cost = ui.provider.islands().radiusChangeCost(island, target);
        List<Component> lore = new ArrayList<>();
        lore.add(ui.msg(viewer, "ui.radius-target-lore",
                Placeholder.unparsed("diameter", String.valueOf(target * 2 + 1))));
        if (cost > 0.0) {
            lore.add(ui.msg(viewer, "ui.radius-cost-lore", Placeholder.unparsed("cost", formatMoney(cost))));
        }
        if (unchanged) {
            lore.add(ui.msg(viewer, "ui.radius-limit-reached", Placeholder.unparsed("target", String.valueOf(target))));
        } else if (!canEdit) {
            lore.add(ui.msg(viewer, "ui.lore-read-only"));
        }
        return ui.configuredButton("radius", itemKey, unchanged ? Material.GRAY_DYE : activeMat, title, lore, false, p -> {
            if (!canEdit) {
                ui.provider.messages().send(p, "addon.error-no-perm");
                return;
            }
            if (unchanged) {
                return;
            }
            applyRadiusFromUi(p, island, bounds, target);
        }, Placeholder.unparsed("target", String.valueOf(target)));
    }

    private void applyRadiusFromUi(Player player, Island island, RadiusBounds bounds, int target) {
        if (!bounds.contains(target)) {
            ui.provider.messages().send(player, "ui.radius-out-of-range",
                    Placeholder.unparsed("min", String.valueOf(bounds.min())),
                    Placeholder.unparsed("max", String.valueOf(bounds.max())));
            return;
        }
        ui.provider.islands().setProtectionRadius(island, target).whenComplete((v, err) -> {
            if (err != null) {
                player.getScheduler().run(ui.plugin, t -> ui.sendAsyncError(player, err), null);
                return;
            }
            player.getScheduler().run(ui.plugin, t -> {
                int applied = island.geometry().protectionRadius();
                ui.provider.messages().send(player, "ui.radius-updated",
                        Placeholder.unparsed("radius", String.valueOf(applied)),
                        Placeholder.unparsed("max", String.valueOf(bounds.max())),
                        Placeholder.unparsed("diameter", String.valueOf(applied * 2 + 1)));
                if (ui.provider.visuals().overlays().isAvailable() && player.getLocation().getWorld() != null) {
                    var w = player.getLocation().getWorld();
                    int cx = island.geometry().centerX();
                    int cz = island.geometry().centerZ();
                    int py = player.getLocation().getBlockY();
                    ui.provider.visuals().overlays().showCuboid(
                            player,
                            "radius_preview",
                            new org.bukkit.Location(w, cx - applied, py - 4, cz - applied),
                            new org.bukkit.Location(w, cx + applied + 1, py + 16, cz + applied + 1),
                            Material.LIME_STAINED_GLASS,
                            null,
                            Component.text((applied * 2 + 1) + "x" + (applied * 2 + 1), NamedTextColor.GREEN),
                            100L
                    );
                }
                openRadiusMenu(player, island);
            }, null);
        });
    }

    public void openHomesMenu(Player player, Island island) {
        UiConfig cfg = ui.uiConfig;
        boolean canManageHomes = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Map.Entry<String, IslandPoint>> sorted = new ArrayList<>(island.geometry().homes().entrySet());
        sorted.sort((a, b) -> {
            boolean ad = "default".equalsIgnoreCase(a.getKey());
            boolean bd = "default".equalsIgnoreCase(b.getKey());
            if (ad != bd) {
                return ad ? -1 : 1;
            }
            return a.getKey().compareToIgnoreCase(b.getKey());
        });

        List<Item> entries = new ArrayList<>(sorted.size());
        for (Map.Entry<String, IslandPoint> entry : sorted) {
            String homeName = entry.getKey();
            IslandPoint pt = entry.getValue();
            boolean isDefault = "default".equalsIgnoreCase(homeName);
            List<Component> lore = new ArrayList<>();
            lore.add(GuiItems.plain(String.format(Locale.ROOT, "%s (%d, %d, %d)",
                    pt.worldName(), (int) Math.floor(pt.x()), (int) Math.floor(pt.y()), (int) Math.floor(pt.z())),
                    NamedTextColor.GRAY));
            if (isDefault) {
                lore.add(ui.msg(player, "ui.lore-home-default-only"));
            } else if (canManageHomes) {
                lore.add(ui.msg(player, "ui.home-right-manage"));
            }
            GuiItemSpec homeEntryCfg = ui.menuItemSpec("homes", isDefault ? "main_entry" : "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromConfig(
                            homeEntryCfg,
                            isDefault ? Material.RED_BED : Material.LIGHT_BLUE_BED,
                            GuiItems.plain(homeName, isDefault ? NamedTextColor.GOLD : NamedTextColor.AQUA),
                            lore, isDefault, null, Placeholder.unparsed("home", homeName)))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), homeEntryCfg);
                        Player p = click.player();
                        if (!isDefault && canManageHomes && click.clickType().isShiftClick()) {
                            openConfirm(p, ui.msg(p, "ui.confirm-delete-home-title"),
                                    ui.msg(p, "ui.confirm-delete-home-body", Placeholder.unparsed("home", homeName)),
                                    () -> ui.provider.islands().deleteHome(island, homeName).whenComplete((ok, err) ->
                                            p.getScheduler().run(ui.plugin, t -> openHomesMenu(p, island), null)));
                            return;
                        }
                        if (!isDefault && canManageHomes && click.clickType().isRightClick()) {
                            ui.openTextInput(p, ui.msg(p, "ui.home-rename-title", Placeholder.unparsed("home", homeName)),
                                    ui.msg(p, "ui.home-rename-prompt"), homeName, newName -> {
                                        if (!newName.isBlank()) {
                                            ui.provider.islands().renameHome(island, homeName, newName.trim())
                                                    .whenComplete((ok, err) ->
                                                            p.getScheduler().run(ui.plugin, t -> openHomesMenu(p, island), null));
                                        }
                                    });
                            return;
                        }
                        p.closeInventory();
                        ui.provider.teleports().teleportWithWarmup(p,
                                () -> ui.provider.teleports().teleportToIsland(p, island, homeName));
                    })
                    .build());
        }

        Item addHomeBtn = canManageHomes
                ? ui.configuredButton("homes", "L", cfg.icon("homes", Material.LIME_BED), ui.msg(player, "ui.btn-add-home"),
                        List.of(ui.msg(player, "ui.lore-add-home")), true, p ->
                                ui.openTextInput(p, ui.msg(p, "ui.home-create-title"), ui.msg(p, "ui.home-create-prompt"), "", name -> {
                                    if (name.isBlank()) {
                                        return;
                                    }
                                    if (!island.geometry().contains(p.getLocation().getBlockX(), p.getLocation().getBlockZ())) {
                                        ui.provider.messages().send(p, "ui.must-stand-inside");
                                        return;
                                    }
                                    ui.provider.islands().setHome(island, name.trim(), IslandPoint.of(p.getLocation()))
                                            .whenComplete((v, err) -> {
                                                if (err != null) {
                                                    p.getScheduler().run(ui.plugin, t -> ui.sendAsyncError(p, err), null);
                                                } else {
                                                    p.getScheduler().run(ui.plugin, t -> openHomesMenu(p, island), null);
                                                }
                                            });
                                }))
                : null;
        Item resetHomesBtn = canManageHomes
                ? ui.configuredButton("homes", "R", Material.TNT, ui.msg(player, "ui.btn-reset-homes"),
                        List.of(ui.msg(player, "ui.lore-reset-homes")), false, p ->
                                openConfirm(p, ui.msg(p, "ui.confirm-reset-homes-title"),
                                        ui.msg(p, "ui.confirm-reset-homes-body"),
                                        () -> ui.provider.islands().resetHomesToDefault(island).whenComplete((v, err) ->
                                                p.getScheduler().run(ui.plugin, t -> openHomesMenu(p, island), null))))
                : null;

        ui.openPaginated(player, "homes", ui.resolveTitle(player, "homes", "ui.homes-title"), entries, addHomeBtn, resetHomesBtn,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    private String formatMoney(double amount) {
        return ui.provider.economy().isAvailable()
                ? ui.provider.economy().format(amount)
                : String.format(Locale.ROOT, "%.2f", amount);
    }

    private Item borderColorButton(Player viewer, Island island, BorderColor color, String itemKey, Material icon, PlayerProfile cur) {
        boolean active = color == BorderColor.OFF ? !cur.borderEnabled() : (cur.borderEnabled() && cur.borderColor() == color);
        return ui.configuredButton("border", itemKey, icon, GuiItems.plain(color.name(), NamedTextColor.AQUA),
                List.of(ui.msg(viewer, active ? "ui.state-enabled" : "ui.state-disabled")), active, p ->
                        ui.provider.players().updateBorder(p.getUniqueId(), color, color != BorderColor.OFF).thenRun(() ->
                                p.getScheduler().run(ui.plugin, t -> {
                                    if (color == BorderColor.OFF) {
                                        ui.provider.visuals().borders().clearBorder(p);
                                    } else {
                                        ui.provider.visuals().borders().applyBorder(p, island, color);
                                    }
                                    openBorderMenu(p, island);
                                }, null)));
    }

    public void openBiomeMenu(Player player, Island island) {
        UiConfig cfg = ui.uiConfig;
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Biome> biomes = resolveConfiguredBiomes(cfg);
        List<Item> entries = new ArrayList<>();
        for (Biome biome : biomes) {
            entries.add(ui.configuredButton("biome", "entry", cfg.biomeIcon(biome),
                    GuiItems.plain(biome.getKey().getKey(), NamedTextColor.GREEN),
                    List.of(canEdit ? ui.msg(player, "ui.lore-click-biome") : ui.msg(player, "ui.lore-read-only")),
                    false, p -> {
                        if (!canEdit) {
                            ui.provider.messages().send(p, "addon.error-no-perm");
                            return;
                        }
                        p.closeInventory();
                        ui.provider.islands().setBiome(island, biome).whenComplete((v, err) ->
                                p.getScheduler().run(ui.plugin, t -> {
                                    if (err != null) {
                                        ui.sendAsyncError(p, err);
                                    } else {
                                        ui.provider.messages().send(p, "ui.biome-applied",
                                                Placeholder.unparsed("biome", biome.getKey().getKey()));
                                    }
                                }, null));
                    }, Placeholder.unparsed("biome", biome.getKey().getKey())));
        }
        ui.openPaginated(player, "biome", ui.resolveTitle(player, "biome", "ui.biome-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    private static List<Biome> resolveConfiguredBiomes(UiConfig cfg) {
        var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
        List<Biome> resolved = new ArrayList<>();
        for (String key : cfg.curatedBiomes()) {
            if (key == null || key.isBlank()) {
                continue;
            }
            NamespacedKey ns = NamespacedKey.fromString(key.trim().toLowerCase(Locale.ROOT));
            Biome b = ns != null ? reg.get(ns) : null;
            if (b != null) {
                resolved.add(b);
            }
        }
        return resolved.isEmpty() ? SparrowUiService.CURATED_BIOMES : resolved;
    }

    public void openCoopsMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_ROLES)
                || ui.canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        Instant now = Instant.now();
        List<Item> entries = new ArrayList<>();
        for (IslandCoop coop : island.membership().coops()) {
            if (coop.isExpired(now)) {
                continue;
            }
            String name = ui.provider.players().resolveName(coop.playerId());
            List<Component> lore = new ArrayList<>();
            if (coop.expiresAt() != null) {
                long mins = Math.max(1L, Duration.between(now, coop.expiresAt()).toMinutes());
                lore.add(GuiItems.plain(mins + "m remaining", NamedTextColor.AQUA));
            } else {
                lore.add(GuiItems.plain("Permanent (until revoked)", NamedTextColor.AQUA));
            }
            if (canEdit) {
                lore.add(ui.msg(player, "ui.lore-coop-extend"));
                lore.add(ui.msg(player, "ui.lore-coop-revoke"));
            } else {
                lore.add(ui.msg(player, "ui.lore-read-only"));
            }
            GuiItemSpec coopCfg = ui.menuItemSpec("coops", "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromConfig(coopCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(name, NamedTextColor.GREEN), lore, false, coop.playerId(),
                            Placeholder.unparsed("player", name)))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), coopCfg);
                        if (!canEdit) {
                            return;
                        }
                        Player actor = click.player();
                        if (click.clickType().isShiftClick()) {
                            ui.provider.islands().removeCoop(island, coop.playerId()).thenRun(() ->
                                    actor.getScheduler().run(ui.plugin, t -> openCoopsMenu(actor, island), null));
                            return;
                        }
                        Duration currentRemaining = coop.expiresAt() != null
                                ? Duration.between(Instant.now(), coop.expiresAt())
                                : Duration.ofMinutes(30);
                        Duration nextDuration = (currentRemaining.isNegative() ? Duration.ZERO : currentRemaining)
                                .plusMinutes(30);
                        CoopGrantOptions nextOpts = new CoopGrantOptions(
                                coop.templateId(),
                                nextDuration,
                                coop.revokeOnOwnerOffline(),
                                coop.revokeOnAllMembersOffline(),
                                coop.revokeOnCoopOffline()
                        );
                        ui.provider.islands().updateCoop(island, coop.playerId(), nextOpts).thenRun(() ->
                                actor.getScheduler().run(ui.plugin, t -> openCoopsMenu(actor, island), null));
                    })
                    .build());
        }
        Item addCoopBtn = canEdit
                ? ui.configuredButton("coops", "L", Material.WRITABLE_BOOK, ui.msg(player, "ui.btn-add-coop"),
                        List.of(ui.msg(player, "ui.lore-add-coop")), true, p ->
                                ui.openTextInput(p, ui.msg(p, "ui.coop-add-title"), ui.msg(p, "ui.coop-add-prompt"), "", target -> {
                                    if (!target.isBlank()) {
                                        p.performCommand("is coop add " + target.trim());
                                    }
                                }))
                : null;
        ui.openPaginated(player, "coops", ui.resolveTitle(player, "coops", "ui.coops-title"), entries, addCoopBtn, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    public void openTemplatesMenu(Player player, Island island) {
        List<PermissionTemplate> templates = new ArrayList<>();
        templates.addAll(ui.provider.templates().listPresets());
        templates.addAll(ui.provider.templates().listOwnerTemplates(island.owner()));
        List<Item> entries = new ArrayList<>();
        for (PermissionTemplate tpl : templates) {
            boolean isServer = tpl.source() == TemplateSource.SERVER_PRESET;
            Material icon = isServer ? Material.WRITABLE_BOOK : Material.BOOK;
            List<Component> lore = List.of(
                    GuiItems.plain("Key: " + tpl.key(), NamedTextColor.GRAY),
                    GuiItems.plain("Scope: " + tpl.scope().name() + " | Entries: " + tpl.entries().size(), NamedTextColor.AQUA),
                    ui.msg(player, "ui.lore-template-inspect")
            );
            entries.add(ui.configuredButton("templates", isServer ? "preset_entry" : "entry", icon,
                    GuiItems.plain(tpl.displayName(), isServer ? NamedTextColor.GOLD : NamedTextColor.GREEN),
                    lore, isServer, p -> {
                        p.closeInventory();
                        p.performCommand("is template info " + tpl.key());
                    }, Placeholder.unparsed("key", tpl.key()), Placeholder.unparsed("name", tpl.displayName())));
        }
        ui.openPaginated(player, "templates", ui.resolveTitle(player, "templates", "ui.templates-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    public void openBansMenu(Player player, Island island) {
        boolean canBan = ui.canManage(player, island, BuiltInPermissions.BAN_PLAYER);
        List<Item> entries = new ArrayList<>();
        for (UUID bannedId : island.membership().banned()) {
            String name = ui.provider.players().resolveName(bannedId);
            entries.add(ui.configuredHeadButton("bans", "entry", bannedId, GuiItems.plain(name, NamedTextColor.RED),
                    List.of(canBan ? ui.msg(player, "ui.lore-click-unban") : ui.msg(player, "ui.lore-read-only")),
                    false, p -> {
                        if (!canBan) {
                            return;
                        }
                        openConfirm(p, ui.msg(p, "ui.confirm-unban-title"),
                                ui.msg(p, "ui.confirm-unban-body", Placeholder.unparsed("player", name)), () ->
                                        ui.provider.islands().unbanPlayer(island, bannedId).thenRun(() ->
                                                p.getScheduler().run(ui.plugin, t -> openBansMenu(p, island), null)));
                    }, Placeholder.unparsed("player", name)));
        }
        Item addBanBtn = canBan
                ? ui.configuredButton("bans", "L", Material.ANVIL, ui.msg(player, "ui.btn-add-ban"),
                        List.of(ui.msg(player, "ui.lore-add-ban")), true, p ->
                                ui.openTextInput(p, ui.msg(p, "ui.ban-add-title"), ui.msg(p, "ui.ban-add-prompt"), "", target -> {
                                    if (!target.isBlank()) {
                                        p.performCommand("is ban " + target.trim());
                                    }
                                }))
                : null;
        ui.openPaginated(player, "bans", ui.resolveTitle(player, "bans", "ui.bans-title"), entries, addBanBtn, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    public void openVisitorsMenu(Player player, Island island) {
        boolean canManage = ui.canManage(player, island, BuiltInPermissions.KICK_MEMBER);
        List<Item> entries = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (island.membership().isTrusted(online.getUniqueId())) {
                continue;
            }
            boolean onThisIsland = ui.provider.spatial().getIslandAt(online.getLocation())
                    .map(i -> i.id().equals(island.id())).orElse(false);
            if (!onThisIsland) {
                continue;
            }
            GuiItemSpec visitorCfg = ui.menuItemSpec("visitors", "entry");
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromConfig(visitorCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(online.getName(), NamedTextColor.YELLOW),
                            canManage ? List.of(ui.msg(player, "ui.lore-visitor-expel"), ui.msg(player, "ui.lore-visitor-ban"))
                                    : List.of(ui.msg(player, "ui.lore-read-only")),
                            false, online.getUniqueId(), Placeholder.unparsed("player", online.getName())))
                    .addClickHandler(click -> {
                        GuiItems.playClickSound(click.player(), visitorCfg);
                        if (!canManage) {
                            return;
                        }
                        Player actor = click.player();
                        if (click.clickType().isShiftClick()) {
                            openConfirm(actor, ui.msg(actor, "ui.confirm-ban-title"),
                                    ui.msg(actor, "ui.confirm-ban-body", Placeholder.unparsed("player", online.getName())), () ->
                                            ui.provider.islands().banPlayer(island, online.getUniqueId()).thenRun(() ->
                                                    actor.getScheduler().run(ui.plugin, t -> openVisitorsMenu(actor, island), null)));
                        } else {
                            ui.provider.islands().expelPlayer(island, online.getUniqueId()).thenRun(() ->
                                    actor.getScheduler().run(ui.plugin, t -> openVisitorsMenu(actor, island), null));
                        }
                    })
                    .build());
        }
        boolean allowVisitors = island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW);
        Item lockBtn = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS)
                ? ui.configuredButton("visitors", allowVisitors ? "L" : "L_locked",
                        allowVisitors ? Material.OAK_FENCE_GATE : Material.IRON_DOOR,
                        ui.msg(player, allowVisitors ? "ui.visitors-open" : "ui.visitors-locked"),
                        List.of(ui.msg(player, "ui.lore-click-toggle")), !allowVisitors, p ->
                                ui.provider.islands().setSetting(island, BuiltInSettings.VISITOR_ALLOW, !allowVisitors).thenRun(() ->
                                        p.getScheduler().run(ui.plugin, t -> openVisitorsMenu(p, island), null)))
                : null;
        Item expelAllBtn = canManage
                ? ui.configuredButton("visitors", "R", Material.TNT, ui.msg(player, "ui.btn-expel-all"),
                        List.of(ui.msg(player, "ui.lore-expel-all")), false, p ->
                                ui.provider.islands().evacuateVisitors(island).thenAccept(count ->
                                        p.getScheduler().run(ui.plugin, t -> {
                                            ui.provider.messages().send(p, "ui.visitors-expelled-all",
                                                    Placeholder.unparsed("count", String.valueOf(count)));
                                            openVisitorsMenu(p, island);
                                        }, null)))
                : null;
        ui.openPaginated(player, "visitors", ui.resolveTitle(player, "visitors", "ui.visitors-title"), entries, lockBtn, expelAllBtn,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)));
    }

    public void openConfirm(Player player, Component title, Component body, Runnable onConfirm) {
        UiPreference pref = ui.provider.players().getOrDefault(player.getUniqueId()).uiPreference();
        if (ui.dialogAdapter != null && pref != UiPreference.CHEST) {
            ui.dialogAdapter.showConfirm(ui.plugin, player, title, body,
                    ui.msg(player, "ui.confirm-yes"), ui.msg(player, "ui.confirm-no"), onConfirm);
            return;
        }
        MenuSpec confirmMenu = ui.menuSpec("confirm");
        Item filler = Item.simple(GuiItems.fromConfig(ui.menuItemSpec("confirm", "#"),
                ui.uiConfig.fillerMaterial(), Component.text(" "), List.of(), false, null));
        Item yesBtn = ui.configuredButton("confirm", "Y", Material.LIME_WOOL, ui.msg(player, "ui.confirm-yes"), List.of(body), true, p -> {
            p.closeInventory();
            onConfirm.run();
        });
        Item noBtn = ui.configuredButton("confirm", "N", Material.RED_WOOL, ui.msg(player, "ui.confirm-no"), List.of(), false, Player::closeInventory);
        String[] layout = SparrowUiService.sanitizeLayout(
                confirmMenu != null ? confirmMenu.layout() : List.of(),
                List.of("#########", "##Y###N##", "#########"));
        NormalPane pane = Pane.builder(ui.sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('Y', yesBtn)
                .addIngredient('N', noBtn)
                .build();
        Component resolvedTitle = confirmMenu != null && confirmMenu.primaryTitle() != null && !confirmMenu.primaryTitle().isBlank() && !confirmMenu.primaryTitle().equals(confirmMenu.id())
                ? GuiItems.mm(confirmMenu.primaryTitle(), Placeholder.component("title", title))
                : title;
        Window.builder(pane).setTitle(resolvedTitle).open(player);
    }

}
