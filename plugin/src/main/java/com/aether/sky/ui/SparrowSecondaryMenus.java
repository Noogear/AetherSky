package com.aether.sky.ui;

import com.aether.gui.menu.PaginatedMenuBuilder;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSpec;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.CompiledMenu;
import com.aether.gui.menu.MenuAction;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuSession;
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
import com.aether.common.format.NumberFormatUtil;
import com.aether.gui.dialog.GuiPrompts;
import com.aether.sky.api.ui.UiService;
import com.aether.sky.api.visual.BorderColor;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Unified {@link UiService} built on {@link SparrowUI} chest GUIs and optional Paper 1.21.8+ native Dialogs.
 */
final class SparrowSecondaryMenus {
    private static final Map<String, Material> DEFAULT_BIOME_ICONS = Map.ofEntries(
            Map.entry("PLAINS", Material.GRASS_BLOCK),
            Map.entry("FOREST", Material.OAK_SAPLING),
            Map.entry("TAIGA", Material.SPRUCE_SAPLING),
            Map.entry("JUNGLE", Material.JUNGLE_SAPLING),
            Map.entry("SAVANNA", Material.ACACIA_SAPLING),
            Map.entry("DESERT", Material.SAND),
            Map.entry("SNOWY_PLAINS", Material.SNOW_BLOCK),
            Map.entry("SWAMP", Material.MANGROVE_PROPAGULE),
            Map.entry("MUSHROOM_FIELDS", Material.MYCELIUM),
            Map.entry("CHERRY_GROVE", Material.CHERRY_SAPLING),
            Map.entry("MEADOW", Material.DANDELION),
            Map.entry("BEACH", Material.SANDSTONE),
            Map.entry("RIVER", Material.CLAY),
            Map.entry("DEEP_OCEAN", Material.PRISMARINE),
            Map.entry("NETHER_WASTES", Material.NETHERRACK),
            Map.entry("THE_END", Material.END_STONE)
    );

    private final SparrowUiService ui;

    SparrowSecondaryMenus(SparrowUiService ui) {
        this.ui = ui;
    }

    public void openSettingsMenu(Player player, Island island) {
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        MenuIconSpec settingIconSpec = ui.menuIconSpec("settings", '.');
        GuiItemSpec settingCfg = settingIconSpec != null ? settingIconSpec.display() : null;
        List<Item> entries = new ArrayList<>();
        for (IslandSetting setting : ui.provider.permissions().allSettings()) {
            boolean cur = island.permissions().getSetting(setting);
            Material icon = cur ? Material.LIME_CONCRETE : Material.RED_CONCRETE;
            Locale loc = ui.locale(player);
            String flagKey = "settings." + setting.key().value();
            Component name = ui.provider.messages().hasKey(loc, flagKey)
                    ? ui.provider.messages().render(loc, flagKey)
                    : GuiItems.plain(setting.key().value(), NamedTextColor.WHITE);
            Component stateComp = ui.msg(player, cur ? "ui.state-enabled" : "ui.state-disabled");
            List<Component> lore = List.of(
                    stateComp,
                    canEdit ? ui.msg(player, "ui.lore-click-toggle") : ui.msg(player, "ui.lore-read-only")
            );
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("status_material", icon.name()),
                    Placeholder.component("setting", name),
                    Placeholder.component("state", stateComp),
                    Placeholder.component("description", lore.getLast())
            };
            MenuSession entrySession = new MenuSession("setting", resolvers, Map.of(
                    "island", island,
                    "setting", setting,
                    "current", cur,
                    "canEdit", canEdit
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(settingCfg, icon, name, lore, cur, null, resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(settingIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        PaginatedMenuBuilder.openMenu(player, "settings", ui.resolveTitle(player, "settings", "ui.settings-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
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
            MenuIconSpec warpIconSpec = ui.menuIconSpec("warps", '.');
            GuiItemSpec warpCfg = warpIconSpec != null ? warpIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("warp", warp.name()),
                    Placeholder.unparsed("owner", ownerName)
            };
            java.util.Map<String, Object> attrs = new java.util.HashMap<>();
            if (island != null) attrs.put("island", island);
            attrs.put("warp", warp);
            attrs.put("canManageWarps", canManageWarps);
            MenuSession entrySession = new MenuSession("warp", resolvers, attrs);
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(
                            warpCfg,
                            warp.isPublic() ? Material.ENDER_EYE : Material.ENDER_PEARL,
                            GuiItems.plain(warp.name(), NamedTextColor.LIGHT_PURPLE),
                            lore,
                            warp.isPublic(),
                            null,
                            resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(warpIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        MenuSession warpBarSession = ui.sessionFor(island, null);
        Item addWarpBtn = canManageWarps
                ? ui.declarativeButton("warps", 'L', Material.ANVIL, ui.msg(player, "ui.btn-add-warp"),
                        List.of(ui.msg(player, "ui.lore-add-warp")), true, warpBarSession)
                : null;
        Item switchGlobalBtn = island != null
                ? ui.declarativeButton("warps", 'R', Material.COMPASS, ui.msg(player, "ui.btn-public-warps"),
                        List.of(), false, warpBarSession)
                : null;

        PaginatedMenuBuilder.openMenu(player, "warps", ui.resolveTitle(player, "warps", island != null ? "ui.warps-title" : "ui.public-warps-title"), entries, addWarpBtn, switchGlobalBtn,
                island != null ? () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)) : null, ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
    }

    public void openBorderMenu(Player player, Island island) {
        MenuSpec borderMenu = ui.menuSpec("border");
        PlayerProfile cur = ui.provider.players().getOrDefault(player.getUniqueId());
        Item filler = Item.simple(GuiItems.fromSpec(ui.menuItemSpec("border", "#"),
                SparrowUiService.DEFAULT_FILLER, Component.text(" "), List.of(), false, null));

        Item blueBtn = borderColorButton(player, island, BorderColor.BLUE, "1", Material.BLUE_STAINED_GLASS, cur);
        Item greenBtn = borderColorButton(player, island, BorderColor.GREEN, "2", Material.GREEN_STAINED_GLASS, cur);
        Item redBtn = borderColorButton(player, island, BorderColor.RED, "3", Material.RED_STAINED_GLASS, cur);
        Item offBtn = borderColorButton(player, island, BorderColor.OFF, "4", Material.BARRIER, cur);
        MenuSession borderSession = ui.sessionFor(island, null);
        Item radiusLink = ui.declarativeButton("border", 'D', Material.PISTON, ui.msg(player, "ui.btn-radius"),
                List.of(ui.msg(player, "ui.lore-radius",
                        Placeholder.unparsed("radius", String.valueOf(island.geometry().protectionRadius())),
                        Placeholder.unparsed("max_radius", String.valueOf(island.geometry().maxRadius())),
                        Placeholder.unparsed("diameter", String.valueOf(island.geometry().protectionRadius() * 2 + 1)))),
                false, borderSession);
        Item backBtn = ui.declarativeButton("border", 'B', Material.ARROW, ui.msg(player, "ui.btn-back"),
                List.of(), false, borderSession);

        List<String> borderFallback = List.of("#########", "#.1.2.3.#", "##4###D##", "####B####");
        String[] layout = borderMenu != null ? borderMenu.sanitizedLayout(borderFallback) : borderFallback.toArray(String[]::new);
        Pane.Builder<NormalPane, ?> pane = Pane.builder(ui.sharedCache.structure(layout))
                .addIngredient('#', filler)
                .addIngredient('1', blueBtn)
                .addIngredient('2', greenBtn)
                .addIngredient('3', redBtn)
                .addIngredient('4', offBtn)
                .addIngredient('D', radiusLink)
                .addIngredient('B', backBtn);
        if (borderMenu != null ? borderMenu.hasSymbol('.') : borderFallback.stream().anyMatch(r -> r.indexOf('.') >= 0)) {
            pane.addIngredient('.', Item.simple(GuiItems.fromSpec(ui.menuItemSpec("border", "."),
                    SparrowUiService.DEFAULT_FILLER, Component.text(" "), List.of(), false, null)));
        }

        MenuSession session = ui.sessionFor(island, null);
        MenuAction.populateExtraIcons(pane, borderMenu, Set.of('#', '1', '2', '3', '4', 'D', 'B', '.'), session, ui.menuRegistry);
        Window.Builder<?, ?> windowBuilder = Window.builder(pane.build())
                .setTitle(ui.resolveTitle(player, "border", "ui.border-title"))
                .setData(session);
        MenuAction.applyWindowEvents(windowBuilder, borderMenu, player, session, ui.menuRegistry);
        windowBuilder.open(player);
    }

    public void openRadiusMenu(Player player, Island island) {
        MenuSpec radiusMenu = ui.menuSpec("radius");
        RadiusBounds bounds = ui.provider.islands().radiusBounds(island);
        int current = island.geometry().protectionRadius();
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_BORDER);

        Item filler = Item.simple(GuiItems.fromSpec(ui.menuItemSpec("radius", "#"),
                SparrowUiService.DEFAULT_FILLER, Component.text(" "), List.of(), false, null));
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
        Item infoBtn = Item.simple(GuiItems.fromSpec(ui.menuItemSpec("radius", "I"),
                Material.BEACON,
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

        MenuSession customRadiusSession = new MenuSession("radius", new TagResolver[0], Map.of(
                "island", island,
                "bounds", bounds,
                "current", current,
                "canEdit", canEdit
        ));
        Item customBtn = ui.declarativeButton("radius", 'C', Material.ANVIL, ui.msg(player, "ui.radius-custom-btn"),
                List.of(canEdit ? ui.msg(player, "ui.lore-click-toggle") : ui.msg(player, "ui.lore-read-only")),
                false, customRadiusSession);

        Item backBtn = ui.declarativeButton("radius", 'B', Material.ARROW, ui.msg(player, "ui.btn-back"),
                List.of(), false, ui.sessionFor(island, null));

        List<String> radiusFallback = List.of("####I####", "#123.456#", "##C###M##", "####B####");
        String[] layout = radiusMenu != null ? radiusMenu.sanitizedLayout(radiusFallback) : radiusFallback.toArray(String[]::new);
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
        if (radiusMenu != null ? radiusMenu.hasSymbol('.') : radiusFallback.stream().anyMatch(r -> r.indexOf('.') >= 0)) {
            pane.addIngredient('.', Item.simple(GuiItems.fromSpec(ui.menuItemSpec("radius", "."),
                    SparrowUiService.DEFAULT_FILLER, Component.text(" "), List.of(), false, null)));
        }

        MenuSession session = ui.sessionFor(island, null);
        MenuAction.populateExtraIcons(pane, radiusMenu, Set.of('#', 'I', '1', '2', '3', '4', '5', '6', 'C', 'M', 'B', '.'), session, ui.menuRegistry);
        Window.Builder<?, ?> windowBuilder = Window.builder(pane.build())
                .setTitle(ui.resolveTitle(player, "radius", "ui.radius-title"))
                .setData(session);
        MenuAction.applyWindowEvents(windowBuilder, radiusMenu, player, session, ui.menuRegistry);
        windowBuilder.open(player);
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
        MenuSession targetSession = new MenuSession("radius", new TagResolver[]{Placeholder.unparsed("target", String.valueOf(target))}, Map.of(
                "island", island,
                "bounds", bounds,
                "target", target,
                "canEdit", canEdit,
                "unchanged", unchanged
        ));
        return ui.declarativeButton("radius", itemKey.charAt(0), unchanged ? Material.GRAY_DYE : activeMat, title, lore,
                false, targetSession, Placeholder.unparsed("target", String.valueOf(target)));
    }

    void applyRadiusFromUi(Player player, Island island, RadiusBounds bounds, int target) {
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
            MenuIconSpec homeIconSpec = ui.menuIconSpec("homes", '.');
            GuiItemSpec homeEntryCfg = homeIconSpec != null ? homeIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{Placeholder.unparsed("home", homeName)};
            MenuSession entrySession = new MenuSession("home", resolvers, Map.of(
                    "island", island,
                    "homeName", homeName,
                    "isDefault", isDefault,
                    "canManageHomes", canManageHomes
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(
                            homeEntryCfg,
                            isDefault ? Material.RED_BED : Material.LIGHT_BLUE_BED,
                            GuiItems.plain(homeName, isDefault ? NamedTextColor.GOLD : NamedTextColor.AQUA),
                            lore, isDefault, null, resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(homeIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }

        MenuSession homeBarSession = ui.sessionFor(island, null);
        Item addHomeBtn = canManageHomes
                ? ui.declarativeButton("homes", 'L', Material.LIME_BED, ui.msg(player, "ui.btn-add-home"),
                        List.of(ui.msg(player, "ui.lore-add-home")), true, homeBarSession)
                : null;
        Item resetHomesBtn = canManageHomes
                ? ui.declarativeButton("homes", 'R', Material.TNT, ui.msg(player, "ui.btn-reset-homes"),
                        List.of(ui.msg(player, "ui.lore-reset-homes")), false, homeBarSession)
                : null;

        PaginatedMenuBuilder.openMenu(player, "homes", ui.resolveTitle(player, "homes", "ui.homes-title"), entries, addHomeBtn, resetHomesBtn,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
    }

    private String formatMoney(double amount) {
        return ui.provider.economy().isAvailable()
                ? ui.provider.economy().format(amount)
                : NumberFormatUtil.formatPattern(amount, null);
    }

    private Item borderColorButton(Player viewer, Island island, BorderColor color, String itemKey, Material icon, PlayerProfile cur) {
        boolean active = color == BorderColor.OFF ? !cur.borderEnabled() : (cur.borderEnabled() && cur.borderColor() == color);
        MenuSession colorSession = new MenuSession("border", new TagResolver[0], Map.of(
                "island", island,
                "borderColor", color
        ));
        return ui.declarativeButton("border", itemKey.charAt(0), icon, GuiItems.plain(color.name(), NamedTextColor.AQUA),
                List.of(ui.msg(viewer, active ? "ui.state-enabled" : "ui.state-disabled")), active, colorSession);
    }

    public void openBiomeMenu(Player player, Island island) {
        MenuSpec biomeMenu = ui.menuSpec("biomes");
        boolean canEdit = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS);
        List<Biome> biomes = resolveConfiguredBiomes(biomeMenu);
        MenuIconSpec biomeIconSpec = ui.menuIconSpec("biomes", '.');
        GuiItemSpec biomeCfg = biomeIconSpec != null ? biomeIconSpec.display() : null;
        List<Item> entries = new ArrayList<>();
        for (Biome biome : biomes) {
            String biomeKey = biome.getKey().getKey();
            Material biomeIcon = resolveBiomeIcon(biomeMenu, biome);
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("biome", biomeKey),
                    Placeholder.unparsed("biome_name", biomeKey),
                    Placeholder.unparsed("biome_material", biomeIcon.name()),
                    Placeholder.unparsed("cost", "0")
            };
            MenuSession entrySession = new MenuSession("biome", resolvers, Map.of(
                    "island", island,
                    "biome", biome,
                    "canEdit", canEdit
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(
                            biomeCfg, biomeIcon,
                            GuiItems.plain(biomeKey, NamedTextColor.GREEN),
                            List.of(canEdit ? ui.msg(player, "ui.lore-click-biome") : ui.msg(player, "ui.lore-read-only")),
                            false, null, resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(biomeIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        PaginatedMenuBuilder.openMenu(player, "biomes", ui.resolveTitle(player, "biomes", "ui.biome-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
    }

    private static List<Biome> resolveConfiguredBiomes(@Nullable MenuSpec biomeMenu) {
        List<String> keys = biomeMenu != null ? biomeMenu.extraStringList("curated-biomes") : List.of();
        if (keys.isEmpty()) {
            return SparrowUiService.CURATED_BIOMES;
        }
        var reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
        List<Biome> resolved = new ArrayList<>();
        for (String key : keys) {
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

    private static Material resolveBiomeIcon(@Nullable MenuSpec biomeMenu, @Nullable Biome biome) {
        if (biome == null) {
            return Material.GRASS_BLOCK;
        }
        String key = biome.getKey().getKey();
        String upper = key.toUpperCase(Locale.ROOT);
        if (biomeMenu != null) {
            Map<String, String> configured = biomeMenu.extraStringMap("biome-icons");
            String raw = configured.getOrDefault(upper, configured.get(key));
            if (raw != null && !raw.isBlank()) {
                Material parsed = Material.matchMaterial(raw.trim());
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        return DEFAULT_BIOME_ICONS.getOrDefault(upper, Material.GRASS_BLOCK);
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
            MenuIconSpec coopIconSpec = ui.menuIconSpec("coops", '.');
            GuiItemSpec coopCfg = coopIconSpec != null ? coopIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{Placeholder.unparsed("player", name)};
            MenuSession entrySession = new MenuSession("coop", resolvers, Map.of(
                    "island", island,
                    "coop", coop,
                    "canEdit", canEdit
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(coopCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(name, NamedTextColor.GREEN), lore, false,
                            org.bukkit.Bukkit.getOfflinePlayer(coop.playerId()), resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(coopIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        Item addCoopBtn = canEdit
                ? ui.declarativeButton("coops", 'L', Material.WRITABLE_BOOK, ui.msg(player, "ui.btn-add-coop"),
                        List.of(ui.msg(player, "ui.lore-add-coop")), true, ui.sessionFor(island, null))
                : null;
        PaginatedMenuBuilder.openMenu(player, "coops", ui.resolveTitle(player, "coops", "ui.coops-title"), entries, addCoopBtn, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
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
            MenuIconSpec tplIconSpec = ui.menuIconSpec("templates", '.');
            GuiItemSpec tplCfg = tplIconSpec != null ? tplIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{
                    Placeholder.unparsed("key", tpl.key()),
                    Placeholder.unparsed("name", tpl.displayName())
            };
            MenuSession entrySession = new MenuSession("template", resolvers, Map.of("templateKey", tpl.key()));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(tplCfg, icon,
                            GuiItems.plain(tpl.displayName(), isServer ? NamedTextColor.GOLD : NamedTextColor.GREEN),
                            lore, isServer, null, resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(tplIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        PaginatedMenuBuilder.openMenu(player, "templates", ui.resolveTitle(player, "templates", "ui.templates-title"), entries, null, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
    }

    public void openBansMenu(Player player, Island island) {
        boolean canBan = ui.canManage(player, island, BuiltInPermissions.BAN_PLAYER);
        List<Item> entries = new ArrayList<>();
        for (UUID bannedId : island.membership().banned()) {
            String name = ui.provider.players().resolveName(bannedId);
            MenuIconSpec banIconSpec = ui.menuIconSpec("bans", '.');
            GuiItemSpec banCfg = banIconSpec != null ? banIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{Placeholder.unparsed("player", name)};
            MenuSession entrySession = new MenuSession("ban", resolvers, Map.of(
                    "island", island,
                    "bannedId", bannedId,
                    "bannedName", name,
                    "canBan", canBan
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(banCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(name, NamedTextColor.RED),
                            List.of(canBan ? ui.msg(player, "ui.lore-click-unban") : ui.msg(player, "ui.lore-read-only")),
                            false, org.bukkit.Bukkit.getOfflinePlayer(bannedId), resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(banIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        Item addBanBtn = canBan
                ? ui.declarativeButton("bans", 'L', Material.ANVIL, ui.msg(player, "ui.btn-add-ban"),
                        List.of(ui.msg(player, "ui.lore-add-ban")), true, ui.sessionFor(island, null))
                : null;
        PaginatedMenuBuilder.openMenu(player, "bans", ui.resolveTitle(player, "bans", "ui.bans-title"), entries, addBanBtn, null,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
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
            MenuIconSpec visitorIconSpec = ui.menuIconSpec("visitors", '.');
            GuiItemSpec visitorCfg = visitorIconSpec != null ? visitorIconSpec.display() : null;
            TagResolver[] resolvers = new TagResolver[]{Placeholder.unparsed("player", online.getName())};
            MenuSession entrySession = new MenuSession("visitor", resolvers, Map.of(
                    "island", island,
                    "visitorId", online.getUniqueId(),
                    "visitorName", online.getName(),
                    "canManage", canManage
            ));
            entries.add(Item.builder()
                    .setItemProviderConstant(GuiItems.fromSpec(visitorCfg, Material.PLAYER_HEAD,
                            GuiItems.plain(online.getName(), NamedTextColor.YELLOW),
                            canManage ? List.of(ui.msg(player, "ui.lore-visitor-expel"), ui.msg(player, "ui.lore-visitor-ban"))
                                    : List.of(ui.msg(player, "ui.lore-read-only")),
                            false, online, resolvers))
                    .addClickGuard(ItemGuards.throttle(SparrowUiService.CLICK_THROTTLE_MS))
                    .addClickHandler(click -> MenuAction.executeIconActions(visitorIconSpec, click, entrySession, ui.menuRegistry))
                    .build());
        }
        boolean allowVisitors = island.permissions().getSetting(BuiltInSettings.VISITOR_ALLOW);
        MenuSession visitorLockSession = new MenuSession("visitors", new TagResolver[0], Map.of(
                "island", island,
                "allowVisitors", allowVisitors
        ));
        Item lockBtn = ui.canManage(player, island, BuiltInPermissions.MANAGE_SETTINGS)
                ? ui.declarativeButton("visitors", 'L',
                        allowVisitors ? Material.OAK_FENCE_GATE : Material.IRON_DOOR,
                        ui.msg(player, allowVisitors ? "ui.visitors-open" : "ui.visitors-locked"),
                        List.of(ui.msg(player, "ui.lore-click-toggle")), !allowVisitors, visitorLockSession)
                : null;
        Item expelAllBtn = canManage
                ? ui.declarativeButton("visitors", 'R', Material.TNT, ui.msg(player, "ui.btn-expel-all"),
                        List.of(ui.msg(player, "ui.lore-expel-all")), false, ui.sessionFor(island, null))
                : null;
        PaginatedMenuBuilder.openMenu(player, "visitors", ui.resolveTitle(player, "visitors", "ui.visitors-title"), entries, lockBtn, expelAllBtn,
                () -> ui.openMainPanel(player, island, ui.resolveGameMode(island)), ui.menuRegistry, MenuSession.EMPTY, ui.msg(player, "ui.btn-back"), ui.msg(player, "ui.btn-close"));
    }

    public void openConfirm(Player player, Component title, Component body, Runnable onConfirm) {
        UiPreference pref = ui.provider.players().getOrDefault(player.getUniqueId()).uiPreference();
        if (ui.dialogAdapter != null && pref != UiPreference.CHEST) {
            ui.dialogAdapter.showConfirm(ui.plugin, player, title, body,
                    ui.msg(player, "ui.confirm-yes"), ui.msg(player, "ui.confirm-no"), onConfirm);
            return;
        }
        GuiPrompts.openConfirmMenu(
                player, ui.menuSpec("confirm"), ui.sharedCache, ui.menuRegistry,
                SparrowUiService.DEFAULT_FILLER, SparrowUiService.CLICK_THROTTLE_MS,
                title, body, ui.msg(player, "ui.confirm-yes"), ui.msg(player, "ui.confirm-no"), onConfirm
        );
    }

}
