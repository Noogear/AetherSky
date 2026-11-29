package com.aether.sky.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import com.aether.gui.menu.GuiSharedCache;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.pane.page.Page;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Reusable 6-row paginated chest menu builder backed by Sparrow-UI {@link Page}.
 */
final class PaginatedMenuBuilder {

    private static final int PAGE_SIZE = 28; // 4 inner rows * 7 columns

    private static final long NAV_THROTTLE_MS = 120L;
    private static final GuiSharedCache SHARED_CACHE = new GuiSharedCache();

    static void clearSharedCache() {
        SHARED_CACHE.clear();
    }

    private PaginatedMenuBuilder() {
    }

    static void open(
            Player player,
            Component title,
            List<Item> entries,
            @Nullable Item topExtraLeft,
            @Nullable Item topExtraRight,
            @Nullable Runnable onBack
    ) {
        open(player, title, entries, topExtraLeft, topExtraRight, onBack,
                Material.GRAY_STAINED_GLASS_PANE,
                UiItems.plain("Back", NamedTextColor.RED),
                UiItems.plain("Close", NamedTextColor.RED));
    }

    static void open(
            Player player,
            Component title,
            List<Item> entries,
            @Nullable Item topExtraLeft,
            @Nullable Item topExtraRight,
            @Nullable Runnable onBack,
            Material fillerMaterial,
            Component backLabel,
            Component closeLabel
    ) {
        open(player, title, entries, topExtraLeft, topExtraRight, onBack,
                null, fillerMaterial, backLabel, closeLabel);
    }

    static void open(
            Player player,
            Component title,
            List<Item> entries,
            @Nullable Item topExtraLeft,
            @Nullable Item topExtraRight,
            @Nullable Runnable onBack,
            @Nullable MenuConfig menuConfig,
            Material fillerMaterial,
            Component backLabel,
            Component closeLabel
    ) {
        MenuItemConfig primaryFillerCfg = menuConfig != null ? menuConfig.item("#") : null;
        Material resolvedFiller = fillerMaterial != null ? fillerMaterial : Material.GRAY_STAINED_GLASS_PANE;
        Item cachedBorder = SHARED_CACHE.staticItem(UiItems.toSpec(primaryFillerCfg), resolvedFiller);
        Item border = cachedBorder != null ? cachedBorder : Item.simple(UiItems.fromConfig(primaryFillerCfg, resolvedFiller, Component.text(" "), List.of(), false, null));

        List<String> layoutRows = menuConfig != null && !menuConfig.layout().isEmpty()
                ? menuConfig.layout()
                : List.of(
                        topExtraRight != null ? "L#######R" : "L########",
                        "#.......#",
                        "#.......#",
                        "#.......#",
                        "#.......#",
                        "###<B>###"
                );
        int dotCount = 0;
        for (String row : layoutRows) {
            for (int i = 0; i < row.length(); i++) {
                if (row.charAt(i) == '.') {
                    dotCount++;
                }
            }
        }
        int effectivePageSize = dotCount > 0 ? dotCount : PAGE_SIZE;
        Page<Item> page = Page.of(entries, effectivePageSize);

        MenuItemConfig prevCfg = menuConfig != null ? menuConfig.item("<") : null;
        MenuItemConfig nextCfg = menuConfig != null ? menuConfig.item(">") : null;
        MenuItemConfig backCfg = menuConfig != null ? menuConfig.item("B") : null;

        Item prevBtn = Item.builder()
                .setItemProvider(ctx -> {
                    int cur = page.page().get() + 1;
                    int total = Math.max(1, page.count().get());
                    return UiItems.fromConfig(
                            prevCfg,
                            cur > 1 ? Material.ARROW : Material.GRAY_DYE,
                            UiItems.plain("<< " + cur + "/" + total, cur > 1 ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY),
                            List.of(),
                            false,
                            null,
                            Placeholder.unparsed("current", String.valueOf(cur)),
                            Placeholder.unparsed("total", String.valueOf(total))
                    );
                })
                .dependsOn(page.page(), page.count())
                .addClickGuard(ItemGuards.throttle(NAV_THROTTLE_MS))
                .addClickHandler(click -> {
                    if (page.page().get() <= 0) {
                        return;
                    }
                    UiItems.playClickSound(click.player(), prevCfg);
                    page.advance(-1);
                })
                .build();

        Item nextBtn = Item.builder()
                .setItemProvider(ctx -> {
                    int cur = page.page().get() + 1;
                    int total = Math.max(1, page.count().get());
                    return UiItems.fromConfig(
                            nextCfg,
                            cur < total ? Material.ARROW : Material.GRAY_DYE,
                            UiItems.plain(cur + "/" + total + " >>", cur < total ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY),
                            List.of(),
                            false,
                            null,
                            Placeholder.unparsed("current", String.valueOf(cur)),
                            Placeholder.unparsed("total", String.valueOf(total))
                    );
                })
                .dependsOn(page.page(), page.count())
                .addClickGuard(ItemGuards.throttle(NAV_THROTTLE_MS))
                .addClickHandler(click -> {
                    int cur = page.page().get() + 1;
                    int total = Math.max(1, page.count().get());
                    if (cur >= total) {
                        return;
                    }
                    UiItems.playClickSound(click.player(), nextCfg);
                    page.advance(1);
                })
                .build();

        Item backOrCloseBtn = Item.builder()
                .setItemProviderConstant(UiItems.fromConfig(
                        backCfg,
                        onBack != null ? Material.BARRIER : Material.OAK_DOOR,
                        onBack != null ? backLabel : closeLabel,
                        List.of(),
                        false,
                        null
                ))
                .addClickGuard(ItemGuards.throttle(NAV_THROTTLE_MS))
                .addClickHandler(click -> {
                    UiItems.playClickSound(click.player(), backCfg);
                    if (onBack != null) {
                        onBack.run();
                    } else {
                        click.window().close();
                    }
                })
                .build();

        Pane.Builder<NormalPane, ?> pane = Pane.builder(SHARED_CACHE.structure(layoutRows))
                .addIngredient('#', border)
                .addIngredient('.', page)
                .addIngredient('<', prevBtn)
                .addIngredient('>', nextBtn)
                .addIngredient('B', backOrCloseBtn);
        if (containsSymbol(layoutRows, 'L')) {
            pane.addIngredient('L', topExtraLeft != null ? topExtraLeft : border);
        }
        if (containsSymbol(layoutRows, 'R')) {
            pane.addIngredient('R', topExtraRight != null ? topExtraRight : border);
        }
        if (containsSymbol(layoutRows, '=')) {
            MenuItemConfig secCfg = menuConfig != null ? menuConfig.item("=") : null;
            Item cachedSec = SHARED_CACHE.staticItem(UiItems.toSpec(secCfg), resolvedFiller);
            pane.addIngredient('=', cachedSec != null ? cachedSec : Item.simple(UiItems.fromConfig(secCfg, resolvedFiller, Component.text(" "), List.of(), false, null)));
        }

        Window.builder(pane.build())
                .setTitle(title)
                .open(player);
    }

    private static boolean containsSymbol(List<String> rows, char symbol) {
        for (String row : rows) {
            if (row.indexOf(symbol) >= 0) {
                return true;
            }
        }
        return false;
    }
}
