package com.aether.sky.addon.ui;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.gui.menu.ActionContext;
import com.aether.gui.menu.ActionResult;
import com.aether.gui.menu.ContextKey;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuExtensionItem;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.window.SparrowWindows;
import com.aether.item.GuiItemSpec;
import com.aether.item.GuiItems;
import com.aether.sky.addon.ui.api.MenuExtensionRegistry;
import com.aether.sky.addon.ui.api.PanelButton;
import com.aether.sky.addon.ui.api.PanelIcon;
import com.aether.sky.addon.ui.api.UiActionContext;
import com.aether.sky.addon.ui.api.UiEntry;
import com.aether.sky.addon.ui.api.UiMountService;
import com.aether.sky.addon.ui.api.UiSessionContext;
import com.aether.sky.api.addon.GameModeAddon;
import com.aether.sky.api.island.Island;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.ItemBuilder;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.item.provider.ItemProvider;
import net.momirealms.sparrow.ui.pane.Element;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.pane.page.Page;
import net.momirealms.sparrow.ui.pane.page.Tab;
import net.momirealms.sparrow.ui.window.NormalWindow;
import net.momirealms.sparrow.ui.window.Window;
import net.momirealms.sparrow.ui.window.WindowSession;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Bridge exposing un-relocated {@link UiMountService} and {@link MenuExtensionRegistry} contracts
 * backed internally by the shaded {@link DeclarativeMenuHost}.
 */
final class UiMountServiceImpl implements UiMountService, MenuExtensionRegistry {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final SparrowUiService ui;

    UiMountServiceImpl(SparrowUiService ui) {
        this.ui = Objects.requireNonNull(ui, "ui");
    }

    @Override
    public AutoCloseable mountMenus(
            String sourceId,
            Path addonMenusDir,
            ConfigManager configManager,
            @Nullable ResourceProvider resourceProvider,
            Collection<String> defaultMenuResources,
            @Nullable MessageBundle addonMessages
    ) {
        return ui.menuHost.mountMenuSource(
                sourceId, addonMenusDir, configManager, resourceProvider, defaultMenuResources, addonMessages
        );
    }

    @Override
    public AutoCloseable registerAction(String id, Consumer<UiActionContext> handler) {
        Objects.requireNonNull(handler, "handler");
        return ui.menuHost.registry().registerActionHandle(id, ctx -> {
            handler.accept(new ActionCtxBridge(ctx));
            return ActionResult.OK;
        });
    }

    @Override
    public AutoCloseable registerActionResult(String id, Function<UiActionContext, Boolean> handler) {
        Objects.requireNonNull(handler, "handler");
        return ui.menuHost.registry().registerActionHandle(id, ctx -> {
            Boolean ok = handler.apply(new ActionCtxBridge(ctx));
            return Boolean.TRUE.equals(ok) ? ActionResult.OK : ActionResult.FAIL;
        });
    }

    @Override
    public AutoCloseable registerDataSource(String id, BiFunction<Player, UiSessionContext, List<UiEntry>> loader) {
        Objects.requireNonNull(loader, "loader");
        return ui.menuHost.registry().registerDataSourceHandle(
                id,
                MenuDataSource.ofList(
                        (viewer, session) -> {
                            List<UiEntry> entries = loader.apply(viewer, new SessionBridge(viewer, session));
                            return entries != null ? entries : List.of();
                        },
                        (viewer, parent, entry) -> convertEntry(parent, entry)
                )
        );
    }

    @Override
    public AutoCloseable registerAsyncDataSource(String id, AsyncPageFetcher fetcher, AsyncCountSupplier countSupplier) {
        Objects.requireNonNull(fetcher, "fetcher");
        Objects.requireNonNull(countSupplier, "countSupplier");
        return ui.menuHost.registry().registerDataSourceHandle(
                id,
                MenuDataSource.ofAsync(
                        (viewer, session) -> ui.provider.executors().io(),
                        (viewer, session, pageIndex, pageSize) -> {
                            List<UiEntry> rows = fetcher.fetch(viewer, new SessionBridge(viewer, session), pageIndex, pageSize);
                            return rows != null ? rows : List.of();
                        },
                        (viewer, session) -> Math.max(0, countSupplier.count(viewer, new SessionBridge(viewer, session))),
                        true,
                        (viewer, parent, entry) -> convertEntry(parent, entry)
                )
        );
    }

    @Override
    public AutoCloseable registerCondition(String id, BiPredicate<Player, UiSessionContext> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        return ui.menuHost.registry().registerConditionHandle(
                id,
                (player, arg) -> predicate.test(
                        player,
                        new SessionBridge(player, MenuSession.builder().var("conditionArg", arg).attr("conditionArg", arg).build(), arg)
                )
        );
    }

    @Override
    public boolean openMenu(String menuId, Player player, Map<String, Object> attrs, Map<String, Object> vars) {
        return openWithBuilder(MenuSession.builder(), menuId, player, attrs, vars);
    }

    private boolean openWithBuilder(
            MenuSession.Builder sb,
            String menuId,
            Player player,
            Map<String, Object> attrs,
            Map<String, Object> vars
    ) {
        sb.contextTag(menuId).attr(SkyMenuKeys.VIEWER, player);
        if (attrs != null) {
            attrs.forEach((k, v) -> {
                if (k != null && v != null) {
                    sb.attr(k, v);
                }
            });
        }
        if (vars != null) {
            vars.forEach((k, v) -> {
                if (k == null || v == null) {
                    return;
                }
                if (v instanceof Component c) {
                    sb.componentVar(k, c);
                } else {
                    sb.var(k, v);
                }
            });
        }
        return ui.menuHost.open(menuId, player, sb.build());
    }

    @Override
    public void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit) {
        ui.openTextInput(player, title, prompt, initial, onSubmit);
    }

    @Override
    public void openTabbedWindow(
            Player player,
            Component title,
            List<TabSection> tabs,
            String initialTabId,
            @Nullable Runnable onBack
    ) {
        if (player == null || tabs == null || tabs.isEmpty()) {
            return;
        }
        String effectiveInitial = initialTabId;
        Map<String, Supplier<? extends Pane>> factories = new LinkedHashMap<>();
        for (TabSection section : tabs) {
            if (effectiveInitial == null || effectiveInitial.isBlank()) {
                effectiveInitial = section.id();
            }
            factories.put(section.id(), () -> buildTabContentPane(player, section));
        }
        if (!factories.containsKey(effectiveInitial)) {
            effectiveInitial = tabs.getFirst().id();
        }
        Tab<String> tab = SparrowWindows.lazyTabs(factories, effectiveInitial);

        ItemStack bgGlass = GuiItems.filler(Material.GRAY_STAINED_GLASS_PANE);
        Pane.Builder<NormalPane, ?> root = Pane.builder(
                "012345678",
                "TTTTTTTTT",
                "TTTTTTTTT",
                "TTTTTTTTT",
                "TTTTTTTTT",
                "####B####"
        ).setBackground(ItemProvider.constant(bgGlass));
        root.addIngredient('T', tab);
        for (int i = 0; i < Math.min(9, tabs.size()); i++) {
            TabSection sec = tabs.get(i);
            char sym = (char) ('0' + i);
            ItemBuilder btn = Item.builder()
                    .dependsOn(tab.selected())
                    .addClickGuard(ItemGuards.throttle(100L))
                    .setItemProvider(ctx -> {
                        boolean selected = sec.id().equals(tab.selected().get());
                        PanelIcon icon = sec.tabButton();
                        return GuiItems.button(icon.material(), icon.name(), icon.lore(), selected || icon.glow());
                    })
                    .addClickHandler(click -> tab.select(sec.id()));
            root.addIngredient(sym, btn.build());
        }
        root.addIngredient('B', Item.builder()
                .addClickGuard(ItemGuards.throttle(100L))
                .setItemProviderConstant(GuiItems.button(Material.ARROW, ui.msg(player, "ui.nav-back")))
                .addClickHandler(click -> {
                    if (onBack != null) {
                        onBack.run();
                    } else {
                        click.window().backOrClose();
                    }
                }).build());

        NormalWindow.builder()
                .setTitle(title)
                .setUpperPane(root.build())
                .setSessionKind(WindowSession.Kind.RETAINED_STACK)
                .addModifier(w -> w.offhandFrozen(true))
                .open(player);
    }

    private Pane buildTabContentPane(Player viewer, TabSection section) {
        ItemStack bg = GuiItems.filler(Material.BLACK_STAINED_GLASS_PANE);
        if (section.asyncPageFetcher() != null && section.asyncTotalCount() != null) {
            int pageSize = 27;
            Page<TabItem> page = Page.async(
                    ui.provider.executors().io(),
                    pageIndex -> section.asyncPageFetcher().apply(pageIndex, pageSize).join(),
                    () -> {
                        Integer c = section.asyncTotalCount().get();
                        return c != null ? Math.max(0, c) : 0;
                    }
            );
            if (page.count().get() > 1) {
                page.prefetch(1);
            }
            Pane.Builder<NormalPane, ?> pane = Pane.builder(
                    "CCCCCCCCC",
                    "CCCCCCCCC",
                    "CCCCCCCCC",
                    "###<#>###"
            ).setBackground(ItemProvider.constant(bg));
            pane.addIngredient('C', page, item -> Element.item(buildTabItem(viewer, item)));
            pane.addIngredient('<', Item.builder()
                    .dependsOn(page.page(), page.count())
                    .addClickGuard(ItemGuards.throttle(100L))
                    .setItemProvider(ctx -> GuiItems.button(Material.ARROW,
                            ui.msg(viewer, "ui.nav-prev-page",
                                    Placeholder.unparsed("page", String.valueOf(page.page().get() + 1)),
                                    Placeholder.unparsed("total", String.valueOf(Math.max(1, page.count().get()))))))
                    .addClickHandler(click -> {
                        if (page.page().get() > 0) page.advance(-1);
                    }).build());
            pane.addIngredient('>', Item.builder()
                    .dependsOn(page.page(), page.count())
                    .addClickGuard(ItemGuards.throttle(100L))
                    .setItemProvider(ctx -> GuiItems.button(Material.ARROW,
                            ui.msg(viewer, "ui.nav-next-page",
                                    Placeholder.unparsed("page", String.valueOf(page.page().get() + 1)),
                                    Placeholder.unparsed("total", String.valueOf(Math.max(1, page.count().get()))))))
                    .addClickHandler(click -> {
                        int cur = page.page().get();
                        int total = Math.max(1, page.count().get());
                        if (cur + 1 < total) {
                            page.advance(1);
                            if (cur + 2 < total) page.prefetch(cur + 2);
                        }
                    }).build());
            return pane.build();
        }
        List<TabItem> items = section.contentSupplier() != null ? section.contentSupplier().get() : List.of();
        int pageSize = 27;
        Page<TabItem> page = Page.of(items != null ? items : List.of(), pageSize);
        Pane.Builder<NormalPane, ?> pane = Pane.builder(
                "CCCCCCCCC",
                "CCCCCCCCC",
                "CCCCCCCCC",
                "###<#>###"
        ).setBackground(ItemProvider.constant(bg));
        pane.addIngredient('C', page, item -> Element.item(buildTabItem(viewer, item)));
        pane.addIngredient('<', Item.builder()
                .dependsOn(page.page(), page.count())
                .addClickGuard(ItemGuards.throttle(100L))
                .setItemProvider(ctx -> page.page().get() > 0
                        ? GuiItems.button(Material.ARROW, ui.msg(viewer, "ui.nav-prev-short"))
                        : bg)
                .addClickHandler(click -> {
                    if (page.page().get() > 0) page.advance(-1);
                }).build());
        pane.addIngredient('>', Item.builder()
                .dependsOn(page.page(), page.count())
                .addClickGuard(ItemGuards.throttle(100L))
                .setItemProvider(ctx -> page.page().get() + 1 < Math.max(1, page.count().get())
                        ? GuiItems.button(Material.ARROW, ui.msg(viewer, "ui.nav-next-short"))
                        : bg)
                .addClickHandler(click -> {
                    if (page.page().get() + 1 < Math.max(1, page.count().get())) page.advance(1);
                }).build());
        return pane.build();
    }

    private Item buildTabItem(Player viewer, TabItem tabItem) {
        PanelIcon icon = tabItem.icon();
        ItemBuilder builder;
        if (icon.material() == Material.PLAYER_HEAD && icon.skullOwnerId() != null) {
            builder = SparrowWindows.asyncSkinHeadBuilder(
                    ui.skinService,
                    icon.skullOwnerId(),
                    icon.skullOwnerName() != null ? icon.skullOwnerName() : "Player",
                    icon.name() != null ? icon.name() : Component.translatable("entity.minecraft.player"),
                    icon.lore()
            );
        } else {
            ItemStack rendered = GuiItems.button(icon.material(), icon.name(), icon.lore(), icon.glow());
            builder = Item.builder().setItemProvider(ctx -> {
                ctx.remember(tabItem);
                return rendered;
            });
        }
        if (tabItem.guardedAsyncClick() != null) {
            builder.addClickGuard(ItemGuards.throttle(150L));
            builder.addClickHandler(click -> {
                Window w = click.window();
                int slot = click.windowSlot();
                if (w.frozenAt(slot)) return;
                var prev = w.visualizerProvider(slot);
                ItemStack working = GuiItems.button(Material.CLOCK, ui.msg(viewer, "ui.processing"), List.of(), false);
                w.frozenAt(slot, true);
                w.setVisualizerItem(slot, raw -> working);
                tabItem.guardedAsyncClick().get().whenComplete((ok, ex) -> ui.runOnPlayer(viewer, () -> {
                    w.setVisualizerProvider(slot, prev);
                    w.frozenAt(slot, false);
                    w.notifyUpdate(slot);
                    if (ex == null && Boolean.TRUE.equals(ok)) {
                        SparrowWindows.playSuccessRipple(w, new int[]{slot});
                    }
                }));
            });
        } else if (tabItem.onClick() != null) {
            builder.addClickGuard(ItemGuards.throttle(100L));
            builder.addClickHandler(click -> tabItem.onClick().run());
        }
        return builder.build();
    }

    @Override
    public void openCartographyPreview(
            Player player,
            Component title,
            byte[] mapPixels,
            Component infoLabel,
            @Nullable Runnable onZoomToggle
    ) {
        if (player == null) return;
        Pane inputPane = Pane.builder("M", "Z")
                .addIngredient('M', Item.simple(GuiItems.button(Material.FILLED_MAP, infoLabel)))
                .addIngredient('Z', Item.builder()
                        .addClickGuard(ItemGuards.throttle(150L))
                        .setItemProviderConstant(GuiItems.button(Material.SPYGLASS, ui.msg(player, "ui.map-toggle-zoom")))
                        .addClickHandler(click -> {
                            if (onZoomToggle != null) onZoomToggle.run();
                        }).build())
                .build();
        Pane resultPane = Pane.single(Item.simple(GuiItems.button(Material.COMPASS, infoLabel)));
        var builder = SparrowWindows.cartography(title, inputPane, resultPane, null);
        if (mapPixels != null && mapPixels.length == 128 * 128) {
            builder.setMap(mapPixels);
        }
        builder.open(player);
    }

    @Override
    public void openFurnaceProgress(
            Player player,
            Component title,
            double cookProgress,
            double fuelProgress,
            PanelIcon input,
            PanelIcon fuel,
            PanelIcon result
    ) {
        if (player == null) return;
        Pane inputPane = Pane.single(Item.simple(GuiItems.button(input.material(), input.name(), input.lore(), input.glow())));
        Pane fuelPane = Pane.single(Item.simple(GuiItems.button(fuel.material(), fuel.name(), fuel.lore(), fuel.glow())));
        Pane resultPane = Pane.single(Item.simple(GuiItems.button(result.material(), result.name(), result.lore(), result.glow())));
        SparrowWindows.furnace(title, inputPane, fuelPane, resultPane, cookProgress, fuelProgress).open(player);
    }

    @Override
    public AutoCloseable registerButton(String targetMenuId, PanelButton button) {
        Objects.requireNonNull(button, "button");
        MenuExtensionItem item = new MenuExtensionItem(
                button.id(),
                button.ownerAddonId(),
                button.priority(),
                button.visibleIf(),
                session -> toGuiItemSpec(button.displaySupplier().apply(new SessionBridge(null, session))),
                button.clickHandler() != null
                        ? ctx -> button.clickHandler().accept(new ActionCtxBridge(ctx))
                        : null,
                button.visibilityPredicate() != null
                        ? (player, session) -> button.visibilityPredicate().test(player, new SessionBridge(player, session))
                        : null
        );
        return ui.menuHost.registry().registerMenuExtension(targetMenuId, item);
    }

    @Override
    public int unregisterOwner(String ownerAddonId) {
        return ui.menuHost.registry().unregisterMenuExtensions(ownerAddonId);
    }

    private EntryData convertEntry(MenuSession parent, UiEntry entry) {
        EntryData.Builder b = EntryData.builder(parent);
        if (entry.skullOwner() != null) {
            b.skullOwner(entry.skullOwner());
        }
        entry.attrs().forEach((k, v) -> {
            if (k != null && v != null) {
                b.attr(k, v);
            }
        });
        entry.vars().forEach((k, v) -> {
            if (k != null && v != null) {
                b.var(k, v);
            }
        });
        entry.componentVars().forEach((k, v) -> {
            if (k != null && v != null) {
                b.componentVar(k, v);
            }
        });
        entry.loreVars().forEach((k, v) -> {
            if (k != null && v != null) {
                b.loreVar(k, v);
            }
        });
        return b.build();
    }

    private static @Nullable GuiItemSpec toGuiItemSpec(@Nullable PanelIcon icon) {
        if (icon == null) {
            return null;
        }
        String serializedName = icon.name() != null ? MM.serialize(icon.name()) : null;
        List<String> serializedLore = new ArrayList<>(icon.lore().size());
        for (Component line : icon.lore()) {
            serializedLore.add(MM.serialize(line));
        }
        String head = null;
        if (icon.skullOwnerId() != null) {
            head = "uuid:" + icon.skullOwnerId();
        } else if (icon.skullOwnerName() != null && !icon.skullOwnerName().isBlank()) {
            head = icon.skullOwnerName();
        }
        return new GuiItemSpec(
                icon.material().name(),
                1,
                serializedName,
                serializedLore,
                icon.glow(),
                false,
                null,
                head,
                null,
                List.of(),
                null,
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                icon.customModelFloats(),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }

    private class SessionBridge implements UiSessionContext {
        protected final @Nullable Player viewer;
        protected final MenuSession session;
        protected final @Nullable String conditionArg;

        SessionBridge(@Nullable Player viewer, MenuSession session) {
            this(viewer, session, null);
        }

        SessionBridge(@Nullable Player viewer, MenuSession session, @Nullable String conditionArg) {
            this.viewer = viewer;
            this.session = session != null ? session : MenuSession.EMPTY;
            this.conditionArg = conditionArg;
        }

        @Override
        public Player viewer() {
            return viewer != null ? viewer : session.get(SkyMenuKeys.VIEWER);
        }

        @Override
        public @Nullable Island island() {
            return session.get(SkyMenuKeys.ISLAND);
        }

        @Override
        public @Nullable GameModeAddon gameMode() {
            return session.get(SkyMenuKeys.GAME_MODE);
        }

        @Override
        public @Nullable <T> T attr(String key, Class<T> type) {
            if (key == null || type == null) {
                return null;
            }
            Object raw = session.attribute(key);
            if (type.isInstance(raw)) {
                return type.cast(raw);
            }
            return session.get(ContextKey.of(key, type));
        }

        @Override
        public @Nullable Object rawVar(String key) {
            if ("conditionArg".equals(key)) {
                return conditionArg;
            }
            String val = session.resolveConditionValue(key, viewer);
            return val.isEmpty() ? null : val;
        }

        @Override
        public Component msg(String key, TagResolver... resolvers) {
            Player p = viewer();
            return p != null
                    ? ui.msg(p, key, resolvers)
                    : ui.messages.render(ui.messages.defaultLocale(), key, resolvers);
        }
    }

    private final class ActionCtxBridge extends SessionBridge implements UiActionContext {
        private final ActionContext ctx;

        ActionCtxBridge(ActionContext ctx) {
            super(ctx.player(), ctx.session());
            this.ctx = ctx;
        }

        @Override
        public String arg(int index, String defaultValue) {
            return ctx.arg(index, defaultValue);
        }

        @Override
        public void close() {
            ctx.player().closeInventory();
        }

        @Override
        public void backOrClose() {
            if (ctx.window() != null) {
                ctx.window().backOrClose();
            } else {
                ctx.player().closeInventory();
            }
        }

        @Override
        public <T> CompletableFuture<T> runSlotGuarded(Supplier<CompletableFuture<T>> asyncTask) {
            return ctx.runSlotGuarded(null, asyncTask);
        }

        @Override
        public void openConfirm(String action, Component title, Component body, boolean destructive) {
            var parent = ctx.window();
            ui.menuHost.prompts().openConfirm(parent != null && parent.isOpen() ? parent : null,
                    ctx.player(), ctx.session(), action, title, body, destructive);
        }

        @Override
        public void playSuccessRipple() {
            if (ctx.window() != null && ctx.click() != null) {
                SparrowWindows.playSuccessRipple(ctx.window(), new int[]{ctx.click().windowSlot()});
            }
        }

        @Override
        public void openMenu(String menuId) {
            ui.menuHost.open(menuId, ctx.player(), ctx.session());
        }

        @Override
        public void openMenu(String menuId, Map<String, Object> extraAttrs, Map<String, Object> extraVars) {
            MenuSession.Builder child = ctx.session() != null ? ctx.session().child() : MenuSession.builder();
            openWithBuilder(child, menuId, ctx.player(), extraAttrs, extraVars);
        }

        @Override
        public void reopenMainPanel() {
            Island isl = island();
            if (isl != null) {
                ui.openMainPanel(ctx.player(), isl, gameMode() != null ? gameMode() : ui.resolveGameMode(isl));
            }
        }

        @Override
        public void runOnViewer(Runnable task) {
            ui.runOnPlayer(ctx.player(), task);
        }
    }
}
