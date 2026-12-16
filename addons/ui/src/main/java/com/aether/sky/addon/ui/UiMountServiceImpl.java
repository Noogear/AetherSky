package com.aether.sky.addon.ui;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import com.aether.gui.menu.ActionContext;
import com.aether.action.ActionResult;
import com.aether.gui.menu.ContextKey;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuExtensionItem;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.window.AetherWindows;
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
            return ActionResult.CONTINUE;
        });
    }

    @Override
    public AutoCloseable registerActionResult(String id, Function<UiActionContext, Boolean> handler) {
        Objects.requireNonNull(handler, "handler");
        return ui.menuHost.registry().registerActionHandle(id, ctx -> {
            Boolean ok = handler.apply(new ActionCtxBridge(ctx));
            return Boolean.TRUE.equals(ok) ? ActionResult.CONTINUE : ActionResult.FAIL;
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
        return ui.menuHost.registry().registerCondition(
                com.aether.action.ConditionType.of(
                        com.aether.action.ActionKeys.of("aethersky", id),
                        "skyblock",
                        (ctx, arg) -> predicate.test(
                                ctx.player(),
                                new SessionBridge(ctx.player(), MenuSession.builder().var("conditionArg", arg).attr("conditionArg", arg).build(), arg)
                        )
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
        List<AetherWindows.TabSection> adapted = new ArrayList<>(tabs.size());
        for (TabSection section : tabs) {
            PanelIcon tabIcon = section.tabButton();
            adapted.add(new AetherWindows.TabSection(
                    section.id(),
                    tabIcon.material(),
                    tabIcon.name(),
                    tabIcon.lore(),
                    tabIcon.glow(),
                    section.contentSupplier() != null
                            ? () -> mapTabItems(section.contentSupplier().get())
                            : null,
                    section.asyncPageFetcher() != null
                            ? (pageIndex, pageSize) -> section.asyncPageFetcher().apply(pageIndex, pageSize).thenApply(UiMountServiceImpl::mapTabItems)
                            : null,
                    section.asyncTotalCount()
            ));
        }
        AetherWindows.TabLabels labels = new AetherWindows.TabLabels(
                ui.msg(player, "ui.nav-back"),
                ui.msg(player, "ui.nav-prev-short"),
                ui.msg(player, "ui.nav-next-short"),
                (cur, total) -> ui.msg(player, "ui.nav-prev-page",
                        Placeholder.unparsed("page", String.valueOf(cur)),
                        Placeholder.unparsed("total", String.valueOf(total))),
                (cur, total) -> ui.msg(player, "ui.nav-next-page",
                        Placeholder.unparsed("page", String.valueOf(cur)),
                        Placeholder.unparsed("total", String.valueOf(total))),
                ui.msg(player, "ui.processing")
        );
        AetherWindows.openTabbedWindow(
                player, title, adapted, initialTabId, onBack,
                ui.skinService, ui.provider.executors().io(),
                task -> ui.runOnPlayer(player, task), labels
        );
    }

    private static List<AetherWindows.TabItem> mapTabItems(@Nullable List<TabItem> items) {
        if (items == null || items.isEmpty()) return List.of();
        List<AetherWindows.TabItem> out = new ArrayList<>(items.size());
        for (TabItem item : items) {
            PanelIcon icon = item.icon();
            out.add(new AetherWindows.TabItem(
                    icon.material(), icon.name(), icon.lore(), icon.glow(),
                    icon.skullOwnerId(), icon.skullOwnerName(),
                    item.onClick(), item.guardedAsyncClick()
            ));
        }
        return out;
    }

    @Override
    public void openCartographyPreview(
            Player player,
            Component title,
            byte[] mapPixels,
            Component infoLabel,
            @Nullable Runnable onZoomToggle
    ) {
        AetherWindows.openCartographyPreview(
                player, title, mapPixels, infoLabel,
                ui.msg(player, "ui.map-toggle-zoom"), onZoomToggle
        );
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
        AetherWindows.openFurnaceProgress(
                player, title, cookProgress, fuelProgress,
                GuiItems.button(input.material(), input.name(), input.lore(), input.glow()),
                GuiItems.button(fuel.material(), fuel.name(), fuel.lore(), fuel.glow()),
                GuiItems.button(result.material(), result.name(), result.lore(), result.glow())
        );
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
            ctx.playSuccessRipple();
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
