package com.aether.sky.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.momirealms.sparrow.ui.item.Item;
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
        Item border = Item.simple(UiItems.filler(Material.GRAY_STAINED_GLASS_PANE));
        Page<Item> page = Page.of(entries, PAGE_SIZE);

        Item prevBtn = Item.builder()
                .setItemProvider(ctx -> {
                    int cur = page.page().get() + 1;
                    int total = Math.max(1, page.count().get());
                    return UiItems.button(
                            cur > 1 ? Material.ARROW : Material.GRAY_DYE,
                            UiItems.plain("<< " + cur + "/" + total, cur > 1 ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY)
                    );
                })
                .dependsOn(page.page(), page.count())
                .addClickHandler(click -> page.advance(-1))
                .build();

        Item nextBtn = Item.builder()
                .setItemProvider(ctx -> {
                    int cur = page.page().get() + 1;
                    int total = Math.max(1, page.count().get());
                    return UiItems.button(
                            cur < total ? Material.ARROW : Material.GRAY_DYE,
                            UiItems.plain(cur + "/" + total + " >>", cur < total ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY)
                    );
                })
                .dependsOn(page.page(), page.count())
                .addClickHandler(click -> page.advance(1))
                .build();

        Item backOrCloseBtn = Item.builder()
                .setItemProviderConstant(UiItems.button(
                        onBack != null ? Material.BARRIER : Material.OAK_DOOR,
                        UiItems.plain(onBack != null ? "Back" : "Close", NamedTextColor.RED)
                ))
                .addClickHandler(click -> {
                    if (onBack != null) {
                        onBack.run();
                    } else {
                        click.window().close();
                    }
                })
                .build();

        String topRow = topExtraRight != null ? "L#######R" : "L########";
        Pane.Builder<NormalPane, ?> pane = Pane.builder(
                        topRow,
                        "#.......#",
                        "#.......#",
                        "#.......#",
                        "#.......#",
                        "###<B>###"
                )
                .addIngredient('#', border)
                .addIngredient('L', topExtraLeft != null ? topExtraLeft : border)
                .addIngredient('.', page)
                .addIngredient('<', prevBtn)
                .addIngredient('>', nextBtn)
                .addIngredient('B', backOrCloseBtn);
        if (topExtraRight != null) {
            pane.addIngredient('R', topExtraRight);
        }

        Window.builder(pane.build())
                .setTitle(title)
                .open(player);
    }
}
