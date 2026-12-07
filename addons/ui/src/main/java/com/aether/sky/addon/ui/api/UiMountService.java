package com.aether.sky.addon.ui.api;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.paper.MessageBundle;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Un-relocated service exposed by {@code AS-UI} letting feature &amp; gamemode addons mount their own
 * declarative menus, typed actions, data sources, visibility conditions, and high-level Sparrow UI
 * primitives (lazy tabs, async pages, Cartography/Furnace native windows, guarded async slots).
 */
public interface UiMountService {

    /**
     * Interactive item displayed inside a {@link TabSection}.
     * When {@code guardedAsyncClick} is provided, clicking freezes the slot via Sparrow
     * {@code Window.frozenAt(slot, true)} + overlay until completion.
     */
    record TabItem(
            PanelIcon icon,
            @Nullable Runnable onClick,
            @Nullable Supplier<CompletableFuture<Boolean>> guardedAsyncClick
    ) {
        public static TabItem display(PanelIcon icon) {
            return new TabItem(icon, null, null);
        }

        public static TabItem button(PanelIcon icon, Runnable onClick) {
            return new TabItem(icon, onClick, null);
        }

        public static TabItem guarded(PanelIcon icon, Supplier<CompletableFuture<Boolean>> asyncTask) {
            return new TabItem(icon, null, asyncTask);
        }
    }

    /**
     * Lazy tab section rendered inside a single flicker-free Sparrow {@code Tab.lazy} window.
     */
    record TabSection(
            String id,
            PanelIcon tabButton,
            Supplier<List<TabItem>> contentSupplier,
            @Nullable BiFunction<Integer, Integer, CompletableFuture<List<TabItem>>> asyncPageFetcher,
            @Nullable Supplier<Integer> asyncTotalCount
    ) {
        public static TabSection ofSync(String id, PanelIcon tabButton, Supplier<List<TabItem>> items) {
            return new TabSection(id, tabButton, items, null, null);
        }

        public static TabSection ofAsync(
                String id,
                PanelIcon tabButton,
                BiFunction<Integer, Integer, CompletableFuture<List<TabItem>>> pageFetcher,
                Supplier<Integer> totalCount
        ) {
            return new TabSection(id, tabButton, List::of, pageFetcher, totalCount);
        }
    }

    AutoCloseable mountMenus(
            String sourceId,
            Path addonMenusDir,
            ConfigManager configManager,
            @Nullable ResourceProvider resourceProvider,
            Collection<String> defaultMenuResources,
            @Nullable MessageBundle addonMessages
    );

    AutoCloseable registerAction(String id, Consumer<UiActionContext> handler);

    AutoCloseable registerActionResult(String id, Function<UiActionContext, Boolean> handler);

    @FunctionalInterface
    interface AsyncPageFetcher {
        List<UiEntry> fetch(Player viewer, UiSessionContext session, int pageIndex, int pageSize);
    }

    @FunctionalInterface
    interface AsyncCountSupplier {
        int count(Player viewer, UiSessionContext session);
    }

    AutoCloseable registerDataSource(String id, BiFunction<Player, UiSessionContext, List<UiEntry>> loader);

    default AutoCloseable registerAsyncDataSource(String id, AsyncPageFetcher fetcher, AsyncCountSupplier countSupplier) {
        return () -> {};
    }

    AutoCloseable registerCondition(String id, BiPredicate<Player, UiSessionContext> predicate);

    boolean openMenu(String menuId, Player player, Map<String, Object> attrs, Map<String, Object> vars);


    void openTextInput(Player player, Component title, Component prompt, String initial, Consumer<String> onSubmit);

    /**
     * Opens a single flicker-free 6-row window backed by Sparrow UI's native {@code Tab.lazy},
     * {@code Page.async}, {@code RenderContext.remember}, {@code Window.frozenAt}, and async skin heads.
     */
    default void openTabbedWindow(
            Player player,
            Component title,
            List<TabSection> tabs,
            String initialTabId,
            @Nullable Runnable onBack
    ) {
    }

    /**
     * Opens a native Minecraft Cartography Table window rendering a live 128x128 pixel map preview
     * (used by {@code AS-Maps} island boundary gallery).
     */
    default void openCartographyPreview(
            Player player,
            Component title,
            byte[] mapPixels,
            Component infoLabel,
            @Nullable Runnable onZoomToggle
    ) {
    }

    /**
     * Opens a native Minecraft Furnace window with real cook &amp; fuel progress bars.
     */
    default void openFurnaceProgress(
            Player player,
            Component title,
            double cookProgress,
            double fuelProgress,
            PanelIcon input,
            PanelIcon fuel,
            PanelIcon result
    ) {
    }
}
